"use client"

import Link from "next/link"
import { use, useState } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { ArrowLeft, Banknote, Loader2, Phone, Smartphone, Ban } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Dialog, DialogContent } from "@/components/ui/dialog"
import { LoadError } from "@/components/LoadError"
import { SaleDetailSheet } from "@/components/sales/SaleDetailSheet"
import { formatKES } from "@/lib/store/cartStore"
import { useCan } from "@/lib/store/sessionStore"
import type { StatementEntry } from "@/lib/credit/queries"

// One customer's credit statement (ADR-026): every credit sale, repayment and
// write-off with the balance after each, plus recording a payment.

interface Statement {
  customer: { id: string; full_name: string; phone: string | null }
  balance: number
  entries: StatementEntry[]
}

const KIND_LABEL: Record<StatementEntry["kind"], string> = {
  sale: "Credit sale", repayment: "Payment", write_off: "Written off", reversal: "Sale cancelled",
}
const when = (iso: string) =>
  new Date(iso).toLocaleString("en-KE", { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit", timeZone: "Africa/Nairobi" })

export default function DebtorStatementPage({ params }: { params: Promise<{ customerId: string }> }) {
  const { customerId } = use(params)
  const qc = useQueryClient()
  const canWriteOff = useCan("credit.write_off")
  const [dialog, setDialog] = useState<"repayment" | "write_off" | null>(null)
  const [saleId, setSaleId] = useState<string | null>(null)

  const query = useQuery<Statement>({
    queryKey: ["debtor", customerId],
    queryFn: async () => {
      const res = await fetch(`/api/debtors/${customerId}`)
      if (!res.ok) throw new Error("Failed to load the statement")
      return res.json() as Promise<Statement>
    },
  })
  const s = query.data

  function recorded(next: Statement) {
    qc.setQueryData(["debtor", customerId], next)
    void qc.invalidateQueries({ queryKey: ["debtors"] })
    setDialog(null)
  }

  return (
    <div className="max-w-3xl">
      <Link href="/debtors" className="inline-flex items-center gap-1.5 text-sm text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)] mb-4">
        <ArrowLeft size={14} /> Debtors
      </Link>

      {query.isError ? (
        <LoadError what="this statement" onRetry={() => void query.refetch()} />
      ) : !s ? (
        <div className="space-y-3">
          <div className="h-24 rounded-xl bg-[var(--pt-muted-strong)] animate-pulse" />
          <div className="h-64 rounded-xl bg-[var(--pt-muted-strong)] animate-pulse" />
        </div>
      ) : (
        <>
          <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] px-5 py-4 flex flex-wrap items-center justify-between gap-4">
            <div className="min-w-0">
              <h1 className="text-xl font-bold tracking-tight truncate">{s.customer.full_name}</h1>
              {s.customer.phone && (
                <a href={`tel:${s.customer.phone}`} className="inline-flex items-center gap-1.5 text-sm text-[var(--pt-text-secondary)] hover:text-[var(--pt-text)] tabular-nums mt-0.5">
                  <Phone size={13} /> {s.customer.phone}
                </a>
              )}
            </div>
            <div className="text-right">
              <p className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)]">Owes now</p>
              <p className={`text-2xl font-bold tabular-nums ${s.balance > 0 ? "text-amber-700 dark:text-amber-300" : ""}`}>
                {s.balance > 0 ? formatKES(s.balance) : "Paid up"}
              </p>
            </div>
            {s.balance > 0 && (
              <div className="flex gap-2 w-full sm:w-auto">
                <Button onClick={() => setDialog("repayment")} className="gap-1.5 flex-1 sm:flex-none"><Banknote size={15} /> Record payment</Button>
                {canWriteOff && (
                  <Button variant="outline" onClick={() => setDialog("write_off")} className="gap-1.5"><Ban size={14} /> Write off</Button>
                )}
              </div>
            )}
          </div>

          <h2 className="text-[11px] font-semibold uppercase tracking-wide text-[var(--pt-text-tertiary)] mt-6 mb-2">Statement</h2>
          <div className="bg-[var(--pt-surface)] rounded-xl border border-[var(--pt-border)] overflow-hidden divide-y divide-[var(--pt-border)]">
            {[...s.entries].reverse().map((e) => (
              <div key={e.id} className="flex items-start gap-3 px-4 sm:px-5 py-3">
                <div className="min-w-0 flex-1">
                  <p className="text-sm font-semibold">
                    {KIND_LABEL[e.kind]}
                    {e.kind === "repayment" && e.method && <span className="font-normal text-[var(--pt-text-secondary)]"> · {e.method === "cash" ? "Cash" : "M-Pesa"}</span>}
                    {e.reference && <span className="font-mono font-normal text-[var(--pt-text-secondary)]"> · {e.reference}</span>}
                  </p>
                  <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5">
                    {when(e.created_at)}
                    {e.recorded_by_name ? ` · ${e.recorded_by_name}` : ""}
                    {e.branch_name ? ` · ${e.branch_name}` : ""}
                  </p>
                  {e.sale_id && e.receipt_number && (
                    <button type="button" onClick={() => setSaleId(e.sale_id)} className="text-xs font-semibold text-[var(--pt-green-700)] hover:underline mt-0.5 font-mono">
                      {e.receipt_number}
                    </button>
                  )}
                  {e.note && <p className="text-xs text-[var(--pt-text-secondary)] mt-0.5 italic">{e.note}</p>}
                </div>
                <div className="text-right shrink-0">
                  <p className={`text-sm font-semibold tabular-nums ${e.signed > 0 ? "" : "text-[var(--pt-green-700)]"}`}>
                    {e.signed > 0 ? "+" : "−"}{formatKES(Math.abs(e.signed))}
                  </p>
                  <p className="text-[11px] text-[var(--pt-text-tertiary)] tabular-nums">owes {formatKES(e.balance)}</p>
                </div>
              </div>
            ))}
            {s.entries.length === 0 && <p className="px-5 py-6 text-sm text-[var(--pt-text-secondary)]">No credit history.</p>}
          </div>

          {dialog && (
            <EntryDialog
              kind={dialog}
              customerId={customerId}
              name={s.customer.full_name}
              owed={s.balance}
              onClose={() => setDialog(null)}
              onDone={recorded}
            />
          )}
        </>
      )}
      <SaleDetailSheet saleId={saleId} onClose={() => setSaleId(null)} />
    </div>
  )
}

