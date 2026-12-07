import { NextRequest, NextResponse } from "next/server"
import { dbAdmin } from "@pharmatrack/db"
import { sweepOrphanedImages } from "@/lib/products/images"

// Deletes product photos no product uses: ones replaced or removed before
// edits cleaned up after themselves, uploads never saved (kept 48 h first),
// and photos of purged pharmacies. Called daily by the worker, secured by
// CRON_SECRET; idempotent.
export const dynamic = "force-dynamic"

export async function GET(request: NextRequest) {
  const secret = process.env.CRON_SECRET
  if (!secret || request.headers.get("authorization") !== `Bearer ${secret}`) {
    return NextResponse.json({ error: "Unauthorized" }, { status: 401 })
  }
  const result = await sweepOrphanedImages(dbAdmin())
  if (result.deleted > 0) console.warn(`[cron] product images: deleted ${result.deleted} unused of ${result.checked}`)
  return NextResponse.json({ ok: true, ...result })
}
