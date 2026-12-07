/**
 * A device receipt number already used by a different sale gets the first
 * free numeric suffix: D01-261207-0007 → D01-261207-0007-2, -3, … The paper
 * receipt's number still finds it in a search (it's a prefix).
 */
export function nextReceiptSuffix(receipt: string, taken: ReadonlySet<string>): string {
  for (let n = 2; ; n++) {
    const candidate = `${receipt}-${n}`
    if (!taken.has(candidate)) return candidate
  }
}
