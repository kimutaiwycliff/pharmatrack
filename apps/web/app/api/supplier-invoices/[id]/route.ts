import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { eq } from "drizzle-orm"
import { withTenant, supplier_invoice, audit_log } from "@pharmatrack/db"
import { getApiContext } from "@/lib/api-auth"
import { zUuid } from "@/lib/api/validation"
import { zodErrorResponse } from "@/lib/api/errors"
import { loadInvoice } from "@/lib/purchasing/invoiceQueries"
import { findDuplicateInvoice, nairobiToday } from "@/lib/purchasing/invoices"

const VIEW = ["purchasing.manage", "purchasing.receive", "stock.receive"] as const

/** GET /api/supplier-invoices/:id — invoice, its lines and where each batch went. */
export async function GET(_request: NextRequest, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params
  if (!zUuid().safeParse(id).success) return NextResponse.json({ error: "Invoice not found" }, { status: 404 })
  const ctx = await getApiContext({ permission: [...VIEW] })
  if ("error" in ctx) return ctx.error
  const invoice = await withTenant(ctx, (db) => loadInvoice(db, id, ctx.permissions.includes("cost.view")))
  if (!invoice) return NextResponse.json({ error: "Invoice not found" }, { status: 404 })
  return NextResponse.json({ invoice })
}

const patchSchema = z.object({
  invoice_number: z.string().trim().min(1).max(80).optional(),
  invoice_date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional(),
  invoice_total: z.number().nonnegative().max(1_000_000_000).nullable().optional(),
  notes: z.string().trim().max(500).nullable().optional(),
  confirm_duplicate: z.boolean().optional(),
}).refine((d) => Object.keys(d).some((k) => k !== "confirm_duplicate"), { message: "Nothing to change" })

/**
 * PATCH /api/supplier-invoices/:id — correct what was typed off the paper
 * invoice (number, date, printed total, notes). Lines are what went into
 * stock and never change here; a wrong quantity is a stock adjustment. Every
 * correction is in the audit trail with its old and new values.
 */
export async function PATCH(request: NextRequest, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params
  if (!zUuid().safeParse(id).success) return NextResponse.json({ error: "Invoice not found" }, { status: 404 })
  const ctx = await getApiContext({ permission: ["purchasing.manage", "stock.adjust"] })
  if ("error" in ctx) return ctx.error
  const parsed = patchSchema.safeParse(await request.json())
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const d = parsed.data
  const canSeeCost = ctx.permissions.includes("cost.view")
  if (d.invoice_total !== undefined && !canSeeCost) {
    return NextResponse.json({ error: "Changing the invoice total needs permission to see costs" }, { status: 403 })
  }
  if (d.invoice_date && d.invoice_date > nairobiToday()) {
    return NextResponse.json({ error: "The invoice date can't be in the future" }, { status: 400 })
  }

  const out = await withTenant(ctx, async (db) => {
    const [before] = await db.select().from(supplier_invoice).where(eq(supplier_invoice.id, id)).limit(1)
    if (!before) return { status: 404, body: { error: "Invoice not found" } as Record<string, unknown> }

    if (d.invoice_number && d.invoice_number.toLowerCase() !== (before.invoice_number ?? "").trim().toLowerCase() && !d.confirm_duplicate) {
      const dupe = await findDuplicateInvoice(db, before.supplier_id, d.invoice_number)
      if (dupe && dupe.id !== id) {
        return {
          status: 409,
          body: { error: `Invoice ${dupe.invoice_number} from this supplier was already received`, code: "duplicate_invoice", existing: dupe },
        }
      }
    }

    const set: Partial<typeof supplier_invoice.$inferInsert> = { updated_at: new Date() }
    const changes: Record<string, { from: unknown; to: unknown }> = {}
    const change = <K extends "invoice_number" | "invoice_date" | "invoice_total" | "notes">(key: K, to: (typeof supplier_invoice.$inferInsert)[K]) => {
      const from = before[key]
      if ((from ?? null) === (to ?? null)) return
      set[key] = to
      changes[key] = { from, to }
    }
    if (d.invoice_number !== undefined) change("invoice_number", d.invoice_number)
    if (d.invoice_date !== undefined) change("invoice_date", d.invoice_date)
    if (d.invoice_total !== undefined) change("invoice_total", d.invoice_total == null ? null : (Math.round(d.invoice_total * 100) / 100).toFixed(2))
    if (d.notes !== undefined) change("notes", d.notes || null)
    if (Object.keys(changes).length === 0) return { status: 200, body: { unchanged: true } as Record<string, unknown> }

    await db.update(supplier_invoice).set(set).where(eq(supplier_invoice.id, id))
    await db.insert(audit_log).values({
      organization_id: ctx.organizationId, actor_id: ctx.userId, action: "supplier_invoice.edit",
      entity: "supplier_invoice", entity_id: id, diff: { changes, duplicate_confirmed: d.confirm_duplicate ? true : undefined },
    })
    return { status: 200, body: { invoice: await loadInvoice(db, id, canSeeCost) } as Record<string, unknown> }
  })
  return NextResponse.json(out.body, { status: out.status })
}
