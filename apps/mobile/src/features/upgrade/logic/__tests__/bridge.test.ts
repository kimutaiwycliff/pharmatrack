import { describe, expect, it } from "vitest"
import { bridgeStep, isInvited, parseBridgeManifest } from "../bridge"

const url = "https://dl.pharmatrack.co.ke/android/v2.0.0/pharmatrack.apk"
const who = { organizationId: "org-1", deviceId: "dev-1", android: true, offlineEdition: false }

describe("parseBridgeManifest", () => {
  it("accepts a well-formed manifest", () => {
    expect(parseBridgeManifest({ version: "2.0.0", url, audience: "all" })).toEqual({ version: "2.0.0", url, audience: "all" })
    expect(parseBridgeManifest({ version: "2.0.1", url, audience: { organizations: ["org-1", 5] } }))
      .toEqual({ version: "2.0.1", url, audience: { organizations: ["org-1"], devices: undefined } })
  })
  it("rejects anything else, so a bad upload shows nothing", () => {
    expect(parseBridgeManifest(null)).toBeNull()
    expect(parseBridgeManifest({ version: "1.4.0", url, audience: "all" })).toBeNull()
    expect(parseBridgeManifest({ version: "2.0.0", url: "https://example.com/x.apk", audience: "all" })).toBeNull()
    expect(parseBridgeManifest({ version: "2.0.0", url, audience: "some" })).toBeNull()
    expect(parseBridgeManifest({ version: "2.0.0", url })).toBeNull()
  })
})

describe("isInvited", () => {
  const m = { version: "2.0.0", url, audience: { organizations: ["org-1"], devices: ["dev-9"] } }
  it("matches the pharmacy or the phone", () => {
    expect(isInvited(m, { organizationId: "org-1", deviceId: null })).toBe(true)
    expect(isInvited(m, { organizationId: null, deviceId: "dev-9" })).toBe(true)
    expect(isInvited(m, { organizationId: "org-2", deviceId: "dev-1" })).toBe(false)
    expect(isInvited(m, { organizationId: null, deviceId: null })).toBe(false)
  })
})

describe("bridgeStep", () => {
  const m = parseBridgeManifest({ version: "2.0.0", url, audience: "all" })
  it("waits for every pending item to upload", () => {
    expect(bridgeStep(m, who, { pending: 3 })).toEqual({ kind: "sync_first", pending: 3 })
    expect(bridgeStep(m, who, { pending: 0 })).toEqual({ kind: "ready", url, version: "2.0.0" })
  })
  it("never shows on iOS, the Offline Edition, without a manifest or outside the audience", () => {
    expect(bridgeStep(m, { ...who, android: false }, { pending: 0 }).kind).toBe("hidden")
    expect(bridgeStep(m, { ...who, offlineEdition: true }, { pending: 0 }).kind).toBe("hidden")
    expect(bridgeStep(null, who, { pending: 0 }).kind).toBe("hidden")
    const only = parseBridgeManifest({ version: "2.0.0", url, audience: { organizations: ["org-2"] } })
    expect(bridgeStep(only, who, { pending: 0 }).kind).toBe("hidden")
  })
})
