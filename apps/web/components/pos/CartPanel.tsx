"use client"

import { ShoppingCart, AlertTriangle, ChevronDown, Send, Banknote, Smartphone, CreditCard, SplitSquareHorizontal, NotebookPen } from "lucide-react"
import { DEFAULT_PAYMENT_METHODS, type PaymentMethodSettings } from "@pharmatrack/core"
import { PAY_KEYS } from "@/lib/payments/methods"
import { Button } from "@/components/ui/button"
import { useCartStore, cartSubtotal, cartTotal, formatKES } from "@/lib/store/cartStore"
import { CartLine } from "./CartLine"

type PayModal = "cash" | "mpesa" | "card" | "split" | "credit"

interface Props {
  receiptNumber?: string
  cashierName: string
  onPay: (method: PayModal) => void
  submitting: boolean
  /** When provided (mobile sheet), shows a collapse handle to dismiss the cart. */
  onClose?: () => void
  /** Order desk in a cashier-station branch (ADR-021): the main action sends
   *  the order to the cashier. Pay buttons show only with `showPay`. */
  onSend?: () => void
  showPay?: boolean
  /** The pharmacy's accepted ways to pay; defaults to the pre-setting buttons. */
  methods?: PaymentMethodSettings
}

const PAY_GRID: Record<number, string> = { 1: "grid-cols-1", 2: "grid-cols-2", 3: "grid-cols-3", 4: "grid-cols-2 sm:grid-cols-4", 5: "grid-cols-2 sm:grid-cols-5" }

const PAY_BUTTONS = [
  { method: "cash", label: "CASH", icon: Banknote, primary: false },
  { method: "mpesa", label: "M-PESA", icon: Smartphone, primary: true },
  { method: "card", label: "CARD", icon: CreditCard, primary: false },
  { method: "split", label: "SPLIT", icon: SplitSquareHorizontal, primary: false },
  { method: "credit", label: "CREDIT", icon: NotebookPen, primary: false },
] as const

