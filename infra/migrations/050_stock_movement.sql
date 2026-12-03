-- migrate:up
-- Stock movement ledger (ADR-024). One row for every change to a batch's
-- quantity: before, change, after, who, when and what caused it (sale,
-- delivery, adjustment, stock take…). Written by a trigger on product_batch so
-- no code path can change stock without leaving a trace. The code that makes
-- the change says what caused it through transaction-local settings
-- (app.stock_kind, app.stock_source_type, app.stock_source_id,
-- app.stock_ref, app.stock_actor, app.stock_note — see
-- apps/web/lib/stock/ledger.ts); a change with no such tag is still recorded,
-- as kind 'other'.
--
-- Append-only: the app role may only read it. The trigger writes it, running
-- as the table owner; it copies the batch row the app was allowed to change,
-- so it can't write into another pharmacy.
-- product_id / batch_id / branch_id carry no foreign keys on purpose: the
-- history outlives a deleted product or batch.

CREATE TABLE stock_movement (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  seq              bigint GENERATED ALWAYS AS IDENTITY,  -- order of recording (ties on created_at)
  organization_id  text NOT NULL REFERENCES "organization"(id) ON DELETE CASCADE,
  branch_id        uuid NOT NULL,
  product_id       uuid NOT NULL,
  batch_id         uuid NOT NULL,
  batch_number     text,
  expiry_date      date,
  kind             text NOT NULL CHECK (kind IN (
                     'receive', 'sale', 'adjustment', 'stock_take', 'import',
                     'edit', 'split', 'delete', 'other')),
  quantity_before  integer NOT NULL,
  quantity_delta   integer NOT NULL,
  quantity_after   integer NOT NULL,
  source_type      text,          -- 'sale' | 'purchase_order' | 'stock_adjustment' | 'stock_count' | …
  source_id        text,          -- id of that row (text: not every source is a uuid)
  source_ref       text,          -- human reference: receipt no, PO number, stock take title
  note             text,
  actor_id         text,          -- user who made the change (no FK: survives user deletion)
  backfilled       boolean NOT NULL DEFAULT false,  -- reconstructed by this migration from older records
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_stock_movement_product ON stock_movement (organization_id, product_id, branch_id, created_at, seq);
CREATE INDEX idx_stock_movement_batch ON stock_movement (batch_id, seq);
CREATE INDEX idx_stock_movement_source ON stock_movement (source_type, source_id);

ALTER TABLE stock_movement ENABLE ROW LEVEL SECURITY;
CREATE POLICY stock_movement_read ON stock_movement FOR SELECT
  USING (organization_id = public.user_organization_id());
REVOKE INSERT, UPDATE, DELETE ON stock_movement FROM app_authenticated;

CREATE FUNCTION stock_setting(name text) RETURNS text LANGUAGE sql STABLE AS $$
  SELECT nullif(current_setting(name, true), '')
$$;

CREATE FUNCTION record_stock_movement() RETURNS trigger LANGUAGE plpgsql
  SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
  b        product_batch;
  before_q integer;
  after_q  integer;
  k        text := coalesce(stock_setting('app.stock_kind'), 'other');
BEGIN
  IF TG_OP = 'DELETE' THEN
    b := OLD; before_q := OLD.quantity_remaining; after_q := 0;
    -- Deleting a whole pharmacy cascades to its batches: nothing to record.
    IF NOT EXISTS (SELECT 1 FROM "organization" WHERE id = OLD.organization_id) THEN
      RETURN NULL;
    END IF;
  ELSIF TG_OP = 'INSERT' THEN
    b := NEW; before_q := 0; after_q := NEW.quantity_remaining;
  ELSE
    b := NEW; before_q := OLD.quantity_remaining; after_q := NEW.quantity_remaining;
  END IF;

  IF after_q = before_q THEN
    RETURN NULL;
  END IF;
  IF k NOT IN ('receive', 'sale', 'adjustment', 'stock_take', 'import', 'edit', 'split', 'delete', 'other') THEN
    k := 'other';
  END IF;
  -- A delete without a tag (e.g. a product removed with its batches) is a delete.
  IF TG_OP = 'DELETE' AND k = 'other' THEN
    k := 'delete';
  END IF;

  INSERT INTO stock_movement (
    organization_id, branch_id, product_id, batch_id, batch_number, expiry_date,
    kind, quantity_before, quantity_delta, quantity_after,
    source_type, source_id, source_ref, note, actor_id)
  VALUES (
    b.organization_id, b.branch_id, b.product_id, b.id, b.batch_number, b.expiry_date,
    k, before_q, after_q - before_q, after_q,
    stock_setting('app.stock_source_type'), stock_setting('app.stock_source_id'),
    stock_setting('app.stock_ref'), stock_setting('app.stock_note'), stock_setting('app.stock_actor'));
  RETURN NULL;
END $$;

CREATE TRIGGER trg_batch_stock_movement
  AFTER INSERT OR DELETE OR UPDATE OF quantity_remaining ON product_batch
  FOR EACH ROW EXECUTE FUNCTION record_stock_movement();

-- ── Backfill: rebuild each existing batch's history from older records ─────
-- Events we know: every sale line taken from the batch and every stock
-- adjustment (manual or stock take). The opening quantity is what the batch
-- must have started with for those events to end at today's quantity.
WITH events AS (
  SELECT si.batch_id, s.created_at AS at, -si.quantity AS delta, 'sale'::text AS kind,
         'sale'::text AS source_type, s.id::text AS source_id, s.receipt_number AS source_ref,
         NULL::text AS note, s.cashier_id AS actor_id, 1 AS ord
  FROM sale_item si JOIN sale s ON s.id = si.sale_id
  WHERE si.batch_id IS NOT NULL
  UNION ALL
  SELECT sa.batch_id, sa.created_at, sa.delta,
         CASE WHEN sa.note LIKE 'Stock take:%' THEN 'stock_take' ELSE 'adjustment' END,
         'stock_adjustment', sa.id::text, sa.reason, sa.note, sa.adjusted_by, 1
  FROM stock_adjustment sa
),
openings AS (
  SELECT b.id AS batch_id, b.received_at AS at,
         b.quantity_remaining - coalesce((SELECT sum(e.delta) FROM events e WHERE e.batch_id = b.id), 0) AS delta,
         CASE WHEN b.batch_number = 'COUNT' THEN 'stock_take' ELSE 'receive' END AS kind,
         CASE WHEN poi.id IS NOT NULL THEN 'purchase_order' END AS source_type,
         po.id::text AS source_id, po.po_number AS source_ref,
         'Opening record, rebuilt from earlier data'::text AS note, b.received_by AS actor_id, 0 AS ord
  FROM product_batch b
  LEFT JOIN purchase_order_item poi ON poi.id = b.purchase_order_item_id
  LEFT JOIN purchase_order po ON po.id = poi.purchase_order_id
),
all_events AS (
  SELECT * FROM openings
  UNION ALL
  SELECT * FROM events WHERE batch_id IN (SELECT id FROM product_batch)
),
running AS (
  SELECT e.*,
         sum(e.delta) OVER (PARTITION BY e.batch_id ORDER BY e.at, e.ord, e.source_id
                            ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS after_q
  FROM all_events e
)
INSERT INTO stock_movement (
  organization_id, branch_id, product_id, batch_id, batch_number, expiry_date,
  kind, quantity_before, quantity_delta, quantity_after,
  source_type, source_id, source_ref, note, actor_id, backfilled, created_at)
SELECT b.organization_id, b.branch_id, b.product_id, b.id, b.batch_number, b.expiry_date,
       r.kind, r.after_q - r.delta, r.delta, r.after_q,
       r.source_type, r.source_id, r.source_ref, r.note, r.actor_id, true, r.at
FROM running r JOIN product_batch b ON b.id = r.batch_id
WHERE r.delta <> 0
ORDER BY r.at, r.batch_id, r.ord, r.source_id;

-- migrate:down
DROP TRIGGER IF EXISTS trg_batch_stock_movement ON product_batch;
DROP FUNCTION IF EXISTS record_stock_movement();
DROP FUNCTION IF EXISTS stock_setting(text);
DROP TABLE IF EXISTS stock_movement;
