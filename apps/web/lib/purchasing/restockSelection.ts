"use client"

import { useCallback, useSyncExternalStore } from "react"
import type { SuggestReason } from "./suggest"

// Which suggestions the Restock planner ticks when the list first appears.
// The owner picks once and it's remembered on this device:
//   all     out of stock + low + selling fast (the planner's full list)
//   urgent  only out of stock and low; selling-fast items listed, unticked
//   pick    nothing ticked; every suggestion listed to tick one by one
// Products added by hand with the search bar are always ticked.

export type StartWith = "all" | "urgent" | "pick"

export const START_OPTIONS: { key: StartWith; label: string; hint: string }[] = [
  { key: "all", label: "All suggestions", hint: "Out of stock, low and selling fast are ticked." },
  { key: "urgent", label: "Out of stock & low", hint: "Only what has run out or is below its reorder level is ticked." },
  { key: "pick", label: "I'll pick", hint: "Nothing is ticked. Search for drugs to add, or open the suggestions below." },
]

export function tickedByDefault(reason: SuggestReason | "manual", startWith: StartWith): boolean {
  if (reason === "manual") return true
  if (startWith === "pick") return false
  if (startWith === "urgent") return reason !== "demand"
  return true
}

const KEY = "pt.restock.startWith"
const listeners = new Set<() => void>()
// This visit's choice, for browsers that refuse storage (private mode).
let session: StartWith | null = null

function read(): StartWith {
  try {
    const v = localStorage.getItem(KEY)
    if (v === "all" || v === "urgent" || v === "pick") return v
  } catch { /* fall through */ }
  return session ?? "all"
}

/** The remembered "Start with" choice. Server render and first paint use "all". */
export function useStartWith(): [StartWith, (v: StartWith) => void] {
  const value = useSyncExternalStore(
    (cb) => { listeners.add(cb); return () => { listeners.delete(cb) } },
    read,
    () => "all" as const,
  )
  const set = useCallback((v: StartWith) => {
    session = v
    try { localStorage.setItem(KEY, v) } catch { /* private mode: `session` keeps it for this visit */ }
    listeners.forEach((l) => l())
  }, [])
  return [value, set]
}
