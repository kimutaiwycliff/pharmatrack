import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { getPlatformContext } from "@/lib/platform"
import { CloseError, closeTenant, sendClosedNotice } from "@/lib/platform/close"

// Operator console → "Close pharmacy": one or many never-started tenants
// (zero sales) at once. Each is checked and closed on its own, so one with
// sales doesn't stop the rest. Operator-only.

const schema = z.object({
  org_ids: z.array(z.string().min(1).max(64)).min(1).max(100),
  reason: z.string().trim().max(500).optional(),
  // Email the owner "we've closed it — reply within 7 days to keep it".
  notify: z.boolean().default(true),
}).strict()

export async function POST(request: NextRequest) {
  const ctx = await getPlatformContext()
  if (!ctx) return NextResponse.json({ error: "Forbidden" }, { status: 403 })
  const parsed = schema.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return NextResponse.json({ error: "Pick at least one pharmacy" }, { status: 400 })
  const { org_ids, reason, notify } = parsed.data
  const actor = { id: ctx.user.id, email: ctx.user.email ?? null }

  const results: Array<{ org_id: string; ok: boolean; name?: string; error?: string; email?: "sent" | "skipped" | "failed" }> = []
  for (const orgId of [...new Set(org_ids)]) {
    try {
      const r = await closeTenant(ctx.db, { orgId, actor, reason: reason || null })
      const email = notify ? await sendClosedNotice(ctx.db, orgId, r.name, r.scheduledPurgeAt).catch(() => "failed" as const) : undefined
      console.warn(`[platform] tenant "${r.name}" (${orgId}) CLOSED by ${actor.email ?? actor.id}; locked out ${r.lockedOut}, unpaired ${r.devicesUnpaired}, purge ${r.scheduledPurgeAt.toISOString()}`)
      results.push({ org_id: orgId, ok: true, name: r.name, email })
    } catch (err) {
      if (!(err instanceof CloseError)) console.error(`[platform] close failed for ${orgId}:`, err)
      results.push({ org_id: orgId, ok: false, error: err instanceof CloseError ? err.message : "Couldn't close this pharmacy" })
    }
  }
  return NextResponse.json({ closed: results.filter((r) => r.ok).length, results })
}