function EntryDialog({ kind, customerId, name, owed, onClose, onDone }: {
  kind: "repayment" | "write_off"
  customerId: string
  name: string
  owed: number
  onClose: () => void
  onDone: (s: Statement) => void
}) {
  const [amount, setAmount] = useState(owed.toFixed(2))
  const [method, setMethod] = useState<"cash" | "mpesa">("cash")
  const [reference, setReference] = useState("")
  const [note, setNote] = useState("")
  const [saving, setSaving] = useState(false)
  const value = Number(amount)
  const amountProblem = !(value > 0) ? "Enter the amount" : Math.round(value * 100) > Math.round(owed * 100) ? `${name} owes ${formatKES(owed)}` : null
  const refProblem = kind === "repayment" && method === "mpesa" && !reference.trim() ? "Enter the M-Pesa code" : null
  const noteProblem = kind === "write_off" && note.trim().length < 3 ? "Say why you are writing it off" : null
  const problem = amountProblem ?? refProblem ?? noteProblem

  async function save() {
    if (problem || saving) return
    setSaving(true)
    try {
      const res = await fetch(`/api/debtors/${customerId}/entries`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(kind === "repayment"
          ? { kind, amount: value, method, reference: reference.trim() || null, note: note.trim() || null }
          : { kind, amount: value, note: note.trim() }),
      })
      const body = (await res.json().catch(() => ({}))) as { error?: string; statement?: Statement; in_shift?: boolean }
      if (!res.ok || !body.statement) throw new Error(body.error ?? "Couldn't save")
      toast.success(kind === "repayment"
        ? `Payment of ${formatKES(value)} recorded${method === "cash" ? (body.in_shift ? ", counted in your shift's cash" : "") : ""}`
        : `${formatKES(value)} written off`)
      onDone(body.statement)
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "Couldn't save")
    } finally {
      setSaving(false)
    }
  }

  const label = "block text-sm font-medium"
  return (
    <Dialog open onOpenChange={(v) => !v && onClose()}>
      <DialogContent className="max-w-[420px]">
        <h2 className="text-lg font-bold">{kind === "repayment" ? "Record payment" : "Write off debt"}</h2>
        <p className="text-sm text-[var(--pt-text-secondary)] -mt-2">{name} owes {formatKES(owed)}.</p>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); void save() }}>
          <label className={label}>
            Amount (KSh)
            <Input type="number" min={0} step="0.01" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} autoFocus className="mt-1.5 h-10 tabular-nums" />
            {amountProblem && amount !== "" && <span className="mt-1 block text-xs font-normal text-[var(--pt-red)]">{amountProblem}</span>}
          </label>
          {kind === "repayment" && (
            <>
              <div className="grid grid-cols-2 gap-2">
                {(["cash", "mpesa"] as const).map((m) => (
                  <button key={m} type="button" onClick={() => setMethod(m)} aria-pressed={method === m}
                    className={`h-10 rounded-lg border text-sm font-medium inline-flex items-center justify-center gap-1.5 ${method === m
                      ? "border-[var(--pt-green)] bg-[var(--pt-green-50)] text-[var(--pt-green-700)]"
                      : "border-[var(--pt-border)] text-[var(--pt-text-secondary)] hover:bg-[var(--pt-muted)]"}`}>
                    {m === "cash" ? <Banknote size={15} /> : <Smartphone size={15} />} {m === "cash" ? "Cash" : "M-Pesa"}
                  </button>
                ))}
              </div>
              <label className={label}>
                {method === "mpesa" ? "M-Pesa code" : "Receipt no."}
                {method === "cash" && <span className="font-normal text-[var(--pt-text-tertiary)]"> · optional</span>}
                <Input value={reference} onChange={(e) => setReference(e.target.value.slice(0, 40))} className="mt-1.5 h-10 font-mono uppercase" placeholder={method === "mpesa" ? "e.g. SLK4H7XQ2P" : ""} />
              </label>
              {method === "cash" && (
                <p className="text-xs text-[var(--pt-text-tertiary)] -mt-2">Cash goes into your open shift&apos;s drawer total, so it balances when you close.</p>
              )}
            </>
          )}
          <label className={label}>
            {kind === "write_off" ? "Reason" : "Note"}
            {kind === "repayment" && <span className="font-normal text-[var(--pt-text-tertiary)]"> · optional</span>}
            <Input value={note} onChange={(e) => setNote(e.target.value.slice(0, 300))} className="mt-1.5 h-10"
              placeholder={kind === "write_off" ? "e.g. Customer moved away, can't be reached" : ""} />
          </label>
          <div className="grid grid-cols-2 gap-2">
            <Button type="button" variant="outline" onClick={onClose}>Cancel</Button>
            <Button type="submit" disabled={!!problem || saving} variant={kind === "write_off" ? "destructive" : "default"} className="gap-1.5">
              {saving && <Loader2 size={14} className="animate-spin" />}
              {kind === "repayment" ? "Save payment" : "Write off"}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  )
}
