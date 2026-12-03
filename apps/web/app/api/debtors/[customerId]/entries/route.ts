import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { and, desc, eq, isNull, sql } from "drizzle-orm"
import { withTenant, credit_entry, customer, shift, audit_log } from "@pharmatrack/db"
import { toCents } from "@pharmatrack/core"
import { getApiContext } from "@/lib/api-auth"
import { zUuid } from "@/lib/api/validation"
import { zodErrorResponse } from "@/lib/api/errors"
import { customerBalance, loadStatement } from "@/lib/credit/queries"

const bodySchema = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("repayment"),
    amount: z.number().positive().max(100_000_000),
    method: z.enum(["cash", "mpesa"]),
    // The M-Pesa code, or a receipt book number for cash.
    reference: z.string().trim().max(40).nullable().optional(),
    note: z.string().trim().max(300).nullable().optional(),
  }),
  z.object({
    kind: z.literal("write_off"),
    amount: z.number().positive().max(100_000_000),
    // Why the pharmacy is giving up on it: required, it's the audit trail.
    note: z.string().trim().min(3).max(300),
  }),
])

/**
 * POST /api/debtors/:customerId/entries — record a repayment (credit.manage)
 * or write off part of the balance (credit.write_off). Never more than is
 * owed. A cash repayment counts in the open shift of whoever records it, so
 * the drawer balances at close (ADR-026). Every entry is audited.
 */
export async function POST(request: NextRequest, { params }: { params: Promise<{ customerId: string }> }) {
  const { customerId } = await params
  if (!zUuid().safeParse(customerId).success) return NextResponse.json({ error: "Customer not found" }, { status: 404 })
  const ctx = await getApiContext({ permission: "credit.manage" })
  if ("error" in ctx) return ctx.error
  const parsed = bodySchema.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const d = parsed.data
  if (d.kind === "write_off" && !ctx.permissions.includes("credit.write_off")) {
    return NextResponse.json({ error: "Only the owner (or someone they allow) can write off a debt." }, { status: 403 })
  }
  if (d.kind === "repayment" && d.method === "mpesa" && !d.reference) {
    return NextResponse.json({ error: "Enter the M-Pesa code from the customer's message", code: "reference_required" }, { status: 400 })
  }

  const out = await withTenant(ctx, async (db) => {
    const [c] = await db.select({ id: customer.id, full_name: customer.full_name }).from(customer).where(eq(customer.id, customerId)).limit(1)
    if (!c) return { status: 404, body: { error: "Customer not found" } as Record<string, unknown> }
    // One entry at a time per customer, so two people can't both take the last shilling.
    await db.execute(sql`select pg_advisory_xact_lock(hashtext(${"credit:" + customerId}))`)
    const owedCents = toCents(await customerBalance(db, customerId))
    const amountCents = toCents(d.amount)
    if (owedCents <= 0) return { status: 409, body: { error: `${c.full_name} doesn't owe anything.`, code: "nothing_owed" } as Record<string, unknown> }
    if (amountCents > owedCents) {
      return { status: 409, body: { error: `That's more than ${c.full_name} owes (KES ${(owedCents / 100).toFixed(2)}).`, code: "more_than_owed", owed: owedCents / 100 } as Record<string, unknown> }
    }

    // Cash goes into the drawer of the recorder's open shift, if they have one.
    const [open] = d.kind === "repayment"
      ? await db.select({ id: shift.id, branch_id: shift.branch_id }).from(shift)
          .where(and(eq(shift.cashier_id, ctx.userId), isNull(shift.closed_at))).orderBy(desc(shift.opened_at)).limit(1)
      : []
    const [entry] = await db.insert(credit_entry).values({
      organization_id: ctx.organizationId,
      branch_id: open?.branch_id ?? null,
      customer_id: customerId,
      kind: d.kind,
      amount: (amountCents / 100).toFixed(2),
      method: d.kind === "repayment" ? d.method : null,
      reference: d.kind === "repayment" ? (d.reference || null) : null,
      shift_id: d.kind === "repayment" && d.method === "cash" ? (open?.id ?? null) : null,
      note: d.note || null,
      recorded_by: ctx.userId,
    }).returning()
    await db.insert(audit_log).values({
      organization_id: ctx.organizationId, actor_id: ctx.userId,
      action: d.kind === "repayment" ? "credit.repayment" : "credit.write_off",
      entity: "customer", entity_id: customerId,
      diff: {
        entry_id: entry!.id, amount: amountCents / 100, owed_before: owedCents / 100, owed_after: (owedCents - amountCents) / 100,
        method: entry!.method, reference: entry!.reference, note: entry!.note, shift_id: entry!.shift_id,
      },
    })
    return {
      status: 201,
      body: { entry_id: entry!.id, in_shift: !!entry!.shift_id, statement: await loadStatement(db, customerId) } as Record<string, unknown>,
    }
  })
  return NextResponse.json(out.body, { status: out.status })
}