export function CartPanel({ receiptNumber, cashierName, onPay, submitting, onClose, onSend, showPay = true, methods = DEFAULT_PAYMENT_METHODS }: Props) {
  const payButtons = PAY_BUTTONS.filter((b) => methods[b.method]).map((b) => ({ ...b, key: PAY_KEYS[b.method] }))
  const items = useCartStore((s) => s.items)
  const discount = useCartStore((s) => s.discount)
  const setDiscount = useCartStore((s) => s.setDiscount)
  const subtotal = cartSubtotal(items)
  const total = cartTotal(items, discount)
  const hasItems = items.length > 0

  // Most restrictive product discount cap across all cart items
  const maxAllowedDiscount = (() => {
    const limits = items
      .map(i => i.max_discount_percent)
      .filter((v): v is number => v !== null && v !== undefined)
    if (limits.length === 0) return null
    const minPct = Math.min(...limits)
    return (subtotal * minPct) / 100
  })()
  const discountExceedsLimit = maxAllowedDiscount !== null && discount > maxAllowedDiscount

  return (
    <div className="flex flex-col h-full">
      {/* Mobile grab handle / collapse (sheet only) */}
      {onClose && (
        <button
          onClick={onClose}
          className="md:hidden shrink-0 flex flex-col items-center pt-2.5 pb-1.5 gap-1 text-[var(--pt-text-tertiary)]"
          aria-label="Close cart"
        >
          <span className="w-10 h-1 rounded-full bg-[var(--pt-border-strong)]" />
          <ChevronDown size={16} />
        </button>
      )}

      {/* Sale header */}
      <div className="px-4 sm:px-6 pt-3 sm:pt-5 pb-3 sm:pb-4 shrink-0">
        <div className="text-[11px] font-bold text-[var(--pt-green-600)] uppercase tracking-widest mb-1">
          {receiptNumber ? `Sale #${receiptNumber}` : "New Sale"}
        </div>
        <h1 className="text-xl sm:text-2xl font-bold tracking-tight">New Sale</h1>
        <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5">
          {new Date().toLocaleDateString("en-KE", {
            weekday: "short",
            day: "numeric",
            month: "long",
            year: "numeric",
            timeZone: "Africa/Nairobi",
          })} · Cashier: {cashierName}
        </p>
      </div>

      {/* Cart table */}
      <div className="flex-1 min-h-0 overflow-hidden bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] mx-4 sm:mx-6 flex flex-col">
        {/* Column headers */}
        <div className="flex justify-between gap-3 px-3 sm:px-5 py-3 text-[11px] font-bold text-[var(--pt-text-secondary)] uppercase tracking-wider border-b border-[var(--pt-border)] bg-[var(--pt-muted)] shrink-0">
          <span>Item · qty · unit</span>
          <span className="text-right">Subtotal</span>
        </div>

        {/* Cart items */}
        <div className="flex-1 overflow-y-auto">
          {!hasItems && (
            <div className="flex flex-col items-center justify-center h-full gap-3 text-[var(--pt-text-tertiary)]">
              <ShoppingCart size={36} strokeWidth={1.5} />
              <p className="text-sm">Cart is empty — scan a product to add</p>
            </div>
          )}
          {items.map((item) => <CartLine key={item.product_id} item={item} />)}
        </div>

        {/* Totals footer */}
        <div className="px-5 py-4 bg-[var(--pt-muted)] border-t border-[var(--pt-border)] shrink-0 space-y-2">
          <div className="flex justify-between text-sm text-[var(--pt-text-secondary)]">
            <span>Subtotal</span>
            <span className="tabular-nums">{formatKES(subtotal)}</span>
          </div>
          <div className="flex justify-between items-center text-sm text-[var(--pt-text-secondary)]">
            <span>
              Discount
              {maxAllowedDiscount !== null && (
                <span className="ml-1 text-[10px] text-[var(--pt-text-tertiary)]">
                  (max {formatKES(maxAllowedDiscount)})
                </span>
              )}
            </span>
            <div className="flex items-center gap-1">
              <span className="text-[var(--pt-text-secondary)]">KSh</span>
              <input
                type="number"
                min={0}
                value={discount || ""}
                onChange={(e) => setDiscount(Number(e.target.value) || 0)}
                placeholder="0"
                className={[
                  "w-24 h-7 px-2 text-right text-sm font-medium border rounded-md focus:outline-none focus:ring-1 tabular-nums",
                  discountExceedsLimit
                    ? "border-[var(--pt-red)] focus:ring-[var(--pt-red)] text-[var(--pt-red)]"
                    : "border-[var(--pt-border)] focus:ring-[var(--pt-green)]",
                ].join(" ")}
              />
            </div>
          </div>
          {discountExceedsLimit && (
            <div className="flex items-center gap-1.5 px-2.5 py-1.5 bg-red-50 dark:bg-red-500/15 border border-red-200 rounded-lg text-[11px] text-red-700 dark:text-red-300">
              <AlertTriangle size={12} className="shrink-0" />
              Discount exceeds product limit — manager approval required
            </div>
          )}
          <div className="flex justify-between items-baseline pt-3 border-t border-dashed border-[var(--pt-border-strong)]">
            <span className="text-sm font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">
              Total
            </span>
            <span className="text-3xl font-bold tabular-nums tracking-tight">{formatKES(total)}</span>
          </div>
        </div>
      </div>

      {onSend && (
        <div className={`px-4 sm:px-6 pt-4 ${showPay ? "" : "pb-[max(1rem,env(safe-area-inset-bottom))]"} shrink-0`}>
          <Button
            onClick={onSend}
            aria-keyshortcuts="F8"
            disabled={!hasItems || submitting}
            className="w-full h-14 gap-2 text-base font-bold bg-[var(--pt-green)] hover:bg-[var(--pt-green-600)] text-white"
          >
            <Send size={18} />
            SEND TO CASHIER <kbd className="hidden lg:inline ml-1 text-[10px] font-semibold opacity-70">F8</kbd>
          </Button>
        </div>
      )}

      {/* Payment buttons — only the ways to pay the owner accepts (Settings → Payments) */}
      {showPay && (
      <div
        id="pos-pay"
        className={`px-4 sm:px-6 py-4 pb-[max(1rem,env(safe-area-inset-bottom))] grid gap-2.5 shrink-0 ${PAY_GRID[payButtons.length] ?? "grid-cols-2"}`}
      >
        {payButtons.map((b) => (
          <Button
            key={b.method}
            variant={b.primary ? "default" : "outline"}
            onClick={() => onPay(b.method)}
            aria-keyshortcuts={b.key}
            disabled={!hasItems || submitting}
            className={`h-14 flex-col gap-1 text-sm font-bold ${b.primary ? "bg-[var(--pt-green)] hover:bg-[var(--pt-green-600)] text-white" : ""}`}
          >
            <b.icon size={18} aria-hidden />
            <span>
              {payButtons.length === 1 ? `${b.label} · ${formatKES(total)}` : b.label}
              <kbd className={`hidden lg:inline ml-1 text-[10px] font-semibold ${b.primary ? "opacity-70" : "opacity-60"}`}>{b.key}</kbd>
            </span>
          </Button>
        ))}
      </div>
      )}
    </div>
  )
}
