-- migrate:up
-- Sales on credit (ADR-026). The owner can allow a sale to go out "on credit":
-- the customer takes the goods now and pays later. The customer's name and a
-- valid Kenyan mobile number are captured, and the debt is tracked in an
-- append-only ledger, credit_entry, with repayments and write-offs.

ALTER TABLE sale DROP CONSTRAINT IF EXISTS sale_payment_method_check;
ALTER TABLE sale ADD CONSTRAINT sale_payment_method_check
  CHECK (payment_method IN ('cash','mpesa','card','split','credit'));

ALTER TABLE payment DROP CONSTRAINT IF EXISTS payment_method_check;
ALTER TABLE payment ADD CONSTRAINT payment_method_check
  CHECK (method IN ('cash','mpesa','card','credit'));

-- sale.customer_id existed without a key; credit sales now set it.
CREATE INDEX IF NOT EXISTS idx_sale_customer ON sale (customer_id) WHERE customer_id IS NOT NULL;

-- One row per change to what a customer owes.
--   sale       the customer owes more (a credit sale)
--   repayment  money received against the balance (cash or M-Pesa)
--   write_off  the pharmacy gives up on some or all of the balance
--   reversal   a credit sale was voided or refunded
-- Balance = sum(sale) - sum(repayment, write_off, reversal).
CREATE TABLE credit_entry (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  text NOT NULL REFERENCES "organization"(id) ON DELETE CASCADE,
  branch_id        uuid REFERENCES branch(id) ON DELETE SET NULL,
  customer_id      uuid NOT NULL REFERENCES customer(id),
  kind             text NOT NULL CHECK (kind IN ('sale','repayment','write_off','reversal')),
  amount           numeric(12,2) NOT NULL CHECK (amount > 0),
  sale_id          uuid REFERENCES sale(id) ON DELETE SET NULL,
  -- How a repayment was made; NULL for other kinds.
  method           text CHECK (method IS NULL OR method IN ('cash','mpesa')),
  reference        text,                 -- receipt number, M-Pesa code
  shift_id         uuid REFERENCES shift(id) ON DELETE SET NULL,  -- cash repayments count in this drawer
  note             text,
  recorded_by      text REFERENCES "user"(id) ON DELETE SET NULL,
  created_at       timestamptz NOT NULL DEFAULT now(),
  -- Order of recording: entries in one transaction share created_at.
  seq              bigint GENERATED ALWAYS AS IDENTITY,
  CHECK ((kind = 'repayment') = (method IS NOT NULL))
);
CREATE INDEX idx_credit_entry_customer ON credit_entry (organization_id, customer_id, seq);
CREATE INDEX idx_credit_entry_shift ON credit_entry (shift_id) WHERE shift_id IS NOT NULL;
CREATE INDEX idx_credit_entry_sale ON credit_entry (sale_id) WHERE sale_id IS NOT NULL;
-- A credit sale is recorded once, even if an offline sale is pushed twice.
CREATE UNIQUE INDEX uq_credit_entry_sale ON credit_entry (sale_id, kind) WHERE kind IN ('sale','reversal');

ALTER TABLE credit_entry ENABLE ROW LEVEL SECURITY;
CREATE POLICY credit_entry_rls ON credit_entry FOR ALL
  USING (organization_id = public.user_organization_id())
  WITH CHECK (organization_id = public.user_organization_id());
-- The ledger is never rewritten: a mistake is corrected with another entry.
REVOKE UPDATE, DELETE ON credit_entry FROM app_authenticated;

-- A credit sale synced from a till by someone who (no longer) holds
-- pos.credit: the debt is recorded, and the manager is told.
ALTER TABLE sync_issue DROP CONSTRAINT IF EXISTS sync_issue_kind_check;
ALTER TABLE sync_issue ADD CONSTRAINT sync_issue_kind_check CHECK (kind IN (
  'oversell','price_mismatch','override_used','late_sync','mpesa_unverified','shift_conflict','rejected_sale','credit_unpermitted'));

-- migrate:down
DELETE FROM sync_issue WHERE kind = 'credit_unpermitted';
ALTER TABLE sync_issue DROP CONSTRAINT IF EXISTS sync_issue_kind_check;
ALTER TABLE sync_issue ADD CONSTRAINT sync_issue_kind_check CHECK (kind IN (
  'oversell','price_mismatch','override_used','late_sync','mpesa_unverified','shift_conflict','rejected_sale'));
DROP TABLE IF EXISTS credit_entry;
DROP INDEX IF EXISTS idx_sale_customer;
ALTER TABLE payment DROP CONSTRAINT IF EXISTS payment_method_check;
ALTER TABLE payment ADD CONSTRAINT payment_method_check CHECK (method IN ('cash','mpesa','card'));
ALTER TABLE sale DROP CONSTRAINT IF EXISTS sale_payment_method_check;
ALTER TABLE sale ADD CONSTRAINT sale_payment_method_check CHECK (payment_method IN ('cash','mpesa','card','split'));
