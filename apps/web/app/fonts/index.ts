import localFont from "next/font/local"

// Fonts are committed here (Latin, variable weight) instead of fetched from
// Google at build time: the build-time download failed CI and deploys at
// random ("next/font/google queries have exactly one entry"). All three are
// SIL Open Font License 1.1, which allows bundling them with the app.

/** Body text (the app's main face). */
export const inter = localFont({
  src: "./Inter-Variable-latin.woff2",
  weight: "100 900",
  variable: "--font-inter",
  display: "swap",
})

/** Numbers and codes. */
export const jetbrainsMono = localFont({
  src: "./JetBrainsMono-Variable-latin.woff2",
  weight: "100 800",
  variable: "--font-jetbrains-mono",
  display: "swap",
  adjustFontFallback: false,
  fallback: ["ui-monospace", "SFMono-Regular", "Menlo", "monospace"],
})

/** Brand display face for headlines (marketing site, 404, error, loading). */
export const display = localFont({
  src: "./BricolageGrotesque-Variable-latin.woff2",
  weight: "200 800",
  variable: "--font-display",
  display: "swap",
})
