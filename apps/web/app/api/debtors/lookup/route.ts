import { NextRequest, NextResponse } from "next/server"
import { z } from "zod"
import { withTenant } from "@pharmatrack/db"
import { isValidKeMobile } from "@pharmatrack/core"
import { getApiContext } from "@/lib/api-auth"
import { lookupByPhone } from "@/lib/credit/queries"

const querySchema = z.object({ phone: z.string().trim().min(9).max(20) })

/** GET /api/debtors/lookup?phone= — at the till, before a credit sale: who is
 *  this number, and what do they owe already? (ADR-026) */
export async function GET(request: NextRequest) {
  const ctx = await getApiContext({ permission: ["pos.credit", "credit.manage"] })
  if ("error" in ctx) return ctx.error
  const parsed = querySchema.safeParse({ phone: request.nextUrl.searchParams.get("phone") ?? "" })
  if (!parsed.success || !isValidKeMobile(parsed.data.phone)) {
    return NextResponse.json({ error: "Enter a valid Kenyan mobile number" }, { status: 400 })
  }
  const out = await withTenant(ctx, (db) => lookupByPhone(db, parsed.data.phone))
  return NextResponse.json(out)
}
