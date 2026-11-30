// Email to a pharmacy owner when the operator closes a pharmacy that never
// started (lib/platform/close.ts). Plain, honest, and gives a way back.

function esc(s: string): string {
  return s.replace(/[<>&"]/g, (c) => ({ "<": "&lt;", ">": "&gt;", "&": "&amp;", '"': "&quot;" }[c] ?? c))
}

export function closedNoticeEmail(ctx: { orgName: string; ownerName: string; purgeAt: Date; replyTo: string }): { subject: string; html: string } {
  const when = ctx.purgeAt.toLocaleDateString("en-KE", { timeZone: "Africa/Nairobi", day: "numeric", month: "long", year: "numeric" })
  const first = ctx.ownerName.trim().split(/\s+/)[0] || "there"
  const subject = `We've closed ${ctx.orgName}'s PharmaTrack account`
  const html = `
    <div style="font-family:system-ui,sans-serif;max-width:480px;color:#111827">
      <h2 style="margin:0 0 12px">Your PharmaTrack account is closed</h2>
      <p>Hi ${esc(first)},</p>
      <p>
        <strong>${esc(ctx.orgName)}</strong> signed up for PharmaTrack but no sales were ever recorded,
        so we've closed the account. Sign-in for its staff is switched off.
      </p>
      <p>
        If you'd still like to use PharmaTrack, just reply to this email before <strong>${esc(when)}</strong>
        and we'll reopen it as it was. After that date the account and its setup are deleted for good.
      </p>
      <p>
        Questions? Reply here or write to <a href="mailto:${esc(ctx.replyTo)}" style="color:#15803d">${esc(ctx.replyTo)}</a>.
      </p>
      <p style="color:#6b7280;font-size:13px;margin-top:24px">— The PharmaTrack team</p>
    </div>`
  return { subject, html }
}
