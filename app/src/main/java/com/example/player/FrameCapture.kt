package com.example.player

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume

/**
 * Saves the frame on screen as a picture in Pictures/HiOne. It copies the pixels of the
 * video surface itself, so the saved picture matches what is shown (HDR mode included).
 * When the surface can't be copied, it decodes the same moment from the file instead.
 */
object FrameCapture {
    sealed interface Result {
        data class Saved(val uri: Uri) : Result
        /** Android 9 and older need the storage permission to save into Pictures. */
        data object NeedsStoragePermission : Result
        data object Failed : Result
    }

    suspend fun capture(activity: Activity, videoUri: Uri?, positionMs: Long, title: String?): Result {
        val bitmap = copySurface(activity)
            ?: videoUri?.let { decodeFromFile(activity, it, positionMs) }
            ?: return Result.Failed
        return try {
            save(activity.applicationContext, bitmap, fileName(title, positionMs))
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun copySurface(activity: Activity): Bitmap? {
        val surface = largestVisibleSurface(activity.window.decorView) ?: return null
        val width = surface.width
        val height = surface.height
        if (width <= 0 || height <= 0 || !surface.holder.surface.isValid) return null
        val bitmap = runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val ok = suspendCancellableCoroutine { cont ->
            try {
                PixelCopy.request(surface, bitmap, { result ->
                    if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                if (cont.isActive) cont.resume(false)
            }
        }
        if (!ok) { bitmap.recycle(); return null }
        return bitmap
    }

    private fun largestVisibleSurface(root: View): SurfaceView? {
        var best: SurfaceView? = null
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is SurfaceView && view.width * view.height > (best?.let { it.width * it.height } ?: 0)) best = view
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        visit(root)
        return best
    }

    private suspend fun decodeFromFile(context: Context, uri: Uri, positionMs: Long): Bitmap? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.getFrameAtTime(positionMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            } catch (_: RuntimeException) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    private fun fileName(title: String?, positionMs: Long): String {
        val base = title.orEmpty().substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(60)
            .ifEmpty { "HiOne" }
        val seconds = positionMs / 1000
        val stamp = "%02d-%02d-%02d".format(seconds / 3600, (seconds / 60) % 60, seconds % 60)
        return "${base}_${stamp}_${System.currentTimeMillis() % 100000}.jpg"
    }

    private suspend fun save(context: Context, bitmap: Bitmap, name: String): Result = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/HiOne")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext Result.Failed
            val written = runCatching {
                resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) } == true
            }.getOrDefault(false)
            if (!written) {
                resolver.delete(uri, null, null)
                return@withContext Result.Failed
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            Result.Saved(uri)
        } else {
            val granted = context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return@withContext Result.NeedsStoragePermission
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "HiOne")
            if (!dir.exists() && !dir.mkdirs()) return@withContext Result.Failed
            val file = File(dir, name)
            val written = runCatching {
                FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            }.getOrDefault(false)
            if (!written) { file.delete(); return@withContext Result.Failed }
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null)
            Result.Saved(Uri.fromFile(file))
        }
    }
}
