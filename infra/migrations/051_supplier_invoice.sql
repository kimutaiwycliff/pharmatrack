-- migrate:up
-- Supplier invoices (ADR-025). Every delivery, whether against a purchase
-- order or received directly, is recorded as one supplier invoice: who
-- supplied it, the invoice number and date, the total as printed, and its
-- lines. Each line is a batch that went into stock. With the stock ledger
-- (ADR-024), any unit on the shelf traces back to the invoice it came on.

-- The supplier's invoice / proforma number, optional when ordering;
-- pre-fills the delivery.
ALTER TABLE purchase_order ADD COLUMN invoice_number text;

CREATE TABLE supplier_invoice (
  id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id    text NOT NULL REFERENCES "organization"(id) ON DELETE CASCADE,
  branch_id          uuid NOT NULL REFERENCES branch(id),
  supplier_id        uuid REFERENCES supplier(id) ON DELETE SET NULL,
  supplier_name      text,                                    -- as it was when received
  purchase_order_id  uuid REFERENCES purchase_order(id) ON DELETE SET NULL,
  -- Required by the web app. NULL only for deliveries from Android versions
  -- that predate this field.
  invoice_number     text CHECK (invoice_number IS NULL OR length(btrim(invoice_number)) BETWEEN 1 AND 80),
  invoice_date       date NOT NULL,
  invoice_total      numeric(12,2) CHECK (invoice_total IS NULL OR invoice_total >= 0),  -- as printed on the invoice
  lines_total        numeric(12,2),                           -- sum of the lines' costs (costed lines only)
  line_count         integer NOT NULL DEFAULT 0,
  uncosted_lines     integer NOT NULL DEFAULT 0,              -- lines received without a cost
  notes              text,
  received_by        text REFERENCES "user"(id) ON DELETE SET NULL,
  received_at        timestamptz NOT NULL DEFAULT now(),
  updated_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_supplier_invoice_org_received ON supplier_invoice (organization_id, received_at DESC);
CREATE INDEX idx_supplier_invoice_number ON supplier_invoice (organization_id, lower(btrim(invoice_number)));
CREATE INDEX idx_supplier_invoice_po ON supplier_invoice (purchase_order_id);

CREATE TABLE supplier_invoice_item (
  id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id         text NOT NULL REFERENCES "organization"(id) ON DELETE CASCADE,
  invoice_id              uuid NOT NULL REFERENCES supplier_invoice(id) ON DELETE CASCADE,
  product_id              uuid REFERENCES product(id) ON DELETE SET NULL,
  product_name            text NOT NULL,
  product_strength        text,
  batch_id                uuid REFERENCES product_batch(id) ON DELETE SET NULL,
  batch_number            text NOT NULL,
  expiry_date             date NOT NULL,
  purchase_order_item_id  uuid REFERENCES purchase_order_item(id) ON DELETE SET NULL,
  pack_label              text,
  units_per_pack          integer NOT NULL DEFAULT 1 CHECK (units_per_pack >= 1),
  packs                   integer NOT NULL CHECK (packs > 0),
  quantity                integer NOT NULL CHECK (quantity > 0),   -- base units into stock
  pack_cost               numeric(12,2) CHECK (pack_cost IS NULL OR pack_cost >= 0),
  line_total              numeric(12,2),
  sort_order              integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_supplier_invoice_item_invoice ON supplier_invoice_item (invoice_id, sort_order);
CREATE INDEX idx_supplier_invoice_item_batch ON supplier_invoice_item (batch_id);

-- Which invoice a batch arrived on.
ALTER TABLE product_batch ADD COLUMN supplier_invoice_id uuid REFERENCES supplier_invoice(id) ON DELETE SET NULL;
CREATE INDEX idx_batch_supplier_invoice ON product_batch (supplier_invoice_id);

ALTER TABLE supplier_invoice ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_invoice_item ENABLE ROW LEVEL SECURITY;
CREATE POLICY supplier_invoice_rls ON supplier_invoice FOR ALL
  USING (organization_id = public.user_organization_id())
  WITH CHECK (organization_id = public.user_organization_id());
CREATE POLICY supplier_invoice_item_rls ON supplier_invoice_item FOR ALL
  USING (organization_id = public.user_organization_id())
  WITH CHECK (organization_id = public.user_organization_id());
-- Lines are what went into stock: never rewritten or removed by the app.
-- Corrections are stock adjustments, and header fixes are audited updates.
REVOKE UPDATE, DELETE ON supplier_invoice_item FROM app_authenticated;
REVOKE DELETE ON supplier_invoice FROM app_authenticated;

-- migrate:down
DROP INDEX IF EXISTS idx_batch_supplier_invoice;
ALTER TABLE product_batch DROP COLUMN IF EXISTS supplier_invoice_id;
DROP TABLE IF EXISTS supplier_invoice_item;
DROP TABLE IF EXISTS supplier_invoice;
ALTER TABLE purchase_order DROP COLUMN IF EXISTS invoice_number;
