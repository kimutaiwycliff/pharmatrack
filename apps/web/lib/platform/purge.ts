import { eq, inArray } from "drizzle-orm"
import { closed_tenant, dbAdmin, organization, tenant_deletion, user } from "@pharmatrack/db"
import { ownerContact } from "@/lib/notifications/billing"
import { soleTenantUserIds } from "./close"
import { deleteOrganizationImages } from "@/lib/products/images"

type AdminDb = ReturnType<typeof dbAdmin>

/**
 * Permanently purge a tenant and ALL its data. Every organization_id-scoped table
 * is FK'd to organization ON DELETE CASCADE, so deleting the organization row
 * wipes branches, products, inventory, sales, customers, subscription + payments,
 * staff_profile, member, invitation, org_settings, tenant_deletion and audit_log.
 *
 * Staff LOGIN accounts belonging SOLELY to this tenant are then removed (cascading
 * their sessions + accounts) so the email is free to sign up again. Platform
 * operators and users who also belong to another org are preserved.
 *
 * A row in closed_tenant (migration 048, no FK) records that it happened —
 * the tenant's own audit_log goes with it. `actor` is the operator for
 * "Delete now"; the cron passes none and the schedule's requester is kept.
 *
 * Returns the number of freed login accounts. Runs in a single transaction.
 */
export async function purgeTenant(db: AdminDb, orgId: string, actor?: { id: string; email: string | null }): Promise<number> {
  const owner = await ownerContact(orgId)
  let freedAccounts = 0
  await db.transaction(async (tx) => {
    const [org] = await tx.select().from(organization).where(eq(organization.id, orgId)).limit(1)
    if (!org) return
    const [pending] = await tx.select().from(tenant_deletion).where(eq(tenant_deletion.organization_id, orgId)).limit(1)
    // Accounts solely in this org and not platform operators — computed while the
    // member rows still exist (before the cascading delete).
    const ids = await soleTenantUserIds(tx as unknown as AdminDb, orgId)

    await tx.delete(organization).where(eq(organization.id, orgId))

    if (ids.length) {
      await tx.delete(user).where(inArray(user.id, ids))
      freedAccounts = ids.length
    }

    const now = new Date()
    await tx.insert(closed_tenant).values({
      organization_id: orgId, name: org.name, owner_email: owner?.email ?? null, signed_up_at: org.createdAt,
      kind: pending?.kind ?? "delete", reason: pending?.reason ?? null, closed_at: pending?.requested_at ?? now,
      closed_by: actor?.id ?? pending?.requested_by ?? null, closed_by_email: actor?.email ?? null,
      scheduled_purge_at: pending?.scheduled_purge_at ?? null, purged_at: now, freed_accounts: freedAccounts,
    }).onConflictDoUpdate({ target: closed_tenant.organization_id, set: { purged_at: now, freed_accounts: freedAccounts } })
  })
  // Its product photos go with it (storage isn't part of the database cascade).
  await deleteOrganizationImages(orgId)
  return freedAccounts
}
