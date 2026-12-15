package com.nickbevers.iglomusic.ui.cover

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.IgloMusicApplication
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.OfflineRepository
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal class CoverLoader(context: Context) {
    private data class Key(val client: LibraryClient?, val albumId: String, val pixels: Int, val localFirst: Boolean)
    private data class Cover(val bitmap: Bitmap?)

    private val app = context.applicationContext as IgloMusicApplication
    private val memoryClass = context.getSystemService(ActivityManager::class.java).memoryClass
    private val cache = object : LruCache<Key, Cover>(memoryClass.coerceIn(1, 128) * 1024 * 1024 / 16) {
        override fun sizeOf(key: Key, value: Cover): Int = value.bitmap?.allocationByteCount ?: 128
    }
    private val permits = Semaphore(4)

    fun cached(client: LibraryClient?, albumId: String, pixels: Int, localFirst: Boolean): Bitmap? =
        cache.get(key(client, albumId, pixels, localFirst))?.bitmap

    suspend fun load(
        client: LibraryClient?,
        albumId: String,
        pixels: Int,
        offline: OfflineRepository?,
    ): Bitmap? {
        val key = key(client, albumId, pixels, offline != null)
        cache.get(key)?.let { return it.bitmap }
        return permits.withPermit {
            cache.get(key)?.let { return@withPermit it.bitmap }
            val local = try {
                if (albumId.isPhoneId()) app.phoneMusic.cover(albumId) else offline?.playbackCover(albumId)
            } catch (_: IOException) {
                null
            }
            try {
                val bytes = local ?: client?.takeUnless { albumId.isPhoneId() }?.cover(albumId, size = key.pixels)
                val image = bytes?.let { withContext(Dispatchers.Default) { decode(it, key.pixels) } }
                if (image != null || offline == null || albumId.isPhoneId()) cache.put(key, Cover(image))
                image
            } catch (_: LibraryError) {
                null
            }
        }
    }

    private fun key(client: LibraryClient?, albumId: String, pixels: Int, localFirst: Boolean): Key {
        val target = when {
            pixels <= 40 -> 40
            pixels <= 80 -> 80
            pixels <= 160 -> 160
            localFirst && pixels > 320 -> 600
            else -> 320
        }
        return Key(client, albumId, target, localFirst)
    }

    private fun decode(bytes: ByteArray, pixels: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val shortestSide = minOf(options.outWidth, options.outHeight)
        if (shortestSide <= 0) return null

        options.inSampleSize = 1
        while (shortestSide / options.inSampleSize / 2 >= pixels) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
