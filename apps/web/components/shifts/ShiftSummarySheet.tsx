"use client"

import { Sheet, SheetContent } from "@/components/ui/sheet"
import { useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { Clock, X, TrendingUp, Banknote, Smartphone, CreditCard, NotebookPen, AlertTriangle, Power, Loader2 } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { useSessionStore, useCan } from "@/lib/store/sessionStore"
import { formatKES } from "@/lib/store/cartStore"
import { varianceSeverity } from "@/lib/shifts/variance"

interface ShiftRow {
  id: string
  staff_id: string
  clocked_in_at: string
  clocked_out_at: string | null
  opening_float: number
  closing_cash: number | null
  notes: string | null
  sale_count: number
  total_sales: number
  cash_sales: number
  mpesa_sales: number
  /** Absent from servers older than the payment-channel fix. */
  card_sales?: number
  /** Sold on credit (ADR-026): no money taken at the till. */
  credit_sales?: number
  /** Cash debt repayments taken this shift; in the drawer at close. */
  cash_repayments?: number
  variance: number | null
  profiles: { full_name: string; role: string }
}

/** Float + cash sales + cash debt repayments: what the drawer should hold. */
const expectedCash = (s: ShiftRow) => s.opening_float + s.cash_sales + (s.cash_repayments ?? 0)

interface Props {
  shiftId: string | null
  onClose: () => void
}

function StatCard({ icon: Icon, label, value, color }: {
  icon: React.ElementType
  label: string
  value: string
  color?: string
}) {
  return (
    <div className="bg-[var(--pt-muted)] rounded-xl px-4 py-3">
      <div className="flex items-center gap-2 mb-1">
        <Icon size={13} className={color ?? "text-[var(--pt-text-secondary)]"} />
        <p className="text-[11px] font-semibold text-[var(--pt-text-secondary)] uppercase tracking-wide">{label}</p>
      </div>
      <p className="text-base font-bold tabular-nums">{value}</p>
    </div>
  )
}

function fmt(dateStr: string) {
  return new Date(dateStr).toLocaleString("en-KE", {
    day: "numeric", month: "short", year: "numeric",
    hour: "2-digit", minute: "2-digit",
    timeZone: "Africa/Nairobi",
  })
}

function duration(from: string, to: string | null) {
  const ms = (to ? new Date(to).getTime() : Date.now()) - new Date(from).getTime()
  const h = Math.floor(ms / 3_600_000)
  const m = Math.floor((ms % 3_600_000) / 60_000)
  return `${h}h ${m}m${to ? "" : " (ongoing)"}`
}

function useShiftDetail(id: string | null) {
  return useQuery<{ shift: ShiftRow }>({
    queryKey: ["shift-detail", id],
    queryFn: async () => {
      const res = await fetch(`/api/shifts/${id}`)
      if (!res.ok) throw new Error("Failed to load shift")
      return res.json() as Promise<{ shift: ShiftRow }>
    },
    enabled: !!id,
    staleTime: 30_000,
  })
}

/** End a shift that is still open — someone else's (needs shifts.close_others)
 *  or your own. Cash count is optional for someone else's shift: the person who
 *  knows the drawer may not be there, and a guessed count would fabricate a
 *  variance. A reason is required so the history explains itself. */
function CloseOpenShift({ shift, isOwn }: { shift: ShiftRow; isOwn: boolean }) {
  const queryClient = useQueryClient()
  const [open, setOpen] = useState(false)
  const [cash, setCash] = useState("")
  const [reason, setReason] = useState("")
  const [saving, setSaving] = useState(false)
  const closingCash = cash.trim() === "" ? undefined : Number(cash)
  const cashValid = closingCash === undefined ? !isOwn : !isNaN(closingCash) && closingCash >= 0
  const reasonValid = isOwn || reason.trim().length >= 3

  async function submit() {
    setSaving(true)
    try {
      const res = await fetch("/api/shifts", {
        method: "PATCH",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ shift_id: shift.id, closing_cash: closingCash, notes: reason.trim() || undefined }),
      })
      const json = (await res.json()) as { error?: string }
      if (!res.ok) throw new Error(json.error ?? "Failed to close shift")
      toast.success(isOwn ? "Shift closed" : `${shift.profiles.full_name}'s shift closed`)
      setOpen(false)
      void queryClient.invalidateQueries({ queryKey: ["shifts"] })
      void queryClient.invalidateQueries({ queryKey: ["shift-detail", shift.id] })
      void queryClient.invalidateQueries({ queryKey: ["activeShift"] })
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "Failed to close shift")
    } finally {
      setSaving(false)
    }
  }

  if (!open) {
    return (
      <Button variant="outline" className="w-full gap-2 text-[var(--pt-red)] border-red-200 dark:border-red-500/30" onClick={() => setOpen(true)}>
        <Power size={15} /> {isOwn ? "End this shift" : "Force-close this shift"}
      </Button>
    )
  }
  return (
    <div className="rounded-xl border border-[var(--pt-border)] p-4 space-y-3">
      <p className="text-sm font-semibold">{isOwn ? "End your shift" : `Close ${shift.profiles.full_name}'s shift`}</p>
      <div>
        <label className="block text-xs font-semibold text-[var(--pt-text-secondary)] mb-1.5 uppercase tracking-wide">
          Closing cash (KES){isOwn ? "" : " — optional"}
        </label>
        <Input type="number" min="0" step="50" value={cash} onChange={(e) => setCash(e.target.value)} placeholder={isOwn ? "0.00" : "Leave blank if the drawer wasn't counted"} className="h-10" />
        {closingCash !== undefined && cashValid && (
          <p className="text-xs text-[var(--pt-text-secondary)] mt-1">
            Expected {formatKES(expectedCash(shift))} · variance {formatKES(closingCash - expectedCash(shift))}
          </p>
        )}
      </div>
      <div>
        <label className="block text-xs font-semibold text-[var(--pt-text-secondary)] mb-1.5 uppercase tracking-wide">
          {isOwn ? "Notes (optional)" : "Reason"}
        </label>
        <Input value={reason} onChange={(e) => setReason(e.target.value)} placeholder={isOwn ? "Any handover notes…" : "e.g. Forgot to clock out"} className="h-10" />
      </div>
      <div className="flex gap-2">
        <Button variant="outline" className="flex-1" onClick={() => setOpen(false)} disabled={saving}>Cancel</Button>
        <Button className="flex-1 bg-[var(--pt-red)] hover:bg-red-700 text-white border-0" onClick={submit} disabled={saving || !cashValid || !reasonValid}>
          {saving ? <Loader2 size={15} className="animate-spin" /> : "Close shift"}
        </Button>
      </div>
    </div>
  )
}

