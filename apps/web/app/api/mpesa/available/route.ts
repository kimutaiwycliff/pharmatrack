import { NextResponse } from "next/server"
import { getTenantContext, requireActiveSubscription } from "@/lib/auth/helpers"
import { mpesaStkAvailability } from "@/lib/mpesa/config"
import { loadPaymentMethods } from "@/lib/payments/settings"

// Lightweight check any staff can call so the POS knows what to offer:
// - available: STK push (plan includes STK (Growth+) AND config is on), vs manual confirm
// - methods: the ways to pay the owner accepts (Settings → Payments)
export async function GET() {
  const ctx = await getTenantContext()
  if (!ctx) return NextResponse.json({ error: "Unauthorized" }, { status: 401 })
  const subErr = await requireActiveSubscription(ctx.organizationId)
  if (subErr) return subErr
  const [stk, methods] = await Promise.all([mpesaStkAvailability(ctx.organizationId), loadPaymentMethods(ctx.organizationId)])
  return NextResponse.json({ ...stk, methods })
}
