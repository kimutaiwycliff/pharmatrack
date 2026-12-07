-- migrate:up
-- A till uploaded a sale whose offline receipt number another sale already
-- holds (a counter reset, reinstall, or a phone moved back to an older app).
-- It used to be answered "duplicate" and silently dropped; now it's kept
-- under a suffixed number (…-2) and the manager is told.
ALTER TABLE sync_issue DROP CONSTRAINT IF EXISTS sync_issue_kind_check;
ALTER TABLE sync_issue ADD CONSTRAINT sync_issue_kind_check CHECK (kind IN (
  'oversell','price_mismatch','override_used','late_sync','mpesa_unverified','shift_conflict','rejected_sale','credit_unpermitted','receipt_clash'));

-- migrate:down
DELETE FROM sync_issue WHERE kind = 'receipt_clash';
ALTER TABLE sync_issue DROP CONSTRAINT IF EXISTS sync_issue_kind_check;
ALTER TABLE sync_issue ADD CONSTRAINT sync_issue_kind_check CHECK (kind IN (
  'oversell','price_mismatch','override_used','late_sync','mpesa_unverified','shift_conflict','rejected_sale','credit_unpermitted'));
