// How payment methods look everywhere money is reported (reports, dashboard,
// shifts). One place so Cash/M-Pesa/Card keep the same name and colour in a
// KPI, a chart bar and a table badge. Client-safe.

export type ChannelKey = "cash" | "mpesa" | "card" | "credit" | "unallocated"

export const CHANNEL_META: Record<ChannelKey, { label: string; color: string }> = {
  cash: { label: "Cash", color: "#3b82f6" },
  mpesa: { label: "M-Pesa", color: "#16a34a" },
  card: { label: "Card", color: "#8b5cf6" },
  credit: { label: "On credit", color: "#f59e0b" },
  unallocated: { label: "Not recorded", color: "#94a3b8" },
}

const METHOD_LABEL: Record<string, string> = { cash: "Cash", mpesa: "M-Pesa", card: "Card", split: "Split", credit: "Credit" }

/** A sale's payment method as people say it ("M-Pesa", not "MPESA"). */
export const methodLabel = (method: string): string => METHOD_LABEL[method] ?? method

/** Table badge classes per sale payment method (light + dark). */
export function methodBadgeClass(method: string): string {
  switch (method) {
    case "cash": return "bg-blue-50 text-blue-700 dark:bg-blue-500/15 dark:text-blue-300"
    case "mpesa": return "bg-green-50 text-green-700 dark:bg-green-500/15 dark:text-green-300"
    case "card": return "bg-violet-50 text-violet-700 dark:bg-violet-500/15 dark:text-violet-300"
    case "split": return "bg-amber-50 text-amber-700 dark:bg-amber-500/15 dark:text-amber-300"
    case "credit": return "bg-orange-50 text-orange-700 dark:bg-orange-500/15 dark:text-orange-300"
    default: return "bg-[var(--pt-muted-strong)] text-[var(--pt-text-secondary)]"
  }
}

/** Till keyboard shortcuts per payment method. F8/F9/F4 predate card; F10
 *  (not F5–F7, which browsers keep for reload/address bar/caret browsing);
 *  F11 for credit (ADR-026; the till page stops the browser's full screen). */
export const PAY_KEYS = { cash: "F8", mpesa: "F9", card: "F10", split: "F4", credit: "F11" } as const
