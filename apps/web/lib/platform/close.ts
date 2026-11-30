import "server-only"
import { and, eq, inArray, isNull, sql } from "drizzle-orm"
import {
  closed_tenant, dbAdmin, device, member, organization, sale, session, subscription, tenant_deletion, user,
} from "@pharmatrack/db"
import { ownerContact } from "@/lib/notifications/billing"
import { platformReplyTo, sendEmail } from "@/lib/notifications/email"
import { closedNoticeEmail } from "@/lib/notifications/closed"

// "Close pharmacy" (platform console): for a tenant that signed up but never
// sold anything. Unlike "Schedule deletion" (30 days, staff merely hit the
// subscription wall), closing locks everyone out at once — logins banned,
// sessions ended, tills and phones unpaired — takes the tenant out of the
// operator's insights, and purges it after a short grace. Reopening inside the
// grace lifts the ban (tills must be paired again).

type AdminDb = ReturnType<typeof dbAdmin>

export const CLOSE_GRACE_DAYS = 7
/** banReason on logins locked by a close, so reopening lifts only those bans. */
export const CLOSED_BAN_REASON = "pharmacy_closed"

export class CloseError extends Error {
  constructor(message: string, readonly code: "not_found" | "has_sales" = "not_found") { super(message) }
}

/** Logins that belong only to this tenant and aren't platform operators. */
export async function soleTenantUserIds(db: AdminDb, orgId: string): Promise<string[]> {
  const rows = (await db.execute(sql`
    SELECT u."id" AS id
    FROM "user" u
    JOIN "member" m ON m."userId" = u."id" AND m."organizationId" = ${orgId}
    WHERE NOT EXISTS (SELECT 1 FROM "member" m2 WHERE m2."userId" = u."id" AND m2."organizationId" <> ${orgId})
      AND NOT EXISTS (SELECT 1 FROM "platform_admin" p WHERE p."user_id" = u."id")
  `)) as unknown as Array<{ id: string }>
  return rows.map((r) => r.id)
}

export interface CloseResult {
  organizationId: string
  name: string
  scheduledPurgeAt: Date
  lockedOut: number
  devicesUnpaired: number
}

/** Close one never-started tenant. Throws CloseError if it isn't closable. */
export async function closeTenant(
  db: AdminDb,
  args: { orgId: string; actor: { id: string; email: string | null }; reason: string | null },
): Promise<CloseResult> {
  const [org] = await db.select().from(organization).where(eq(organization.id, args.orgId)).limit(1)
  if (!org) throw new CloseError("Pharmacy not found")
  const [salesRow] = await db.select({ n: sql<number>`count(*)::int` }).from(sale).where(eq(sale.organization_id, args.orgId))
  const sales = salesRow?.n ?? 0
  if (sales > 0) {
    throw new CloseError(`${org.name} has ${sales} sale${sales === 1 ? "" : "s"} — use “Schedule deletion” instead.`, "has_sales")
  }

  const purgeAt = new Date(Date.now() + CLOSE_GRACE_DAYS * 86_400_000)
  const owner = await ownerContact(args.orgId)
  let lockedOut = 0
  let devicesUnpaired = 0

  await db.transaction(async (tx) => {
    const [existing] = await tx.select().from(tenant_deletion).where(eq(tenant_deletion.organization_id, args.orgId)).limit(1)
    const [sub] = await tx.select({ status: subscription.status }).from(subscription).where(eq(subscription.organization_id, args.orgId)).limit(1)
    // Keep the ORIGINAL status across re-closes so reopening restores it.
    const prevStatus = existing?.prev_subscription_status ?? sub?.status ?? null

    await tx.insert(tenant_deletion).values({
      organization_id: args.orgId, scheduled_purge_at: purgeAt, requested_by: args.actor.id,
      prev_subscription_status: prevStatus, reason: args.reason, kind: "close",
    }).onConflictDoUpdate({
      target: tenant_deletion.organization_id,
      set: { scheduled_purge_at: purgeAt, requested_by: args.actor.id, requested_at: new Date(), reason: args.reason, kind: "close" },
    })
    if (sub) await tx.update(subscription).set({ status: "cancelled", updated_at: new Date() }).where(eq(subscription.organization_id, args.orgId))

    // Lock out: ban the logins, end their sessions, unpair every device.
    const ids = await soleTenantUserIds(tx as unknown as AdminDb, args.orgId)
    if (ids.length) {
      await tx.update(user).set({ banned: true, banReason: CLOSED_BAN_REASON, banExpires: null }).where(inArray(user.id, ids))
      await tx.delete(session).where(inArray(session.userId, ids))
    }
    lockedOut = ids.length
    const unpaired = await tx.update(device).set({ revoked_at: new Date() })
      .where(and(eq(device.organization_id, args.orgId), isNull(device.revoked_at))).returning({ id: device.id })
    devicesUnpaired = unpaired.length

    const record = {
      name: org.name, owner_email: owner?.email ?? null, signed_up_at: org.createdAt, kind: "close" as const,
      reason: args.reason, closed_at: new Date(), closed_by: args.actor.id, closed_by_email: args.actor.email,
      scheduled_purge_at: purgeAt, reopened_at: null,
    }
    await tx.insert(closed_tenant).values({ organization_id: args.orgId, ...record })
      .onConflictDoUpdate({ target: closed_tenant.organization_id, set: record })
  })

  return { organizationId: args.orgId, name: org.name, scheduledPurgeAt: purgeAt, lockedOut, devicesUnpaired }
}

/**
 * Undo a close or a scheduled deletion inside its grace: restore the
 * subscription and lift the bans a close put on. Tills and phones stay
 * unpaired (they pair again from Settings → Devices). False if none pending.
 */
export async function reopenTenant(db: AdminDb, orgId: string): Promise<boolean> {
  const [existing] = await db.select().from(tenant_deletion).where(eq(tenant_deletion.organization_id, orgId)).limit(1)
  if (!existing) return false
  await db.transaction(async (tx) => {
    if (existing.prev_subscription_status) {
      await tx.update(subscription).set({ status: existing.prev_subscription_status, updated_at: new Date() })
        .where(eq(subscription.organization_id, orgId))
    }
    const members = await tx.select({ id: member.userId }).from(member).where(eq(member.organizationId, orgId))
    if (members.length) {
      await tx.update(user).set({ banned: false, banReason: null, banExpires: null })
        .where(and(inArray(user.id, members.map((m) => m.id)), eq(user.banReason, CLOSED_BAN_REASON)))
    }
    await tx.delete(tenant_deletion).where(eq(tenant_deletion.organization_id, orgId))
    await tx.update(closed_tenant).set({ reopened_at: new Date(), scheduled_purge_at: null }).where(eq(closed_tenant.organization_id, orgId))
  })
  return true
}

/** Email the owner that the pharmacy is closed and how to keep it. Records notified_at when sent. */
export async function sendClosedNotice(db: AdminDb, orgId: string, name: string, purgeAt: Date): Promise<"sent" | "skipped" | "failed"> {
  const owner = await ownerContact(orgId)
  if (!owner?.email) return "skipped"
  const replyTo = platformReplyTo()
  const { subject, html } = closedNoticeEmail({ orgName: name, ownerName: owner.name, purgeAt, replyTo })
  const r = await sendEmail(owner.email, subject, html, { replyTo })
  if (r.status === "sent") {
    await db.update(tenant_deletion).set({ notified_at: new Date() }).where(eq(tenant_deletion.organization_id, orgId))
  }
  return r.status
}
