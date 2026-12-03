import { NextRequest, NextResponse } from "next/server"
import { withTenant } from "@pharmatrack/db"
import { getApiContext } from "@/lib/api-auth"
import { zUuid } from "@/lib/api/validation"
import { loadStatement } from "@/lib/credit/queries"

/** GET /api/debtors/:customerId — the customer's credit statement (ADR-026). */
export async function GET(_request: NextRequest, { params }: { params: Promise<{ customerId: string }> }) {
  const { customerId } = await params
  if (!zUuid().safeParse(customerId).success) return NextResponse.json({ error: "Customer not found" }, { status: 404 })
  const ctx = await getApiContext({ permission: "credit.manage" })
  if ("error" in ctx) return ctx.error
  const statement = await withTenant(ctx, (db) => loadStatement(db, customerId))
  if (!statement) return NextResponse.json({ error: "Customer not found" }, { status: 404 })
  return NextResponse.json(statement)
}
