/**
 * Normalize a Kenyan phone number to canonical E.164 (`+2547XXXXXXXX`).
 *
 * Accepts the formats people actually type — with/without the country code,
 * a leading 0, spaces, dashes, or parentheses:
 *   "712345678", "712 345 678", "0712345678", "254712345678", "+254712345678"
 * all collapse to "+254712345678".
 *
 * Must be used on BOTH sides — when storing a phone and when looking one up
 * for PIN login — or the exact-match query silently fails. Shared between web
 * (server-side PIN verification) and mobile (offline PIN cache lookup) so the
 * two never drift and disagree on what a given phone number normalizes to.
 *
 * Anything it can't confidently interpret is returned cleaned (digits with a
 * leading "+") rather than mangled, so non-KE numbers still round-trip.
 */
export function normalizeKePhone(raw: string | null | undefined): string {
  let s = String(raw ?? "").replace(/[\s\-()]/g, "")
  if (!s) return ""
  if (s.startsWith("+")) s = s.slice(1)
  if (/^0\d{9}$/.test(s)) {
    // local format: 0712345678 -> 254712345678
    s = "254" + s.slice(1)
  } else if (/^[17]\d{8}$/.test(s)) {
    // bare national significant number: 712345678 / 1XXXXXXXX -> 254...
    s = "254" + s
  }
  return "+" + s
}

/**
 * A real Kenyan mobile number: after normalizing, `+254` then 7 or 1 then
 * eight digits (Safaricom, Airtel, Telkom: 07xx / 01xx). Used where a number
 * must be reachable, e.g. a credit customer (ADR-026). Wrong length, landlines
 * and foreign numbers fail.
 */
export function isValidKeMobile(raw: string | null | undefined): boolean {
  return /^\+254[17]\d{8}$/.test(normalizeKePhone(raw))
}

/** Why a number isn't a usable Kenyan mobile, or null when it is. */
export function keMobileError(raw: string | null | undefined): string | null {
  const s = String(raw ?? "").replace(/[\s\-()]/g, "")
  if (!s) return "Enter the customer's phone number"
  if (!/^\+?\d+$/.test(s)) return "Use digits only, e.g. 0712 345 678"
  if (isValidKeMobile(s)) return null
  const bare = s.replace(/^\+/, "")
  if (bare.startsWith("0") && bare.length !== 10) {
    return `A number starting with 0 has 10 digits; this has ${bare.length}`
  }
  const digits = normalizeKePhone(s).slice(1)
  if (digits.startsWith("254") && digits.length !== 12) {
    return `That number has ${digits.length - 3} digits after 254; a Kenyan mobile has 9 (e.g. 0712 345 678)`
  }
  return "Enter a Kenyan mobile number: 07… or 01… with 10 digits, or +254…"
}
