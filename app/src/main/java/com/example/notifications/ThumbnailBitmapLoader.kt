package com.example.notifications

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

/**
 * Picture for the playback notification. A song's own cover or a video's frame is read from the
 * file on the phone; web pictures and embedded covers fall back to Media3's normal loader.
 */
@OptIn(UnstableApi::class)
class ThumbnailBitmapLoader(context: Context) : BitmapLoader {
    private val app = context.applicationContext
    private val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    private val fallback = DataSourceBitmapLoader(app)

    override fun supportsMimeType(mimeType: String): Boolean = fallback.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = fallback.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT && uri.scheme != ContentResolver.SCHEME_FILE) {
            return fallback.loadBitmap(uri)
        }
        return executor.submit<Bitmap> {
            fromFile(uri) ?: throw IllegalStateException("No picture")
        }
    }

    private fun fromFile(uri: Uri): Bitmap? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { app.contentResolver.loadThumbnail(uri, Size(512, 512), null) }.getOrNull()?.let { return it }
        }
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == ContentResolver.SCHEME_FILE) retriever.setDataSource(uri.path) else retriever.setDataSource(app, uri)
            retriever.embeddedPicture?.let { bytes ->
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } ?: retriever.getFrameAtTime(10_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?.let { frame -> scaleDown(frame) }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleDown(frame: Bitmap): Bitmap {
        val longest = maxOf(frame.width, frame.height)
        if (longest <= 512) return frame
        val scale = 512f / longest
        return Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
    }
}
