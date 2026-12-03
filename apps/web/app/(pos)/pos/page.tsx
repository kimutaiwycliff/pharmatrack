"use client"

import { useState, useCallback, useEffect, useMemo, useRef } from "react"
import { toast } from "sonner"
import { ShoppingCart, ChevronUp } from "lucide-react"
import { Sheet, SheetContent } from "@/components/ui/sheet"
import { CartPanel } from "@/components/pos/CartPanel"
import { ProductSearch } from "@/components/pos/ProductSearch"
import { CashModal } from "@/components/pos/CashModal"
import { MpesaModal } from "@/components/pos/MpesaModal"
import { SplitModal } from "@/components/pos/SplitModal"
import { CardModal } from "@/components/pos/CardModal"
import { CreditModal } from "@/components/pos/CreditModal"
import { usePaymentOptions } from "@/lib/payments/usePaymentOptions"
import { PAY_KEYS } from "@/lib/payments/methods"
import { ReceiptModal } from "@/components/pos/ReceiptModal"
import { FirstSaleCelebration, PosCoach } from "@/components/onboarding/PosCoach"
import { NewProductDialog } from "@/components/inventory/NewProductDialog"
import { useCartStore, cartTotal, formatKES } from "@/lib/store/cartStore"
import { useCan, useSessionStore } from "@/lib/store/sessionStore"
import { useUIStore } from "@/lib/store/uiStore"
import { useActiveShift } from "@/lib/hooks/useActiveShift"
import { useQueryClient } from "@tanstack/react-query"
import { useOnline } from "@/lib/offline/useOnline"
import { queueOfflineSale } from "@/lib/offline/db"
import { postJson } from "@/lib/api/fetcher"
import { isUuid } from "@/lib/utils"
import type { Sale, SaleItem } from "@pharmatrack/types"
import { useSuppliers } from "@/lib/hooks/useSuppliers"
import { useReceiptProfile } from "@/lib/printing/useReceiptProfile"
import type { PaymentInput } from "@pharmatrack/core/sync"
import { useTillActive, useTillStore, bumpTillData } from "@/lib/till/store"
import { AllowanceError, cartToLines, commitTillSale, TillLockedError, type CommitSaleInput } from "@/lib/till/commit-sale"
import { refreshTillState, requestTopUp, scheduleSoonSync } from "@/lib/till/engine"
import { NetworkError } from "@/lib/till/http"
import { receiptFromPayload } from "@/lib/till/receipt"
import { useStationRole, useStationStatus, type StationOrder } from "@/lib/cashier-station/client"
import { MyOrdersStrip } from "@/components/cashier-station/MyOrdersStrip"
import { OrderSlipModal } from "@/components/cashier-station/OrderSlipModal"

type PayModal = "cash" | "mpesa" | "card" | "split" | "credit" | null

interface SaleParams {
  paymentMethod: "cash" | "mpesa" | "card" | "split" | "credit"
  amountTendered: number | null
  changeGiven: number | null
  mpesaReference: string | null
  /** Card only: the terminal's approval code / last 4 (optional). */
  cardReference?: string | null
  cashAmount?: number
  mpesaAmount?: number
  customerPhone?: string | null
  /** Credit only (ADR-026): who owes it. */
  customerName?: string | null
  /** M-Pesa confirmed the STK payment (vs. a manual confirmation, which is unverified). */
  mpesaViaPrompt?: boolean
  /** That STK push — the sale API checks it's paid, unused and covers the amount. */
  mpesaCheckoutRequestId?: string
}

interface ReceiptData {
  sale: Sale
  items: SaleItem[]
  branchName: string
  branchAddress: string | null
  branchPhone?: string | null
  cashierName?: string | null
  orgName: string
  paperWidth?: "58mm" | "80mm"
}

