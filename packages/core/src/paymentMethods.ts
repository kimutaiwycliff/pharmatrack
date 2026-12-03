// ─────────────────────────────────────────────────────────────────────────────
// Accepted payment methods — which ways a pharmacy takes money at the till.
// Pure rules shared by the web server, the web UI and the Android app.
//
// Stored at org_settings.settings.payment_methods. A pharmacy that never set
// it gets exactly what every till offered before: cash, M-Pesa and split on,
// card off.
//
// This only decides what the till OFFERS. The server still records any valid
// sale — one queued offline before a method was switched off, or from an older
// app, must never be lost.
// ─────────────────────────────────────────────────────────────────────────────

export interface PaymentMethodSettings {
  cash: boolean
  mpesa: boolean
  card: boolean
  /** Part cash, part M-Pesa — needs both on. */
  split: boolean
  /** Sell now, customer pays later (ADR-026). Off unless the owner turns it on;
   *  never counts as "a way to take money". */
  credit: boolean
}

export type AcceptedMethod = keyof PaymentMethodSettings

export const DEFAULT_PAYMENT_METHODS: PaymentMethodSettings = { cash: true, mpesa: true, card: false, split: true, credit: false }

/** Make a settings object valid: split only with cash + M-Pesa; never zero
 *  methods (falls back to cash, so a till can always take money). */
export function normalizePaymentMethods(m: PaymentMethodSettings): PaymentMethodSettings {
  const out = { ...m, split: m.split && m.cash && m.mpesa }
  if (!out.cash && !out.mpesa && !out.card) out.cash = true
  return out
}

/** Read from org_settings.settings (any shape, never throws). */
export function paymentMethodsFrom(settings: unknown): PaymentMethodSettings {
  const raw = settings && typeof settings === "object" ? (settings as Record<string, unknown>).payment_methods : null
  if (!raw || typeof raw !== "object") return { ...DEFAULT_PAYMENT_METHODS }
  const r = raw as Record<string, unknown>
  const pick = (k: AcceptedMethod) => (typeof r[k] === "boolean" ? (r[k] as boolean) : DEFAULT_PAYMENT_METHODS[k])
  return normalizePaymentMethods({ cash: pick("cash"), mpesa: pick("mpesa"), card: pick("card"), split: pick("split"), credit: pick("credit") })
}

/** Why a requested change can't be saved, or null when it's fine. */
export function paymentMethodsError(m: PaymentMethodSettings): string | null {
  if (!m.cash && !m.mpesa && !m.card) return "Keep at least one way to pay switched on."
  if (m.split && !(m.cash && m.mpesa)) return "Split needs both Cash and M-Pesa switched on."
  return null
}
