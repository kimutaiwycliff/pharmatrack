-- migrate:up
-- "Close pharmacy" (platform console): for tenants that never started. Closing
-- locks the staff out at once and schedules a short-grace purge; the normal
-- "Schedule deletion" keeps its 30 days. `kind` tells them apart.
ALTER TABLE tenant_deletion
  ADD COLUMN kind        text NOT NULL DEFAULT 'delete' CHECK (kind IN ('delete', 'close')),
  ADD COLUMN notified_at timestamptz;   -- owner told by email (close only)

-- A permanent record of every closed / deleted tenant. organization_id is
-- intentionally NOT a foreign key (like trial_grant, 030) so the record
-- outlives the purge, which wipes the tenant's own audit_log with it.
CREATE TABLE closed_tenant (
  organization_id    text PRIMARY KEY,
  name               text NOT NULL,
  owner_email        text,
  signed_up_at       timestamptz,
  kind               text NOT NULL CHECK (kind IN ('delete', 'close')),
  reason             text,
  closed_at          timestamptz NOT NULL DEFAULT now(),
  closed_by          text,              -- user id (no FK: the operator may be removed)
  closed_by_email    text,
  scheduled_purge_at timestamptz,
  reopened_at        timestamptz,
  purged_at          timestamptz,
  freed_accounts     integer
);
CREATE INDEX idx_closed_tenant_closed ON closed_tenant (closed_at DESC);

-- Operator-only: RLS on with NO app_authenticated policy (same as tenant_deletion).
ALTER TABLE closed_tenant ENABLE ROW LEVEL SECURITY;

-- migrate:down
DROP TABLE IF EXISTS closed_tenant;
ALTER TABLE tenant_deletion DROP COLUMN IF EXISTS notified_at, DROP COLUMN IF EXISTS kind;
