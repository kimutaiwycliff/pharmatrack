import { isNotNull, or, sql } from "drizzle-orm"
import { product, type DrizzleDB } from "@pharmatrack/db"
import { deleteProductImage, listProductImages } from "@/lib/storage"

// Product photos live in the products bucket as `<orgId>/<uuid>.<ext>` (see
// api/uploads/product-image) and are referenced by product.image_url as
// `/api/media/<key>`. When a photo is replaced or removed, or its product is
// deleted, the file is deleted too, unless another product still shows it.

/** The shape every uploaded key has. Anything else in the bucket is left alone. */
const UPLOAD_KEY = /^[^/]+\/[0-9a-f-]{36}\.(png|jpe?g|webp|gif|avif)$/i

/** Uploads younger than this are kept by the sweep: the person may not have pressed Save yet. */
export const UPLOAD_GRACE_MS = 48 * 60 * 60 * 1000

/** The storage key behind an image URL (relative or absolute `/api/media/<key>`), or null. */
export function imageKey(url: string | null | undefined): string | null {
  if (!url) return null
  let path: string
  try { path = new URL(url, "http://local").pathname } catch { return null }
  const m = /^\/api\/media\/(.+)$/.exec(path)
  if (!m) return null
  let key: string
  try { key = decodeURIComponent(m[1]!) } catch { return null }
  return UPLOAD_KEY.test(key) ? key : null
}

/**
 * The key behind `url` if it is one of this organization's own uploads. image_url
 * comes from the client, so a product may point anywhere: only files under the
 * organization's own prefix are ever deleted on its behalf.
 */
export function ownImageKey(url: string | null | undefined, organizationId: string): string | null {
  const key = imageKey(url)
  return key && key.startsWith(`${organizationId}/`) ? key : null
}

/**
 * Of the images these URLs point at, the keys no product in the organization
 * uses any more. Call inside the tenant transaction, after the update or delete;
 * delete the files with [deleteImageFiles] once it has committed.
 */
export async function unusedImageKeys(db: DrizzleDB, organizationId: string, urls: Array<string | null | undefined>): Promise<string[]> {
  const keys = [...new Set(urls.map((u) => ownImageKey(u, organizationId)).filter((k): k is string => k != null))]
  if (keys.length === 0) return []
  // Keys are hex, dashes and an extension: no LIKE wildcards to escape.
  const still = await db.select({ url: product.image_url }).from(product)
    .where(or(...keys.map((k) => sql`${product.image_url} like ${"%" + k}`)))
  const used = new Set(still.map((r) => imageKey(r.url)).filter(Boolean))
  return keys.filter((k) => !used.has(k))
}

/** Deletes the files. Never throws: a file left behind is swept up later. */
export async function deleteImageFiles(keys: string[]): Promise<void> {
  for (const key of keys) {
    try {
      await deleteProductImage(key)
    } catch (err) {
      console.warn(`[product-images] could not delete ${key}:`, err)
    }
  }
}

/** Deletes every photo of a purged organization. Never throws. */
export async function deleteOrganizationImages(organizationId: string): Promise<number> {
  try {
    const objects = await listProductImages(`${organizationId}/`)
    await deleteImageFiles(objects.map((o) => o.key))
    return objects.length
  } catch (err) {
    console.warn(`[product-images] could not clear images of ${organizationId}:`, err)
    return 0
  }
}

/**
 * Which stored uploads to delete: not used by any product and older than the
 * grace period. Pure, for the sweep and its tests.
 */
export function orphanedKeys(
  objects: Array<{ key: string; lastModified: Date }>,
  referencedUrls: Array<string | null>,
  now: Date,
  graceMs = UPLOAD_GRACE_MS,
): string[] {
  const used = new Set(referencedUrls.map(imageKey).filter(Boolean))
  return objects
    .filter((o) => UPLOAD_KEY.test(o.key) && !used.has(o.key) && now.getTime() - o.lastModified.getTime() > graceMs)
    .map((o) => o.key)
}

/**
 * Daily sweep: deletes uploads no product uses (photos replaced before this
 * cleanup existed, uploads never saved, organizations already purged).
 * `db` must see every organization's products (the admin connection).
 */
export async function sweepOrphanedImages(db: DrizzleDB, now = new Date()): Promise<{ checked: number; deleted: number }> {
  const objects = await listProductImages()
  if (objects.length === 0) return { checked: 0, deleted: 0 }
  const rows = await db.select({ url: product.image_url }).from(product).where(isNotNull(product.image_url))
  const orphans = orphanedKeys(objects, rows.map((r) => r.url), now)
  await deleteImageFiles(orphans)
  return { checked: objects.length, deleted: orphans.length }
}
