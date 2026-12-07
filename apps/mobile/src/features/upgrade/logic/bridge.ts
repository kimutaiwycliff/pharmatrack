// The 1.x → 2.0 bridge (ADR-022 "Cut-over"). This Expo app can't install an
// APK itself (no REQUEST_INSTALL_PACKAGES, and an OTA can't add a permission),
// so it syncs everything first and then opens the 2.0 APK in the browser;
// Android installs it over this app (same package, same signing key), keeping
// its data, which 2.0 imports on first launch.
//
// Who is offered 2.0 is decided by a manifest next to the APKs:
//   https://dl.pharmatrack.co.ke/android/native/bridge.json
//   { "version": "2.0.0", "url": "https://dl.pharmatrack.co.ke/android/v2.0.0/pharmatrack.apk",
//     "audience": "all" | { "organizations": ["<org id>"], "devices": ["<device id>"] } }
// No manifest, or one that doesn't name this pharmacy/phone → nothing shows.

export const BRIDGE_MANIFEST_URL = "https://dl.pharmatrack.co.ke/android/native/bridge.json"

export interface BridgeManifest {
  version: string
  url: string
  audience: "all" | { organizations?: string[]; devices?: string[] }
}

/** A manifest from the network, or null when it's missing or malformed. */
export function parseBridgeManifest(raw: unknown): BridgeManifest | null {
  if (!raw || typeof raw !== "object") return null
  const m = raw as Record<string, unknown>
  if (typeof m.version !== "string" || !/^2\.\d+\.\d+/.test(m.version)) return null
  if (typeof m.url !== "string" || !m.url.startsWith("https://dl.pharmatrack.co.ke/")) return null
  const a = m.audience
  const list = (v: unknown) => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : undefined)
  let audience: BridgeManifest["audience"]
  if (a === "all") audience = "all"
  else if (a && typeof a === "object") audience = { organizations: list((a as Record<string, unknown>).organizations), devices: list((a as Record<string, unknown>).devices) }
  else return null
  return { version: m.version, url: m.url, audience }
}

export function isInvited(m: BridgeManifest, who: { organizationId: string | null; deviceId: string | null }): boolean {
  if (m.audience === "all") return true
  return (!!who.organizationId && !!m.audience.organizations?.includes(who.organizationId)) ||
    (!!who.deviceId && !!m.audience.devices?.includes(who.deviceId))
}

export type BridgeStep =
  | { kind: "hidden" }
  /** Sales, shift opens/closes still to upload: 2.0 would import them, but we upload first to be safe. */
  | { kind: "sync_first"; pending: number }
  | { kind: "ready"; url: string; version: string }

/**
 * What the update card should offer. Refused items ("Needs attention") don't
 * block: 2.0 imports them and shows them in the same place.
 */
export function bridgeStep(
  m: BridgeManifest | null,
  who: { organizationId: string | null; deviceId: string | null; android: boolean; offlineEdition: boolean },
  outbox: { pending: number },
): BridgeStep {
  if (!m || !who.android || who.offlineEdition || !isInvited(m, who)) return { kind: "hidden" }
  if (outbox.pending > 0) return { kind: "sync_first", pending: outbox.pending }
  return { kind: "ready", url: m.url, version: m.version }
}
