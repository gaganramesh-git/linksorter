package linksorter.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.io.IOException

/** A small copy of each link's picture, kept inside the app: sites' own picture addresses stop working after a while. */
class Pictures(context: Context) {
    private val folder = File(context.applicationContext.filesDir, "pictures").apply { mkdirs() }
    private fun file(id: Long) = File(folder, "$id.jpg")

    /** Downloads and shrinks a picture. A missing or broken one is fine: the link then shows its words instead. */
    fun fetch(id: Long, url: String?) {
        val bytes = try { url?.let(Fetcher::picture) } catch (e: IOException) { null } ?: return
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth < 60 || size.outHeight < 60) return
        val shrink = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(maxOf(1, minOf(size.outWidth, size.outHeight) / 360)) }
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, shrink) ?: return
        file(id).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    fun cached(id: Long): Bitmap? = cache[id]
    fun load(id: Long): Bitmap? = cache[id] ?: BitmapFactory.decodeFile(file(id).path)?.also { cache.put(id, it) }

    private companion object {
        val cache = object : LruCache<Long, Bitmap>(24_000_000) { override fun sizeOf(key: Long, value: Bitmap) = value.byteCount }
    }
}