export function ShiftSummarySheet({ shiftId, onClose }: Props) {
  const me = useSessionStore((s) => s.profile?.id)
  const canCloseOthers = useCan("shifts.close_others")
  const { data, isLoading } = useShiftDetail(shiftId)
  const shift = data?.shift

  return (
    <Sheet open={!!shiftId} onOpenChange={(v) => !v && onClose()}>
      <SheetContent
        side="right"
        showCloseButton={false}
        className="w-full sm:max-w-[480px] p-0 flex flex-col gap-0"
      >
        {/* Header */}
        <div className="flex items-center justify-between px-6 py-5 border-b border-[var(--pt-border)] shrink-0">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-lg bg-[var(--pt-muted-strong)] flex items-center justify-center text-[var(--pt-text-secondary)]">
              <Clock size={17} />
            </div>
            <div>
              <h2 className="text-base font-bold">Shift Report</h2>
              {shift && (
                <p className="text-xs text-[var(--pt-text-secondary)]">
                  {shift.profiles.full_name} · {shift.profiles.role}
                </p>
              )}
            </div>
          </div>
          <button
            onClick={onClose}
            className="w-8 h-8 rounded-lg flex items-center justify-center hover:bg-[var(--pt-muted-strong)] text-[var(--pt-text-secondary)]"
          >
            <X size={16} />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-6 space-y-5">
          {isLoading && (
            <div className="space-y-3">
              {Array.from({ length: 4 }).map((_, i) => (
                <div key={i} className="h-16 bg-[var(--pt-muted-strong)] rounded-xl animate-pulse" />
              ))}
            </div>
          )}

          {shift && (
            <>
              {/* Timing */}
              <div className="space-y-2">
                <p className="text-[11px] font-bold text-[var(--pt-text-secondary)] uppercase tracking-wide">Timing</p>
                <div className="bg-[var(--pt-muted)] rounded-xl px-4 py-3 space-y-2">
                  <div className="flex justify-between text-sm">
                    <span className="text-[var(--pt-text-secondary)]">Opened</span>
                    <span className="font-semibold">{fmt(shift.clocked_in_at)}</span>
                  </div>
                  <div className="flex justify-between text-sm">
                    <span className="text-[var(--pt-text-secondary)]">Closed</span>
                    <span className="font-semibold">
                      {shift.clocked_out_at ? fmt(shift.clocked_out_at) : <span className="text-[var(--pt-green)]">Active</span>}
                    </span>
                  </div>
                  <div className="flex justify-between text-sm">
                    <span className="text-[var(--pt-text-secondary)]">Duration</span>
                    <span className="font-semibold">{duration(shift.clocked_in_at, shift.clocked_out_at)}</span>
                  </div>
                </div>
              </div>

              {/* Sales */}
              <div className="space-y-2">
                <p className="text-[11px] font-bold text-[var(--pt-text-secondary)] uppercase tracking-wide">Sales</p>
                <div className="grid grid-cols-2 gap-2">
                  <StatCard icon={TrendingUp} label="Total Sales" value={formatKES(shift.total_sales)} />
                  <StatCard icon={TrendingUp} label="Transactions" value={String(shift.sale_count)} />
                  <StatCard icon={Banknote} label="Cash Sales" value={formatKES(shift.cash_sales)} />
                  <StatCard icon={Smartphone} label="M-Pesa Sales" value={formatKES(shift.mpesa_sales)} />
                  {(shift.card_sales ?? 0) > 0 && (
                    <StatCard icon={CreditCard} label="Card Sales" value={formatKES(shift.card_sales ?? 0)} />
                  )}
                  {(shift.credit_sales ?? 0) > 0 && (
                    <StatCard icon={NotebookPen} label="On credit" value={formatKES(shift.credit_sales ?? 0)} />
                  )}
                </div>
              </div>

              {/* Float & Variance */}
              <div className="space-y-2">
                <p className="text-[11px] font-bold text-[var(--pt-text-secondary)] uppercase tracking-wide">Cash Reconciliation</p>
                <div className="bg-[var(--pt-muted)] rounded-xl px-4 py-3 space-y-2">
                  <div className="flex justify-between text-sm">
                    <span className="text-[var(--pt-text-secondary)]">Opening Float</span>
                    <span className="font-semibold tabular-nums">{formatKES(shift.opening_float)}</span>
                  </div>
                  <div className="flex justify-between text-sm">
                    <span className="text-[var(--pt-text-secondary)]">Cash Collected</span>
                    <span className="font-semibold tabular-nums">{formatKES(shift.cash_sales)}</span>
                  </div>
                  {(shift.cash_repayments ?? 0) > 0 && (
                    <div className="flex justify-between text-sm">
                      <span className="text-[var(--pt-text-secondary)]">Debt repayments (cash)</span>
                      <span className="font-semibold tabular-nums">{formatKES(shift.cash_repayments ?? 0)}</span>
                    </div>
                  )}
                  <div className="flex justify-between text-sm">
                    <span className="text-[var(--pt-text-secondary)]">Expected in Drawer</span>
                    <span className="font-bold tabular-nums">{formatKES(expectedCash(shift))}</span>
                  </div>
                  {shift.closing_cash != null && (
                    <>
                      <div className="border-t border-[var(--pt-border)] my-1" />
                      <div className="flex justify-between text-sm">
                        <span className="text-[var(--pt-text-secondary)]">Closing Cash</span>
                        <span className="font-semibold tabular-nums">{formatKES(shift.closing_cash)}</span>
                      </div>
                      <div className="flex justify-between text-sm">
                        <span className="flex items-center gap-1 text-[var(--pt-text-secondary)]">
                          {(() => {
                            const sev = varianceSeverity(shift.variance)
                            return sev && sev !== "ok" ? (
                              <AlertTriangle
                                size={12}
                                className={sev === "serious" ? "text-[var(--pt-red)]" : "text-[var(--pt-amber)]"}
                              />
                            ) : null
                          })()}
                          Variance
                        </span>
                        <span className={`font-bold tabular-nums ${
                          (() => {
                            const sev = varianceSeverity(shift.variance)
                            if (sev === "ok") return "text-[var(--pt-green)]"
                            if (sev === "serious") return "text-[var(--pt-red)]"
                            if (sev === "warn") return "text-[var(--pt-amber)]"
                            return ""
                          })()
                        }`}>
                          {shift.variance != null ? formatKES(shift.variance) : "—"}
                        </span>
                      </div>
                    </>
                  )}
                </div>
              </div>

              {/* Notes */}
              {shift.notes && (
                <div className="space-y-2">
                  <p className="text-[11px] font-bold text-[var(--pt-text-secondary)] uppercase tracking-wide">Notes</p>
                  <p className="text-sm bg-[var(--pt-muted)] rounded-xl px-4 py-3 text-[var(--pt-text)] whitespace-pre-line">{shift.notes}</p>
                </div>
              )}

              {!shift.clocked_out_at && (shift.staff_id === me || canCloseOthers) && (
                <CloseOpenShift key={shift.id} shift={shift} isOwn={shift.staff_id === me} />
              )}
            </>
          )}
        </div>
      </SheetContent>
    </Sheet>
  )
}
