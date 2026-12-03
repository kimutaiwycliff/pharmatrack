-- migrate:up
-- ADR-023 step 2: tills sync every minute and download only the stock that
-- changed since their last sync. product.stock_changed_at is bumped by any
-- batch change (sale, receive, adjustment, stock take, delete), so the pull
-- can send just those products' branch stock.
ALTER TABLE product ADD COLUMN stock_changed_at timestamptz NOT NULL DEFAULT now();
CREATE INDEX idx_product_stock_changed ON product (organization_id, stock_changed_at);

CREATE FUNCTION touch_product_stock() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP IN ('UPDATE', 'DELETE') THEN
    UPDATE product SET stock_changed_at = now() WHERE id = OLD.product_id;
  END IF;
  IF TG_OP IN ('INSERT', 'UPDATE') AND (TG_OP = 'INSERT' OR NEW.product_id IS DISTINCT FROM OLD.product_id) THEN
    UPDATE product SET stock_changed_at = now() WHERE id = NEW.product_id;
  END IF;
  RETURN NULL;
END $$;

CREATE TRIGGER trg_batch_touch_stock
  AFTER INSERT OR DELETE OR UPDATE OF quantity_remaining, product_id, branch_id, expiry_date ON product_batch
  FOR EACH ROW EXECUTE FUNCTION touch_product_stock();

-- A stock bump is not a product edit: don't move updated_at (that would
-- re-send the whole product row to every till after every sale).
DROP TRIGGER trg_product_touch ON product;
CREATE TRIGGER trg_product_touch BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.stock_changed_at IS NOT DISTINCT FROM NEW.stock_changed_at)
  EXECUTE FUNCTION touch_updated_at();

-- migrate:down
DROP TRIGGER trg_product_touch ON product;
CREATE TRIGGER trg_product_touch BEFORE UPDATE ON product FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
DROP TRIGGER trg_batch_touch_stock ON product_batch;
DROP FUNCTION touch_product_stock();
DROP INDEX idx_product_stock_changed;
ALTER TABLE product DROP COLUMN stock_changed_at;
