import Ionicons from "@expo/vector-icons/Ionicons"
import { useEffect, useState } from "react"
import { Linking, Platform, StyleSheet, View } from "react-native"
import { Button, Card, Text } from "../../../components"
import { env } from "../../../lib/env"
import { syncNow } from "../../../lib/sync/engine"
import { toast } from "../../../lib/toast"
import { useSessionStore } from "../../../store/session"
import { useSyncStore } from "../../../store/sync"
import { useTheme } from "../../../theme/useTheme"
import { space } from "../../../theme/tokens"
import { BRIDGE_MANIFEST_URL, bridgeStep, parseBridgeManifest, type BridgeManifest } from "../logic/bridge"

// "PharmaTrack 2.0 is ready" (ADR-022 cut-over). Uploads everything first,
// then opens the 2.0 APK in the browser; Android installs it over this app.
// Shown only to phones the bridge manifest invites (logic/bridge.ts).

const REFRESH_MS = 6 * 60 * 60 * 1000
let cached: { at: number; manifest: BridgeManifest | null } | null = null

async function loadManifest(): Promise<BridgeManifest | null> {
  if (cached && Date.now() - cached.at < REFRESH_MS) return cached.manifest
  try {
    const res = await fetch(`${BRIDGE_MANIFEST_URL}?t=${Math.floor(Date.now() / REFRESH_MS)}`, { headers: { Accept: "application/json" } })
    const manifest = res.ok ? parseBridgeManifest(await res.json()) : null
    cached = { at: Date.now(), manifest }
    return manifest
  } catch {
    return cached?.manifest ?? null // offline: keep what we knew
  }
}

export function UpgradeCard() {
  const theme = useTheme()
  const [manifest, setManifest] = useState<BridgeManifest | null>(cached?.manifest ?? null)
  const [busy, setBusy] = useState(false)
  const organizationId = useSessionStore((s) => s.organizationId)
  const deviceId = useSyncStore((s) => s.device?.id ?? null)
  const pending = useSyncStore((s) => s.pendingCount)

  useEffect(() => {
    let alive = true
    void loadManifest().then((m) => { if (alive) setManifest(m) })
    return () => { alive = false }
  }, [])

  const who = { organizationId, deviceId, android: Platform.OS === "android", offlineEdition: !!env.EXPO_PUBLIC_OFFLINE_MODE }
  const step = bridgeStep(manifest, who, { pending })
  if (step.kind === "hidden") return null

  async function update() {
    setBusy(true)
    try {
      // Upload everything first; 2.0 would import what's left, but nothing should depend on that.
      await syncNow("upgrade", { force: true })
      const left = useSyncStore.getState().pendingCount
      const now = bridgeStep(manifest, who, { pending: left })
      if (now.kind !== "ready") {
        toast.error(`${left} item${left === 1 ? "" : "s"} couldn't upload yet. Connect to the internet and try again.`)
        return
      }
      await Linking.openURL(now.url)
    } catch {
      toast.error("Couldn't start the update. Check your connection and try again.")
    } finally {
      setBusy(false)
    }
  }

  return (
    <Card style={styles.card}>
      <View style={styles.row}>
        <Ionicons name="rocket-outline" size={20} color={theme.green600} />
        <Text variant="bodyStrong" style={styles.flex}>PharmaTrack {manifest?.version ?? "2.0"} is ready</Text>
      </View>
      <Text tone="secondary">
        Faster and much smaller. Your sales, staff PINs and settings carry over.
        {step.kind === "sync_first" ? ` ${step.pending} item${step.pending === 1 ? "" : "s"} will upload first.` : ""}
      </Text>
      <Text variant="caption" tone="secondary">
        Your browser downloads the update. Open it and tap Update — if Android asks, allow your browser to install apps. Then open PharmaTrack.
      </Text>
      <Button title="Update now" onPress={update} loading={busy} accessibilityHint="Uploads waiting sales, then downloads PharmaTrack 2.0" />
    </Card>
  )
}

const styles = StyleSheet.create({
  card: { gap: space.sm },
  row: { flexDirection: "row", alignItems: "center", gap: space.sm },
  flex: { flex: 1 },
})
