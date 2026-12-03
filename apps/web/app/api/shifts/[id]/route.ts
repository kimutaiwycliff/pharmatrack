import { NextRequest, NextResponse } from "next/server"
import { and, eq } from "drizzle-orm"
import { withTenant, shift, sale, user, staff_profile } from "@pharmatrack/db"
import { addChannels, emptyChannels } from "@pharmatrack/core"
import { loadSaleChannels } from "@/lib/payments/channels"
import { getTenantContext, requireActiveSubscription } from "@/lib/auth/helpers"
import { serializeShift } from "@/lib/shifts/serialize"
import { shiftCashRepayments } from "@/lib/credit/ledger"

export async function GET(_request: NextRequest, { params }: { params: Promise<{ id: string }> }) {
  const { id } = await params
  const ctx = await getTenantContext()
  if (!ctx) return NextResponse.json({ error: "Unauthorized" }, { status: 401 })
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr

  return withTenant(ctx, async (db) => {
    const [found] = await db.select({ row: shift, full_name: user.name, role: staff_profile.role })
      .from(shift)
      .leftJoin(user, eq(user.id, shift.cashier_id))
      .leftJoin(staff_profile, eq(staff_profile.user_id, shift.cashier_id))
      .where(eq(shift.id, id)).limit(1)
    if (!found || (!ctx.permissions.includes("shifts.view_all") && found.row.cashier_id !== ctx.userId)) {
      return NextResponse.json({ error: "Shift not found" }, { status: 404 })
    }

    const sales = await db.select({ id: sale.id, total_amount: sale.total_amount, payment_method: sale.payment_method })
      .from(sale).where(and(eq(sale.shift_id, id), eq(sale.status, "completed")))

    // Real per-method totals from the payment table - correctly includes the
    // cash/mpesa portions of split-tender sales (sale.payment_method alone
    // can't tell you how much of a split sale was cash), and card.
    const channels = await loadSaleChannels(db, sales)
    let paid = emptyChannels()
    let total = 0, split = 0
    for (const s of sales) {
      total += Number(s.total_amount)
      if (s.payment_method === "split") split += Number(s.total_amount)
      paid = addChannels(paid, channels.get(s.id) ?? emptyChannels())
    }
    const totals = { count: sales.length, total, split, cash: paid.cash / 100, mpesa: paid.mpesa / 100, card: paid.card / 100, credit: paid.credit / 100 }
    // Cash debt repayments taken this shift are in the drawer too (ADR-026).
    const cashRepayments = await shiftCashRepayments(db, id)

    const mapped = serializeShift(found.row)
    const variance = mapped.closing_cash != null ? mapped.closing_cash - (mapped.opening_float + totals.cash + cashRepayments) : null

    return NextResponse.json({
      shift: {
        ...mapped,
        profiles: { full_name: found.full_name ?? "—", role: found.role ?? "cashier" },
        sale_count: totals.count, total_sales: totals.total,
        cash_sales: totals.cash, mpesa_sales: totals.mpesa, card_sales: totals.card, split_sales: totals.split,
        credit_sales: totals.credit, cash_repayments: cashRepayments, variance,
      },
    })
  })
}
