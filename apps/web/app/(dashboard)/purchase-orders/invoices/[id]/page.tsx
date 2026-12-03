"use client"

import { use } from "react"
import { InvoiceDetail } from "@/components/purchasing/InvoiceDetail"

// One supplier invoice (ADR-025). Gated by the purchase-orders layout.
export default function SupplierInvoicePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = use(params)
  return <InvoiceDetail id={id} />
}
