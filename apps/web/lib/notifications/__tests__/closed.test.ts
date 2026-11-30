import { describe, expect, it } from "vitest"
import { closedNoticeEmail } from "../closed"

describe("closedNoticeEmail", () => {
  const purgeAt = new Date("2026-12-07T09:00:00+03:00")

  it("names the pharmacy, gives the reopen deadline in Nairobi time and the reply address", () => {
    const { subject, html } = closedNoticeEmail({ orgName: "Uzima Chemist", ownerName: "Faith Wanjiru", purgeAt, replyTo: "help@pharmatrack.co.ke" })
    expect(subject).toBe("We've closed Uzima Chemist's PharmaTrack account")
    expect(html).toContain("Hi Faith,")
    expect(html).toContain("7 December 2026")
    expect(html).toContain("mailto:help@pharmatrack.co.ke")
  })

  it("escapes names", () => {
    const { html } = closedNoticeEmail({ orgName: "<b>Bad</b> & Co", ownerName: "", purgeAt, replyTo: "a@b.co" })
    expect(html).toContain("&lt;b&gt;Bad&lt;/b&gt; &amp; Co")
    expect(html).toContain("Hi there,")
  })
})
