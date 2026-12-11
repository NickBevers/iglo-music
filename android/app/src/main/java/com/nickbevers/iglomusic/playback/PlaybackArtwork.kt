package com.nickbevers.iglomusic.playback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.requireSafeFileId
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@UnstableApi
internal class PlaybackArtwork(
    private val scope: CoroutineScope,
    private val offline: OfflineRepository,
    private val streaming: StreamingAccess,
) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = load { data }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = load {
        require(uri.scheme == "iglo-cover")
        val albumId = requireNotNull(uri.encodedAuthority)
        requireSafeFileId(albumId)
        offline.playbackCover(albumId) ?: streaming.reachableEndpoint()?.client?.cover(albumId, size = 320)
    }

    private fun load(bytes: suspend () -> ByteArray?): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch(Dispatchers.IO) {
            try {
                val data = bytes() ?: throw IOException("The cover is unavailable.")
                val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
                    ?: throw IOException("The cover could not be decoded.")
                future.set(bitmap)
            } catch (error: CancellationException) {
                future.cancel(false)
                throw error
            } catch (_: LibraryError) {
                future.setException(IOException("The cover is unavailable."))
            } catch (error: IOException) {
                future.setException(error)
            } catch (_: IllegalArgumentException) {
                future.setException(IOException("Invalid cover URI."))
            }
        }
        job.invokeOnCompletion { if (job.isCancelled) future.cancel(false) }
        future.addListener({ if (future.isCancelled) job.cancel() }, Runnable::run)
        return future
    }
}
