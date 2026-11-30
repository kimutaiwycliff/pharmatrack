"use client"

import { useQuery } from "@tanstack/react-query"
import { DEFAULT_PAYMENT_METHODS, paymentMethodsFrom, type PaymentMethodSettings } from "@pharmatrack/core"

// What the till offers: the owner's accepted ways to pay (Settings → Payments)
// and whether M-Pesa can prompt the customer's phone (STK). The last answer is
// kept on this browser so a till that goes offline still shows the right
// buttons; before the first answer it falls back to the defaults (= the
// buttons every till had before this setting existed).

const STORE_KEY = "pt.paymentMethods"

function remembered(): PaymentMethodSettings {
  try {
    const raw = localStorage.getItem(STORE_KEY)
    return raw ? paymentMethodsFrom({ payment_methods: JSON.parse(raw) }) : { ...DEFAULT_PAYMENT_METHODS }
  } catch {
    return { ...DEFAULT_PAYMENT_METHODS }
  }
}

function remember(m: PaymentMethodSettings) {
  try { localStorage.setItem(STORE_KEY, JSON.stringify(m)) } catch { /* private mode etc. */ }
}

interface Availability { available: boolean; methods: PaymentMethodSettings }

export function usePaymentOptions(): { stkAvailable: boolean; methods: PaymentMethodSettings } {
  const { data } = useQuery<Availability>({
    // Shared by the till and the cashier station; Settings → Payments invalidates it.
    queryKey: ["mpesaAvailable"],
    queryFn: async () => {
      const r = await fetch("/api/mpesa/available")
      if (!r.ok) return { available: false, methods: remembered() }
      const j = (await r.json()) as { available?: boolean; methods?: unknown }
      const methods = paymentMethodsFrom({ payment_methods: j.methods })
      remember(methods)
      return { available: !!j.available, methods }
    },
    staleTime: 5 * 60_000,
    retry: false,
  })
  return { stkAvailable: data?.available ?? false, methods: data?.methods ?? remembered() }
}
