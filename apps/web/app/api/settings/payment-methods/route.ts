import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { sql } from "drizzle-orm"
import { audit_log, dbAdmin, org_settings } from "@pharmatrack/db"
import { paymentMethodsError } from "@pharmatrack/core"
import { getApiContext } from "@/lib/api-auth"
import { loadPaymentMethods } from "@/lib/payments/settings"

// Settings → Payments → "Ways to pay". Anyone signed in may read it (every
// till needs it); only the owner may change how the pharmacy takes money.

// credit is optional so an older settings screen (without the switch) keeps
// the current choice instead of failing.
const schema = z.object({ cash: z.boolean(), mpesa: z.boolean(), card: z.boolean(), split: z.boolean(), credit: z.boolean().optional() }).strict()

export async function GET() {
  const ctx = await getApiContext()
  if ("error" in ctx) return ctx.error
  return NextResponse.json({ methods: await loadPaymentMethods(ctx.organizationId), can_edit: ctx.role === "owner" })
}

export async function PUT(request: NextRequest) {
  const ctx = await getApiContext()
  if ("error" in ctx) return ctx.error
  if (ctx.role !== "owner") {
    return NextResponse.json({ error: "Only the pharmacy owner can change this.", code: "owner_only" }, { status: 403 })
  }
  const parsed = schema.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return NextResponse.json({ error: "Invalid request" }, { status: 400 })
  const before = await loadPaymentMethods(ctx.organizationId)
  const next = { ...parsed.data, credit: parsed.data.credit ?? before.credit }
  const invalid = paymentMethodsError(next)
  if (invalid) return NextResponse.json({ error: invalid }, { status: 400 })

  await dbAdmin().insert(org_settings).values({ organization_id: ctx.organizationId, settings: { payment_methods: next } })
    .onConflictDoUpdate({
      target: org_settings.organization_id,
      set: { settings: sql`${org_settings.settings} || ${JSON.stringify({ payment_methods: next })}::jsonb`, updated_at: new Date() },
    })
  await dbAdmin().insert(audit_log).values({
    organization_id: ctx.organizationId, actor_id: ctx.userId, action: "settings.payment_methods", entity: "organization", entity_id: ctx.organizationId,
    diff: { before, after: next },
  })
  return NextResponse.json({ methods: next })
}
