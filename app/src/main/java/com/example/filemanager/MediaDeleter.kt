package com.example.filemanager

import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Permanently deletes video and audio files: directly where HiOne is allowed to, and
 * otherwise through Android, which asks the person to confirm.
 */
internal class MediaDeleter(private val context: Context) {
    private val resolver = context.contentResolver
    private val prompts = Channel<PendingIntent>(Channel.BUFFERED)
    /** Android confirmations the activity has to show. */
    val requests = prompts.receiveAsFlow()
    @Volatile private var reply: CompletableDeferred<Boolean>? = null

    val awaitingConsent: Boolean get() = reply != null

    fun finishPrompt(approved: Boolean) { reply?.complete(approved) }

    /** True when the file at [path] was removed without needing Android's confirmation. */
    fun deleteFile(path: String): Boolean = path.startsWith('/') && runCatching {
        // Only ever a real file: never a folder or a link to something else.
        OsConstants.S_ISREG(Os.lstat(path).st_mode) && File(path).delete()
    }.getOrDefault(false)

    /** The media library's own row for one video or song, or null when there is none. */
    fun find(path: String, uri: Uri): Uri? = runCatching { findRow(path, uri) }.getOrNull()

    private fun findRow(path: String, uri: Uri): Uri? {
        val media = when {
            uri.authority == MediaStore.AUTHORITY -> uri
            uri.scheme == "content" && Build.VERSION.SDK_INT >= 29 ->
                runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
            else -> null
        }
        val specific = media?.let {
            val segments = it.pathSegments
            val oneItem = (segments.size == 4 && segments[2] == "media" && segments[1] in setOf("images", "audio", "video")) ||
                (segments.size == 3 && segments[1] in setOf("file", "downloads"))
            val id = segments.lastOrNull()?.toLongOrNull()
            if (oneItem && id != null) ContentUris.withAppendedId(MediaStore.Files.getContentUri(segments.first()), id) else null
        }
        // A missing path must never turn into a request for a whole collection.
        if (specific == null && !path.startsWith('/')) return null
        val columns = mutableListOf(BaseColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DATA)
        if (Build.VERSION.SDK_INT >= 29) columns += MediaStore.MediaColumns.VOLUME_NAME
        val selection = if (specific == null) "${MediaStore.MediaColumns.DATA} = ?" else null
        val args = if (specific == null) arrayOf(path) else null
        return resolver.query(specific ?: MediaStore.Files.getContentUri("external"), columns.toTypedArray(), selection, args, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val found = cursor.getString(2).orEmpty()
            if (path.isNotBlank() && found.isNotBlank() && found != path) return@use null
            val volume = (if (Build.VERSION.SDK_INT >= 29) cursor.getString(3) else null) ?: "external"
            val collection = when (cursor.getInt(1)) {
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri(volume)
                MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.getContentUri(volume)
                else -> return@use null
            }
            ContentUris.withAppendedId(collection, cursor.getLong(0))
        }
    }

    /**
     * Deletes [uris] with Android's confirmation, reporting each part that is really gone.
     * Returns false when the person said no.
     */
    suspend fun deleteWithConsent(uris: List<Uri>, deleted: (List<Uri>) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT >= 30) {
            for (batch in uris.chunked(2000)) {
                if (!ask(MediaStore.createDeleteRequest(resolver, batch))) return false
                deleted(batch)
            }
            return true
        }
        for (uri in uris) {
            try {
                if (resolver.delete(uri, null, null) > 0) deleted(listOf(uri))
            } catch (error: SecurityException) {
                // Android 10 asks about one file at a time.
                if (Build.VERSION.SDK_INT < 29 || error !is RecoverableSecurityException) continue
                if (!ask(error.userAction.actionIntent)) return false
                if (resolver.delete(uri, null, null) > 0) deleted(listOf(uri))
            }
        }
        return true
    }

    private suspend fun ask(intent: PendingIntent): Boolean {
        val decision = CompletableDeferred<Boolean>()
        reply = decision
        return try {
            prompts.send(intent)
            decision.await()
        } finally {
            reply = null
        }
    }

    /** Lets Android's media library notice files that were changed directly. */
    suspend fun scan(paths: List<String>) {
        if (paths.isEmpty()) return
        withTimeoutOrNull(3_000) {
            suspendCancellableCoroutine<Unit> { done ->
                val left = AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                    if (left.decrementAndGet() == 0 && done.isActive) done.resume(Unit)
                }
            }
        }
    }
}
