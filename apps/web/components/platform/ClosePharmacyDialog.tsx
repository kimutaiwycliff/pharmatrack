"use client"

import { useState } from "react"
import { toast } from "sonner"
import { Ban, Loader2, LogOut, MailCheck, Trash2 } from "lucide-react"
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Switch } from "@/components/ui/switch"

// Operator console → "Close pharmacy" for tenants that never sold anything
// (one from the tenant page, or several from the list). Server checks each
// one again (zero sales) — see app/api/platform/tenants/close.

export interface ClosableTenant { id: string; name: string }

const REASONS = ["Never started", "No response to follow-ups", "Duplicate sign-up", "Test account"] as const
const GRACE_DAYS = 7

interface CloseResponse {
  closed: number
  results: Array<{ org_id: string; ok: boolean; name?: string; error?: string; email?: "sent" | "skipped" | "failed" }>
}

export function ClosePharmacyDialog({ tenants, open, onClose, onDone }: {
  tenants: ClosableTenant[]; open: boolean; onClose: () => void; onDone: (closedIds: string[]) => void
}) {
  const [reason, setReason] = useState<string>(REASONS[0])
  const [other, setOther] = useState("")
  const [notify, setNotify] = useState(true)
  const [busy, setBusy] = useState(false)
  const many = tenants.length > 1
  const label = many ? `${tenants.length} pharmacies` : tenants[0]?.name ?? "this pharmacy"
  const finalReason = reason === "Other" ? other.trim() : reason

  async function submit() {
    setBusy(true)
    try {
      const res = await fetch("/api/platform/tenants/close", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ org_ids: tenants.map((t) => t.id), reason: finalReason || undefined, notify }),
      })
      const json = (await res.json().catch(() => ({}))) as Partial<CloseResponse> & { error?: string }
      if (!res.ok || !json.results) throw new Error(json.error ?? "Couldn't close")
      const ok = json.results.filter((r) => r.ok)
      const failed = json.results.filter((r) => !r.ok)
      const emailIssues = ok.filter((r) => notify && r.email !== "sent").length
      if (ok.length) {
        toast.success(`${ok.length === 1 ? ok[0]!.name : `${ok.length} pharmacies`} closed`, {
          description: emailIssues ? `${emailIssues} owner email${emailIssues === 1 ? "" : "s"} couldn't be sent.` : notify ? "Owners were emailed." : undefined,
        })
      }
      for (const f of failed) toast.error(f.error ?? "Couldn't close", { duration: 8000 })
      onDone(ok.map((r) => r.org_id))
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "Couldn't close")
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog open={open} onOpenChange={(v) => !v && !busy && onClose()}>
      <DialogContent className="max-w-[480px]">
        <DialogHeader>
          <DialogTitle>Close {label}?</DialogTitle>
          <DialogDescription>For pharmacies that signed up but never made a sale.</DialogDescription>
        </DialogHeader>

        {many && (
          <ul className="max-h-32 overflow-y-auto rounded-lg border border-[var(--pt-border)] divide-y divide-[var(--pt-border)] text-[13px]">
            {tenants.map((t) => <li key={t.id} className="px-3 py-1.5 truncate">{t.name}</li>)}
          </ul>
        )}

        <ul className="space-y-2 text-[13px]">
          <li className="flex gap-2.5"><Ban size={16} className="shrink-0 mt-0.5 text-[var(--pt-red)]" aria-hidden /><span><strong>Now:</strong> staff can&apos;t sign in (password or PIN), open sessions end, and tills and phones are unpaired.</span></li>
          <li className="flex gap-2.5"><LogOut size={16} className="shrink-0 mt-0.5 text-[var(--pt-text-secondary)]" aria-hidden /><span>It leaves your health list, insights and the Monday digest.</span></li>
          <li className="flex gap-2.5"><Trash2 size={16} className="shrink-0 mt-0.5 text-[var(--pt-text-secondary)]" aria-hidden /><span><strong>In {GRACE_DAYS} days:</strong> deleted for good. You can reopen it until then.</span></li>
        </ul>

        <fieldset className="space-y-2">
          <legend className="text-[12px] font-semibold text-[var(--pt-text-secondary)] mb-1.5">Reason</legend>
          <div className="flex flex-wrap gap-1.5">
            {[...REASONS, "Other"].map((r) => (
              <button
                key={r} type="button" onClick={() => setReason(r)} aria-pressed={reason === r}
                className={`rounded-full border px-3 py-1 text-[12px] font-medium transition-colors ${
                  reason === r ? "border-[var(--pt-green)] bg-[var(--pt-green-50)] text-[var(--pt-green-600)]" : "border-[var(--pt-border)] text-[var(--pt-text-secondary)] hover:border-[var(--pt-text-tertiary)]"
                }`}
              >{r}</button>
            ))}
          </div>
          {reason === "Other" && <Input value={other} onChange={(e) => setOther(e.target.value)} maxLength={500} placeholder="Why it's being closed" className="h-9" autoFocus />}
        </fieldset>

        <label htmlFor="close-notify" className="flex items-start gap-3 rounded-lg border border-[var(--pt-border)] p-3 cursor-pointer">
          <MailCheck size={16} className="shrink-0 mt-0.5 text-[var(--pt-text-secondary)]" aria-hidden />
          <span className="flex-1 text-[13px]">
            <span className="font-medium">Email the owner{many ? "s" : ""}</span>
            <span className="block text-[12px] text-[var(--pt-text-secondary)]">“We&apos;ve closed your account. Reply within {GRACE_DAYS} days to keep it.”</span>
          </span>
          <Switch id="close-notify" checked={notify} onCheckedChange={setNotify} />
        </label>

        <DialogFooter>
          <Button variant="outline" onClick={onClose} disabled={busy}>Cancel</Button>
          <Button onClick={submit} disabled={busy || (reason === "Other" && !other.trim())} className="gap-1.5 bg-[var(--pt-red)] hover:opacity-90 text-white border-transparent">
            {busy && <Loader2 size={14} className="animate-spin" />} Close {many ? `${tenants.length} pharmacies` : "pharmacy"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
