"use client"

import { use } from "react"
import { StockCard } from "@/components/inventory/StockCard"

// One product's stock card (ADR-024). Gated by the inventory layout (products.view).
export default function StockCardPage({ params }: { params: Promise<{ productId: string }> }) {
  const { productId } = use(params)
  return <StockCard productId={productId} />
}
