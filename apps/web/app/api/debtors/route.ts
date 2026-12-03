import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { withTenant } from "@pharmatrack/db"
import { getApiContext } from "@/lib/api-auth"
import { zodErrorResponse } from "@/lib/api/errors"
import { listDebtors } from "@/lib/credit/queries"

const querySchema = z.object({
  q: z.string().trim().max(80).optional(),
  // "all" includes customers who have paid everything back.
  show: z.enum(["owing", "all"]).default("owing"),
  limit: z.coerce.number().int().min(1).max(500).default(50),
  offset: z.coerce.number().int().min(0).default(0),
  format: z.enum(["json", "csv"]).default("json"),
})

const csvCell = (v: unknown) => {
  const s = v == null ? "" : String(v)
  return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s
}

/** GET /api/debtors — customers who owe money from credit sales (ADR-026). */
export async function GET(request: NextRequest) {
  const ctx = await getApiContext({ permission: "credit.manage" })
  if ("error" in ctx) return ctx.error
  const parsed = querySchema.safeParse(Object.fromEntries(request.nextUrl.searchParams))
  if (!parsed.success) return zodErrorResponse(parsed.error)
  const p = parsed.data
  const csv = p.format === "csv"
  const out = await withTenant(ctx, (db) => listDebtors(db, {
    q: p.q, owing: p.show === "owing", limit: csv ? 10_000 : p.limit, offset: csv ? 0 : p.offset,
  }))
  if (!csv) return NextResponse.json(out)
  const head = ["customer", "phone", "owes_kes", "total_on_credit_kes", "repaid_kes", "credit_sales", "last_credit_sale", "last_payment"]
  const lines = out.debtors.map((d) => [d.full_name, d.phone, d.balance.toFixed(2), d.total_credit.toFixed(2), d.total_repaid.toFixed(2),
    d.credit_sales, d.last_credit_at ?? "", d.last_payment_at ?? ""].map(csvCell).join(","))
  return new NextResponse([head.join(","), ...lines].join("\n"), {
    headers: { "Content-Type": "text/csv; charset=utf-8", "Content-Disposition": `attachment; filename="debtors.csv"` },
  })
}
