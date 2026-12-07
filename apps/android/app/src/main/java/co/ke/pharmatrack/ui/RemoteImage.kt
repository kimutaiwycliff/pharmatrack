package co.ke.pharmatrack.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.designsystem.Pt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream

/** Product photos (`/api/media/…`, public and immutable): fetched once, kept in memory. */
object ProductImages {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }

    suspend fun load(http: OkHttpClient, baseUrl: String, url: String, maxPx: Int): Bitmap? {
        val full = if (url.startsWith("http")) url else baseUrl + url
        cache.get("$full@$maxPx")?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                http.newCall(Request.Builder().url(full).build()).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val bytes = r.body.bytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }.getOrNull()?.also { cache.put("$full@$maxPx", it) }
        }
    }

    /**
     * A picked or camera photo, upright and at most [maxPx] on its long side, as
     * JPEG — a few hundred KB instead of a multi-MB original (the server caps at 5 MB).
     */
    suspend fun prepare(context: Context, uri: Uri, maxPx: Int = 1024): ByteArray = withContext(Dispatchers.IO) {
        val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder applies the EXIF rotation itself.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                val s = info.size; val scale = minOf(1f, maxPx.toFloat() / maxOf(s.width, s.height))
                d.setTargetSize((s.width * scale).toInt().coerceAtLeast(1), (s.height * scale).toInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val raw = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: error("Not an image")
            val scale = minOf(1f, maxPx.toFloat() / maxOf(raw.width, raw.height))
            if (scale < 1f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true) else raw
        }
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }
}

/** A product photo, or a placeholder while loading / when there is none. */
@Composable
fun ProductThumb(http: OkHttpClient, baseUrl: String, url: String?, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val px = (size.value * 3).toInt()
    val bmp by produceState<Bitmap?>(null, url) { value = url?.let { ProductImages.load(http, baseUrl, it, px) } }
    Box(modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Pt.colors.mutedStrong), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.Medication, null, tint = Pt.colors.textTertiary, modifier = Modifier.size(size / 2))
    }
}
