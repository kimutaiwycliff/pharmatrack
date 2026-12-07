import { describe, expect, it, vi } from "vitest"

vi.mock("@/lib/storage", () => ({ deleteProductImage: vi.fn(), listProductImages: vi.fn() }))

import { imageKey, orphanedKeys, ownImageKey, UPLOAD_GRACE_MS } from "../images"

const ORG = "482bba55-661e-4fe8-b71a-1bbc1ff66252"
const OTHER = "11111111-2222-3333-4444-555555555555"
const K1 = `${ORG}/50cebb15-647d-4844-91e8-5c09abfbdbd0.jpg`
const K2 = `${ORG}/7f1b2c3d-1111-2222-3333-444455556666.png`

describe("imageKey", () => {
  it("reads relative and absolute media URLs", () => {
    expect(imageKey(`/api/media/${K1}`)).toBe(K1)
    expect(imageKey(`https://pharmatrack.co.ke/api/media/${K1}`)).toBe(K1)
  })
  it("ignores anything that is not one of our uploads", () => {
    expect(imageKey(null)).toBeNull()
    expect(imageKey("")).toBeNull()
    expect(imageKey("https://example.com/pic.jpg")).toBeNull()
    expect(imageKey(`/api/media/${OTHER}/..%2F${K2}`)).toBeNull()
    expect(imageKey(`/api/media/${ORG}/logo.png`)).toBeNull()
    expect(imageKey("file:///storage/emulated/0/pic.jpg")).toBeNull()
  })
})

describe("ownImageKey", () => {
  it("only claims files under the organization's own prefix", () => {
    expect(ownImageKey(`/api/media/${K1}`, ORG)).toBe(K1)
    expect(ownImageKey(`/api/media/${K1}`, OTHER)).toBeNull()
  })
  it("judges the file a dotted path really points at", () => {
    expect(ownImageKey(`/api/media/${OTHER}/../${K1}`, OTHER)).toBeNull()
    expect(ownImageKey(`/api/media/${OTHER}/../${K1}`, ORG)).toBe(K1)
  })
})

describe("orphanedKeys", () => {
  const now = new Date("2026-12-07T12:00:00Z")
  const old = new Date(now.getTime() - UPLOAD_GRACE_MS - 1)
  const fresh = new Date(now.getTime() - 60_000)

  it("deletes old files no product uses", () => {
    expect(orphanedKeys([{ key: K1, lastModified: old }, { key: K2, lastModified: old }], [`/api/media/${K2}`], now)).toEqual([K1])
  })
  it("keeps recent uploads that may not be saved yet", () => {
    expect(orphanedKeys([{ key: K1, lastModified: fresh }], [], now)).toEqual([])
  })
  it("matches references written as absolute URLs", () => {
    expect(orphanedKeys([{ key: K1, lastModified: old }], [`https://pharmatrack.co.ke/api/media/${K1}`], now)).toEqual([])
  })
  it("never touches objects that are not product uploads", () => {
    expect(orphanedKeys([{ key: "backups/db.sql.gz", lastModified: old }, { key: `${ORG}/notes.txt`, lastModified: old }], [], now)).toEqual([])
  })
})