export default function PosPage() {
  const [payModal, setPayModal] = useState<PayModal>(null)
  const [submitting, setSubmitting] = useState(false)
  const [receiptData, setReceiptData] = useState<ReceiptData | null>(null)
  const [notFoundBarcode, setNotFoundBarcode] = useState<string | null>(null)
  const [newProductOpen, setNewProductOpen] = useState(false)
  const [cartOpen, setCartOpen] = useState(false) // mobile cart sheet

  const qc = useQueryClient()
  const profile = useSessionStore((s) => s.profile)
  // Warm the receipt branding now so the receipt never waits on it.
  useReceiptProfile()
  const branches = useSessionStore((s) => s.branches)
  const activeBranchId = useUIStore((s) => s.activeBranchId)

  const online = useOnline()
  const tillActive = useTillActive()
  const tillDevice = useTillStore((s) => s.device)
  const tillBranchInfo = useTillStore((s) => s.branch)
  // Whether STK push is offered (plan includes it + tenant configured M-Pesa),
  // and which ways to pay the owner accepts (Settings → Payments).
  const { stkAvailable, methods: orgMethods } = usePaymentOptions()
  // Credit (ADR-026) shows only when the owner allows it and this person may sell on credit.
  const mayCredit = useCan("pos.credit")
  const methods = useMemo(() => ({ ...orgMethods, credit: orgMethods.credit && mayCredit }), [orgMethods, mayCredit])
  // A registered till keeps its shift on this computer (lib/till); only a plain browser uses the server shift.
  const { data: shift } = useActiveShift(tillActive ? null : (profile?.id ?? ""))
  // Sell from the branch the open shift belongs to — that's where the cash
  // drawer is. Before a shift loads, fall back to the selected branch, else the
  // first valid branch, so a sale never POSTs an empty branch_id.
  const activeBranch =
    (tillActive ? branches.find((b) => b.id === tillDevice?.branchId) : undefined) ??
    branches.find((b) => b.id === shift?.branch_id && isUuid(b.id)) ??
    branches.find((b) => b.id === activeBranchId && isUuid(b.id)) ??
    branches.find((b) => isUuid(b.id)) ??
    null
  const items = useCartStore((s) => s.items)
  const discount = useCartStore((s) => s.discount)
  const clearCart = useCartStore((s) => s.clearCart)
  const total = cartTotal(items, discount)

  // Cashier station (ADR-021): at an order desk the cart goes to the cashier.
  // Off for registered tills and for branches without the station.
  const { data: station } = useStationStatus(activeBranch?.id, !tillActive)
  const { role: stationRole } = useStationRole(activeBranch?.id, station)
  const deskMode = stationRole === "desk"
  // Paying here too is allowed only where the branch permits direct sales.
  const showPay = !deskMode || !!station?.direct_sale
  const [slip, setSlip] = useState<StationOrder | null>(null)

  // Suppliers for NewProductDialog (categories are fetched by CategoryPicker)
  const { data: supData } = useSuppliers({ enabled: !!activeBranch })

  const suppliers = supData ?? []

  // One sale at a time. `submitting` is state, so two Enters in the same tick
  // both see it false — this ref is what actually stops a double sale (or two
  // queued offline copies of one).
  const saleInFlight = useRef(false)
  async function submitSale(params: SaleParams) {
    if (saleInFlight.current) return
    saleInFlight.current = true
    try {
      await recordSale(params)
    } finally {
      saleInFlight.current = false
    }
  }

  async function recordSale(params: SaleParams) {
    if (!profile) return
    if (tillActive) {
      await submitTillSale(params)
      return
    }
    if (!activeBranch || !isUuid(activeBranch.id)) {
      toast.error("No valid branch selected — pick a branch from the selector and try again.")
      return
    }
    if (items.length === 0) {
      toast.error("Cart is empty.")
      return
    }
    const badItem = items.find((i) => !isUuid(i.product_id))
    if (badItem) {
      toast.error(`"${badItem.product_name}" is missing a valid product id — remove and re-add it.`)
      return
    }

    async function queueThisSaleOffline(reason: "offline" | "network-failure") {
      await queueOfflineSale({
        saleId: crypto.randomUUID(),
        branchId: activeBranch!.id,
        cashierId: profile!.id,
        shiftId: shift?.id ?? null,
        items,
        discount,
        paymentMethod: params.paymentMethod,
        amountTendered: params.amountTendered,
        mpesaReference: params.mpesaReference,
        cardReference: params.cardReference ?? null,
        cashAmount: params.cashAmount ?? null,
        mpesaAmount: params.mpesaAmount ?? null,
        customerPhone: params.customerPhone ?? null,
        customerName: params.customerName ?? null,
        createdAt: new Date().toISOString(),
        synced: 0,
      })
      toast.success(
        reason === "offline"
          ? "Saved offline — it will sync when you reconnect. Give the customer a manual receipt."
          : "Connection dropped mid-sale — saved offline, it will sync when you reconnect. Give the customer a manual receipt.",
      )
      clearCart()
      setPayModal(null)
    }

    // Offline: cash + manual M-Pesa + split all queue locally (non-prompting —
    // the customer confirms the M-Pesa payment on their own phone). STK push is
    // the only thing that needs connectivity, so the modals fall back to manual
    // confirm while offline. The M-Pesa code is optional either way.
    if (!online) {
      await queueThisSaleOffline("offline")
      return
    }

    setSubmitting(true)
    try {
      const json = await postJson<{ sale?: Sale; items?: SaleItem[]; paperWidth?: "58mm" | "80mm" }>("/api/sales", {
        branch_id: activeBranch.id,
        shift_id: shift?.id ?? null,
        items,
        discount_amount: discount,
        payment_method: params.paymentMethod,
        amount_tendered: params.amountTendered,
        change_given: params.changeGiven,
        mpesa_reference: params.mpesaReference,
        card_reference: params.cardReference ?? null,
        cash_amount: params.cashAmount ?? null,
        mpesa_amount: params.mpesaAmount ?? null,
        mpesa_checkout_request_id: params.mpesaCheckoutRequestId ?? null,
        customer_name: params.customerName ?? null,
        customer_phone: params.customerPhone ?? null,
      })
      if (!json.sale) throw new Error("Sale failed")

      setReceiptData({
        sale: json.sale,
        items: json.items ?? [],
        branchName: activeBranch.name,
        branchAddress: activeBranch.address ?? null,
        branchPhone: activeBranch.phone ?? null,
        cashierName: profile?.full_name ?? null,
        orgName: json.sale.org_name ?? "PharmaTrack",
        paperWidth: json.paperWidth ?? "80mm",
      })
      setPayModal(null)
      // Stock changed on the server — refetch the POS product list (and re-warm
      // the offline cache) so on-hand reflects the sale without a manual refresh.
      qc.invalidateQueries({ queryKey: ["productSearch"] })
      qc.invalidateQueries({ queryKey: ["branchCatalogPrefetch"] })
      qc.invalidateQueries({ queryKey: ["topProducts"] })
    } catch (err) {
      // fetch() itself only ever rejects with a TypeError for a genuine network
      // failure (DNS, dropped connection, etc.) — an HTTP error status resolves
      // normally and is surfaced by postJson() as a plain Error instead. So a
      // TypeError here means the request never reached the server at all, even
      // though navigator.onLine said we were connected — don't lose the sale.
      if (err instanceof TypeError) {
        await queueThisSaleOffline("network-failure")
      } else {
        toast.error(err instanceof Error ? err.message : "Sale failed")
      }
    } finally {
      setSubmitting(false)
    }
  }

  // Registered till: every sale (online or not) is recorded on this computer
  // first and uploads a few seconds later — same rules as the Android app.
  async function submitTillSale(params: {
    paymentMethod: "cash" | "mpesa" | "card" | "split" | "credit"
    amountTendered: number | null
    mpesaReference: string | null
    cardReference?: string | null
    cashAmount?: number
    mpesaAmount?: number
    customerPhone?: string | null
    customerName?: string | null
    mpesaViaPrompt?: boolean
  }) {
    const till = useTillStore.getState()
    if (!till.staff || !till.shift) {
      toast.error("Start a shift before selling.")
      return
    }
    if (items.length === 0) {
      toast.error("Cart is empty.")
      return
    }
    const cents = (kes: number | null | undefined) => Math.round((kes ?? 0) * 100)
    const verified = !!params.mpesaViaPrompt
    const payment: PaymentInput =
      params.paymentMethod === "cash"
        ? { method: "cash", tenderedCents: cents(params.amountTendered) }
        : params.paymentMethod === "mpesa"
          ? { method: "mpesa", reference: params.mpesaReference, verified }
          : params.paymentMethod === "card"
            ? { method: "card", reference: params.cardReference ?? null }
            : params.paymentMethod === "credit"
              ? { method: "credit", customerName: params.customerName ?? "", customerPhone: params.customerPhone ?? "" }
              : { method: "split", cashCents: cents(params.cashAmount), mpesaCents: cents(params.mpesaAmount), reference: params.mpesaReference, verified }
    const input: CommitSaleInput = {
      cashierId: till.staff.id, shiftClientId: till.shift.client_id, lines: cartToLines(items), payment,
      discountCents: cents(discount), customerPhone: params.customerPhone ?? null,
    }

    setSubmitting(true)
    try {
      let result: Awaited<ReturnType<typeof commitTillSale>> | null = null
      // Online, a line beyond the stock this computer knows of checks the
      // server's live figure (ADR-023: one pool for all tills) and tries
      // again — once per product.
      for (let attempt = 0; attempt <= input.lines.length; attempt++) {
        try {
          result = await commitTillSale(input)
          break
        } catch (err) {
          if (!(err instanceof AllowanceError)) throw err
          const short = err.wanted - err.available
          let granted = 0
          if (navigator.onLine) {
            try {
              granted = await requestTopUp(err.productId, short)
            } catch (e) {
              if (!(e instanceof NetworkError)) throw e
            }
          }
          if (granted < short) {
            const have = err.available + granted
            toast.error(
              navigator.onLine
                ? (have > 0
                  ? `Only ${have} ${err.productName} in stock for this branch. Reduce the quantity.`
                  : `${err.productName} is out of stock for this branch. Remove it from the cart.`)
                : (have > 0
                  ? `Only ${have} ${err.productName} in stock as of the last sync. Reduce the quantity, or connect to check again.`
                  : `No ${err.productName} in stock as of the last sync. Remove it from the cart, or connect to check again.`),
              { duration: 8000 },
            )
            return
          }
        }
      }
      if (!result) throw new Error("Sale was not recorded")

      const b = activeBranch
      setReceiptData({
        ...receiptFromPayload(result.payload, {
          branchId: tillDevice?.branchId ?? b?.id ?? "",
          branchName: tillBranchInfo?.name ?? b?.name ?? "Branch",
          branchAddress: tillBranchInfo?.address ?? b?.address ?? null,
          branchPhone: tillBranchInfo?.phone ?? b?.phone ?? null,
          orgName: tillDevice?.organizationName ?? "PharmaTrack",
          cashierName: till.staff.name,
        }),
      })
      setPayModal(null)
      bumpTillData()
      void refreshTillState() // header: "N waiting to upload"
      scheduleSoonSync()
      if (!navigator.onLine) {
        toast.success(`Saved on this computer · ${result.receiptNumber}. It uploads when the internet is back.`, { id: "till-saved-offline" })
      }
    } catch (err) {
      toast.error(err instanceof TillLockedError || err instanceof Error ? err.message : "The sale wasn't recorded. Try again.")
    } finally {
      setSubmitting(false)
    }
  }

  async function sendToCashier() {
    if (saleInFlight.current || !activeBranch) return
    if (items.length === 0) { toast.error("Cart is empty."); return }
    if (!online) { toast.error("No connection — the cashier can't see new orders. Try again when you're back online."); return }
    const badItem = items.find((i) => !isUuid(i.product_id))
    if (badItem) { toast.error(`"${badItem.product_name}" is missing a valid product id — remove and re-add it.`); return }
    saleInFlight.current = true
    setSubmitting(true)
    try {
      const out = await postJson<{ order: StationOrder }>("/api/orders", {
        branch_id: activeBranch.id, items, discount_amount: discount,
        customer_name: null, customer_phone: null, client_reference: crypto.randomUUID(),
      })
      setCartOpen(false)
      clearCart()
      setSlip(out.order)
      qc.invalidateQueries({ queryKey: ["myOrders", activeBranch.id] })
      qc.invalidateQueries({ queryKey: ["productSearch"] })
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "The order wasn't sent")
    } finally {
      saleInFlight.current = false
      setSubmitting(false)
    }
  }

  // The F8 handler below reads this, so it always sends the current cart.
  const sendToCashierRef = useRef(sendToCashier)
  useEffect(() => { sendToCashierRef.current = sendToCashier })

  const handleNewSale = useCallback(() => {
    clearCart()
    setReceiptData(null)
    // Ready for the next customer: scanner/keyboard go straight to search.
    window.setTimeout(() => document.getElementById("pos-search")?.focus(), 50)
  }, [clearCart])

  // Keyboard-first selling (desktop tills): F2 search · F8 cash · F9 M-Pesa ·
  // F4 split. Keys that browsers keep (F5 reload, F6 address bar, F7 caret
  // browsing…) are left alone. Ignored while a payment, receipt or new-product
  // dialog is open.
  useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (e.altKey || e.ctrlKey || e.metaKey) return
      if (payModal || receiptData || newProductOpen || slip) return
      if (deskMode && e.key === "F8") {
        e.preventDefault()
        if (!submitting) void sendToCashierRef.current()
        return
      }
      const keyed = (Object.keys(PAY_KEYS) as (keyof typeof PAY_KEYS)[]).find((m) => PAY_KEYS[m] === e.key)
      // A switched-off method's key does nothing (its button isn't there either).
      const pay = showPay && keyed && methods[keyed] ? keyed : null
      if (e.key === "F2") {
        e.preventDefault()
        const el = document.getElementById("pos-search") as HTMLInputElement | null
        el?.focus()
        el?.select()
        return
      }
      if (!pay) return
      e.preventDefault()
      if (items.length === 0) {
        toast.info("Add something to the cart first.", { id: "pos-empty-cart" })
        return
      }
      if (submitting) return
      setCartOpen(false)
      setPayModal(pay)
    }
    window.addEventListener("keydown", onKey)
    return () => window.removeEventListener("keydown", onKey)
  }, [payModal, receiptData, newProductOpen, items.length, submitting, slip, deskMode, showPay, methods])

  const handleBarcodeNotFound = useCallback((barcode: string) => {
    setNotFoundBarcode(barcode)
    setNewProductOpen(true)
  }, [])

  if (!activeBranch || !profile) {
    return (
      <div className="flex h-full items-center justify-center text-[var(--pt-text-secondary)] text-sm">
        Loading…
      </div>
    )
  }

  // On mobile the cart pay buttons live in a sheet; close it before opening a
  // payment modal so overlays don't stack.
  const handlePay = (method: PayModal) => {
    setCartOpen(false)
    setPayModal(method)
  }
  const itemCount = items.reduce((n, i) => n + i.quantity, 0)

  return (
    <div className="flex flex-col md:flex-row h-full overflow-hidden bg-[var(--pt-bg)]">
      {/* Cart — desktop only (left). On mobile it's a bottom sheet. */}
      <div className="hidden md:order-1 md:flex md:w-[55%] h-full flex-col min-h-0 md:border-r border-[var(--pt-border)]">
        <CartPanel
          cashierName={profile.full_name}
          onPay={handlePay}
          methods={methods}
          submitting={submitting}
          onSend={deskMode ? () => void sendToCashier() : undefined}
          showPay={showPay}
        />
      </div>

      {/* Product search — fills the screen on mobile, right pane on desktop */}
      <div className="order-1 md:order-2 flex-1 w-full min-h-0 flex flex-col overflow-hidden">
        {deskMode && <MyOrdersStrip branchId={activeBranch.id} online={online} />}
        <ProductSearch
          branchId={activeBranch.id}
          onBarcodeNotFound={handleBarcodeNotFound}
          // Off while paying or on the receipt: a stray scan would type into the
          // tendered-amount box and its Enter would confirm the sale.
          scannerEnabled={!newProductOpen && !payModal && !receiptData && !slip}
        />
      </div>

      {/* Mobile cart summary bar — tap to open the cart */}
      <button
        onClick={() => setCartOpen(true)}
        className="md:hidden order-2 shrink-0 flex items-center justify-between gap-3 px-4 py-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] border-t border-[var(--pt-border)] bg-[var(--pt-surface)] active:bg-[var(--pt-muted)] transition-colors"
      >
        <span className="flex items-center gap-2.5">
          <span className="relative">
            <ShoppingCart size={20} className="text-[var(--pt-text-secondary)]" />
            {itemCount > 0 && (
              <span className="absolute -top-1.5 -right-1.5 min-w-4 h-4 px-1 rounded-full bg-[var(--pt-green)] text-white text-[10px] font-bold flex items-center justify-center tabular-nums">
                {itemCount}
              </span>
            )}
          </span>
          <span className="text-sm font-semibold">
            {itemCount === 0 ? "Cart empty" : `${itemCount} item${itemCount > 1 ? "s" : ""}`}
          </span>
        </span>
        <span className="flex items-center gap-2">
          <span className="text-base font-bold tabular-nums">{formatKES(total)}</span>
          <ChevronUp size={16} className="text-[var(--pt-text-tertiary)]" />
        </span>
      </button>

      {/* Mobile cart sheet */}
      <Sheet open={cartOpen} onOpenChange={setCartOpen}>
        <SheetContent
          side="bottom"
          showCloseButton={false}
          className="md:hidden h-[88vh] p-0 flex flex-col gap-0 rounded-t-2xl"
        >
          <CartPanel
            cashierName={profile.full_name}
            onPay={handlePay}
            methods={methods}
            submitting={submitting}
            onClose={() => setCartOpen(false)}
            onSend={deskMode ? () => void sendToCashier() : undefined}
            showPay={showPay}
          />
        </SheetContent>
      </Sheet>

      {/* Payment modals */}
      {/* Remounted on each open so every sale starts fresh: this sale's total,
          no phone number or "request sent" left over from the last customer. */}
      <CashModal
        key={payModal === "cash" ? "cash-open" : "cash-closed"}
        open={payModal === "cash"}
        total={total}
        submitting={submitting}
        onClose={() => setPayModal(null)}
        onConfirm={(tendered, change) =>
          submitSale({
            paymentMethod: "cash",
            amountTendered: tendered,
            changeGiven: change,
            mpesaReference: null,
          })
        }
      />
      <MpesaModal
        key={payModal === "mpesa" ? "mpesa-open" : "mpesa-closed"}
        open={payModal === "mpesa"}
        total={total}
        submitting={submitting}
        online={online}
        stkAvailable={stkAvailable}
        onClose={() => setPayModal(null)}
        onConfirm={(ref, how) =>
          submitSale({
            paymentMethod: "mpesa",
            amountTendered: total,
            changeGiven: 0,
            mpesaReference: ref,
            mpesaViaPrompt: how.viaPrompt,
            mpesaCheckoutRequestId: how.checkoutRequestId,
          })
        }
      />
      <CardModal
        key={payModal === "card" ? "card-open" : "card-closed"}
        open={payModal === "card"}
        total={total}
        submitting={submitting}
        onClose={() => setPayModal(null)}
        onConfirm={(code) =>
          submitSale({
            paymentMethod: "card",
            amountTendered: total,
            changeGiven: 0,
            mpesaReference: null,
            cardReference: code,
          })
        }
      />
      <SplitModal
        key={payModal === "split" ? "split-open" : "split-closed"}
        open={payModal === "split"}
        total={total}
        submitting={submitting}
        online={online}
        stkAvailable={stkAvailable}
        onClose={() => setPayModal(null)}
        onConfirm={(cashAmt, mpesaAmt, ref, how) =>
          submitSale({
            paymentMethod: "split",
            amountTendered: cashAmt,
            changeGiven: 0,
            mpesaReference: ref,
            cashAmount: cashAmt,
            mpesaAmount: mpesaAmt,
            mpesaViaPrompt: how.viaPrompt,
            mpesaCheckoutRequestId: how.checkoutRequestId,
          })
        }
      />
      {methods.credit && (
        <CreditModal
          key={payModal === "credit" ? "credit-open" : "credit-closed"}
          open={payModal === "credit"}
          total={total}
          submitting={submitting}
          online={online}
          onClose={() => setPayModal(null)}
          onConfirm={(name, phone) =>
            submitSale({
              paymentMethod: "credit",
              amountTendered: 0,
              changeGiven: 0,
              mpesaReference: null,
              customerName: name,
              customerPhone: phone,
            })
          }
        />
      )}

      {/* First sale coaching + celebration (ADR-019) */}
      <PosCoach cartCount={items.length} paused={payModal !== null || receiptData !== null || newProductOpen} />
      <FirstSaleCelebration receiptOpen={receiptData !== null} />

      {/* Order desk: the number the customer takes to the cashier (ADR-021) */}
      <OrderSlipModal
        order={slip}
        branchName={activeBranch.name}
        onClose={() => {
          setSlip(null)
          window.setTimeout(() => document.getElementById("pos-search")?.focus(), 50)
        }}
      />

      {/* Receipt */}
      <ReceiptModal
        open={receiptData !== null}
        data={receiptData}
        onNewSale={handleNewSale}
        autoPrint
      />

      {/* New product registration (triggered when barcode not found) */}
      <NewProductDialog
        open={newProductOpen}
        onOpenChange={setNewProductOpen}
        prefill={notFoundBarcode ? { gtin: notFoundBarcode } : undefined}
        branchId={activeBranch.id}
        suppliers={suppliers}
        onCreated={() => {
          setNewProductOpen(false)
          setNotFoundBarcode(null)
        }}
      />
    </div>
  )
}
