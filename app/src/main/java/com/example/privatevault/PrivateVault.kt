package com.example.privatevault

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.example.model.AudioItem
import com.example.model.VideoItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Premium private folder. Videos and songs are moved into HiOne's own app storage, where
 * the gallery, other apps and Android's media list can't see them, and are
 * shown only after the user unlocks with their HiOne PIN or fingerprint.
 *
 * Moves run in this object's own scope so leaving the screen never stops a
 * copy halfway. The original file is removed only after the copy is complete.
 */
object PrivateVault {
    data class Entry(
        val id: String,
        val name: String,
        val originalPath: String,
        val mimeType: String,
        val sizeBytes: Long,
        val addedAt: Long,
        val file: File,
    )

    sealed interface Work {
        data class Moving(val name: String, val done: Long, val total: Long) : Work
        data class Restoring(val name: String, val done: Long, val total: Long) : Work
    }

    private const val PREFS = "hione_private_vault"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_FAILS = "pin_fails"
    private const val KEY_LOCK_START = "pin_lock_start"
    private const val KEY_LOCK_MS = "pin_lock_ms"
    private const val KEY_LOCK_ROUNDS = "pin_lock_rounds"
    /** Every five wrong PINs, the wait before the next try grows. */
    private val LOCK_WAITS_MS = longArrayOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)
    private const val DIR = "private_vault"
    private const val META = "meta.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _work = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = _work.asStateFlow()
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Unlocked state lives only in memory, and MainActivity locks again whenever HiOne is left. */
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()
    fun lock() { _unlocked.value = false }

    fun clearMessage() { _message.value = null }

    /**
     * Without all-files access, Android 11+ removes a gallery file only after its own
     * "Allow HiOne to delete?" prompt. MainActivity shows these prompts and answers with
     * [finishDeleteRequest].
     */
    private val deletePrompts = Channel<PendingIntent>(Channel.BUFFERED)
    val deleteRequests = deletePrompts.receiveAsFlow()
    @Volatile private var deleteReply: CompletableDeferred<Boolean>? = null
    fun finishDeleteRequest(approved: Boolean) { deleteReply?.complete(approved) }

    private fun root(context: Context) = File(context.applicationContext.filesDir, DIR)

    fun isPrivate(context: Context, uri: Uri): Boolean {
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        val base = root(context)
        // Up to Android 10 the app's folder is a link, so both sides must be followed to the real place.
        return path.startsWith(base.absolutePath + File.separator) || runCatching {
            File(path).canonicalPath.startsWith(base.canonicalPath + File.separator)
        }.getOrDefault(false)
    }

    // ---- PIN ----

    fun hasPin(context: Context): Boolean = prefs(context).contains(KEY_HASH)

    fun setPin(context: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(context).edit()
            .putString(KEY_SALT, salt.toHex())
            .putString(KEY_HASH, hash(pin, salt).toHex())
            .clearFailedTries()
            .apply()
        _unlocked.value = true
    }

    sealed interface PinResult {
        data object Ok : PinResult
        data class Wrong(val triesLeft: Int) : PinResult
        data class Locked(val seconds: Long) : PinResult
    }

    fun checkPin(context: Context, pin: String): PinResult {
        val p = prefs(context)
        val waitLeft = lockTimeLeft(p)
        if (waitLeft > 0) return PinResult.Locked((waitLeft + 999) / 1000)
        val salt = p.getString(KEY_SALT, null)?.fromHex() ?: return PinResult.Wrong(0)
        val expected = p.getString(KEY_HASH, null)?.fromHex() ?: return PinResult.Wrong(0)
        if (MessageDigest.isEqual(expected, hash(pin, salt))) {
            p.edit().clearFailedTries().apply()
            _unlocked.value = true
            return PinResult.Ok
        }
        val fails = p.getInt(KEY_FAILS, 0) + 1
        return if (fails >= 5) {
            val round = p.getInt(KEY_LOCK_ROUNDS, 0)
            val wait = LOCK_WAITS_MS[round.coerceIn(LOCK_WAITS_MS.indices)]
            p.edit().putInt(KEY_FAILS, 0).putInt(KEY_LOCK_ROUNDS, round + 1)
                .putLong(KEY_LOCK_START, SystemClock.elapsedRealtime()).putLong(KEY_LOCK_MS, wait).apply()
            PinResult.Locked(wait / 1000)
        } else {
            p.edit().putInt(KEY_FAILS, fails).apply()
            PinResult.Wrong(5 - fails)
        }
    }

    private fun SharedPreferences.Editor.clearFailedTries() =
        putInt(KEY_FAILS, 0).putInt(KEY_LOCK_ROUNDS, 0).remove(KEY_LOCK_START).remove(KEY_LOCK_MS)

    /** Counted from the phone's uptime: changing the date or time can't shorten the wait. */
    private fun lockTimeLeft(p: SharedPreferences): Long {
        val wait = p.getLong(KEY_LOCK_MS, 0L)
        if (wait <= 0L) return 0L
        val now = SystemClock.elapsedRealtime()
        var start = p.getLong(KEY_LOCK_START, 0L)
        if (now < start) {
            // The phone was restarted, so its uptime began again. The wait does too.
            start = now
            p.edit().putLong(KEY_LOCK_START, now).apply()
        }
        return (start + wait - now).coerceAtLeast(0L)
    }

    /** Fingerprint or the phone's own screen lock passed. */
    fun unlockedBySystem() { _unlocked.value = true }

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.fromHex(): ByteArray? = runCatching {
        ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }.getOrNull()

    // ---- Files ----

    fun refresh(context: Context) {
        scope.launch { _entries.value = readEntries(context) }
    }

    private fun readEntries(context: Context): List<Entry> {
        val dirs = root(context).listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            runCatching {
                val meta = JSONObject(File(dir, META).readText())
                val file = File(dir, meta.getString("file"))
                if (!file.isFile) return@runCatching null
                Entry(
                    id = dir.name,
                    name = meta.getString("name"),
                    originalPath = meta.optString("originalPath"),
                    mimeType = meta.optString("mimeType", "video/*"),
                    sizeBytes = file.length(),
                    addedAt = meta.optLong("addedAt"),
                    file = file,
                )
            }.getOrNull()
        }.sortedByDescending { it.addedAt }
    }

    fun isAudio(entry: Entry): Boolean = entry.mimeType.startsWith("audio/")

    fun asAudioItem(entry: Entry): AudioItem = AudioItem(
        id = entry.addedAt,
        uri = Uri.fromFile(entry.file),
        title = entry.name.substringBeforeLast('.', entry.name),
        artist = "Private folder",
        album = "Private folder",
        sizeBytes = entry.sizeBytes,
        path = entry.file.absolutePath,
        mimeType = entry.mimeType,
        dateAdded = entry.addedAt / 1000,
    )

    fun asVideoItem(entry: Entry): VideoItem = VideoItem(
        id = entry.addedAt,
        uri = Uri.fromFile(entry.file),
        title = entry.name,
        sizeBytes = entry.sizeBytes,
        mimeType = entry.mimeType,
        dateAdded = entry.addedAt / 1000,
        folderName = "Private folder",
        path = entry.file.absolutePath,
    )

    /** A file to hide: where it is on the phone and what kind of file it is. */
    private data class Source(val path: String, val mimeType: String)

    /** Moves the songs into the private folder; [onDone] runs on the IO thread with how many moved. */
    fun addAudio(context: Context, tracks: Collection<AudioItem>, onDone: (Int) -> Unit = {}) =
        addSources(context, tracks.map { Source(it.path, it.mimeType.takeIf { m -> m.startsWith("audio/") } ?: "audio/*") }, "song", onDone)

    /** Moves the videos into the private folder; [onDone] runs on the IO thread with how many moved. */
    fun add(context: Context, videos: Collection<VideoItem>, onDone: (Int) -> Unit = {}) =
        addSources(context, videos.map { Source(it.path, it.mimeType) }, "video", onDone)

    private fun addSources(context: Context, sources: List<Source>, noun: String, onDone: (Int) -> Unit) {
        if (_work.value != null) { _message.value = "Please wait for the current move to finish."; return }
        val app = context.applicationContext
        scope.launch {
            var moved = 0
            var needsAccess = false
            var failed = 0
            var declined = false
            var spaceNeeded = 0L
            try {
                val askAndroid = mutableListOf<MoveResult.AskAndroid>()
                sources.forEach { source ->
                    when (val result = moveIn(app, source)) {
                        MoveResult.Moved -> moved++
                        MoveResult.NeedsAccess -> needsAccess = true
                        is MoveResult.Failed -> { failed++; spaceNeeded = maxOf(spaceNeeded, result.noSpaceNeeded) }
                        is MoveResult.AskAndroid -> askAndroid += result
                    }
                }
                if (askAndroid.isNotEmpty()) {
                    val approved = askAndroidToDelete(app, askAndroid.map { it.mediaUri })
                    askAndroid.forEach { pending ->
                        if (approved && !File(pending.path).exists()) {
                            moved++
                            MediaScannerConnection.scanFile(app, arrayOf(pending.path), null, null)
                        } else {
                            // The original stays, so drop the copy and nothing is doubled.
                            pending.copyDir.deleteRecursively()
                            if (approved) failed++ else declined = true
                        }
                    }
                }
            } finally {
                _work.value = null
                _entries.value = readEntries(app)
            }
            val plural = if (moved == 1) "" else "s"
            _message.value = when {
                moved == 0 && declined -> "Nothing was moved. Android needs your OK to take the $noun out of your gallery."
                needsAccess && moved == 0 -> "HiOne needs permission to manage files to move this $noun. You can allow it in Android settings."
                moved == 0 && spaceNeeded > 0 -> "Not enough free space. Moving this $noun needs about ${android.text.format.Formatter.formatShortFileSize(app, spaceNeeded)} free on your phone."
                moved == 0 -> "Couldn't move this $noun. Please try again."
                needsAccess || failed > 0 || declined -> "Moved $moved $noun$plural. Some couldn't be moved."
                else -> "Moved $moved $noun$plural to your private folder."
            }
            onDone(moved)
        }
    }

    /** Shows Android's delete prompt for the originals; true only when the user allows it. */
    private suspend fun askAndroidToDelete(context: Context, uris: List<Uri>): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val request = runCatching { MediaStore.createDeleteRequest(context.contentResolver, uris) }.getOrNull() ?: return false
        val decision = CompletableDeferred<Boolean>()
        deleteReply = decision
        return try {
            deletePrompts.send(request)
            withTimeoutOrNull(3 * 60_000L) { decision.await() } ?: false
        } finally {
            deleteReply = null
        }
    }

    /** The MediaStore row of a file on the phone, so Android can be asked to delete it. */
    private fun mediaUriFor(context: Context, path: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.VOLUME_NAME,
            MediaStore.Files.FileColumns.MEDIA_TYPE)
        return runCatching {
            context.contentResolver.query(collection, projection, "${MediaStore.MediaColumns.DATA} = ?", arrayOf(path), null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val volume = c.getString(1) ?: return@use null
                val base = when (c.getInt(2)) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri(volume)
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.getContentUri(volume)
                    else -> return@use null
                }
                ContentUris.withAppendedId(base, c.getLong(0))
            }
        }.getOrNull()
    }

    private sealed interface MoveResult {
        data object Moved : MoveResult
        data object NeedsAccess : MoveResult
        /** [noSpaceNeeded] is set when the phone hasn't got room for the copy. */
        data class Failed(val noSpaceNeeded: Long = 0L) : MoveResult
        /** Copied; the original goes once Android's delete prompt is allowed. */
        data class AskAndroid(val copyDir: File, val mediaUri: Uri, val path: String) : MoveResult
    }

    private fun moveIn(context: Context, video: Source): MoveResult {
        val source = video.path.takeIf { it.startsWith("/") }?.let(::File)?.takeIf { it.isFile }
            ?: return MoveResult.Failed()
        if (source.canonicalPath.startsWith(root(context).canonicalPath)) return MoveResult.Failed()
        val canDeleteDirectly = source.canWrite()
        val mediaUri = if (canDeleteDirectly) null else mediaUriFor(context, source.absolutePath)
        if (!canDeleteDirectly && mediaUri == null) return MoveResult.NeedsAccess
        val total = source.length()
        val base = root(context)
        // The folder must exist first: Android reports 0 bytes free for a folder that doesn't.
        if (!base.isDirectory && !base.mkdirs()) return MoveResult.Failed()
        val needed = total + 64L * 1024 * 1024
        if (base.usableSpace < needed) return MoveResult.Failed(noSpaceNeeded = needed)
        val id = UUID.randomUUID().toString()
        val dir = File(base, id)
        if (!dir.mkdirs()) return MoveResult.Failed()
        val ext = source.extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val target = File(dir, (if (video.mimeType.startsWith("audio/")) "audio" else "video") + ext)
        val ok = try {
            JSONObject()
                .put("name", source.name)
                .put("file", target.name)
                .put("originalPath", source.absolutePath)
                .put("mimeType", video.mimeType)
                .put("addedAt", System.currentTimeMillis())
                .let { File(dir, META).writeText(it.toString()) }
            val input = if (source.canRead()) source.inputStream()
                else mediaUri?.let { context.contentResolver.openInputStream(it) } ?: error("unreadable")
            input.use { copy(it, target, total) { done -> _work.value = Work.Moving(source.name, done, total) } }
            target.length() == total
        } catch (_: Exception) { false }
        if (!ok) { dir.deleteRecursively(); return MoveResult.Failed() }
        if (mediaUri != null) return MoveResult.AskAndroid(dir, mediaUri, source.absolutePath)
        if (!source.delete()) {
            // The copy is complete but the original stays; remove the copy so nothing is doubled.
            dir.deleteRecursively()
            return MoveResult.NeedsAccess
        }
        MediaScannerConnection.scanFile(context, arrayOf(source.absolutePath), null, null)
        return MoveResult.Moved
    }

    fun restore(context: Context, entry: Entry) {
        if (_work.value != null) { _message.value = "Please wait for the current move to finish."; return }
        val app = context.applicationContext
        scope.launch {
            val ok = try { moveOut(app, entry) } catch (_: Exception) { false } finally { _work.value = null }
            _entries.value = readEntries(app)
            val kind = if (isAudio(entry)) "music" else "videos"
            _message.value = if (ok) "Put back in your $kind." else "Couldn't put this file back. Check free space and try again."
        }
    }

    private fun moveOut(context: Context, entry: Entry): Boolean {
        val total = entry.file.length()
        val progress: (Long) -> Unit = { done -> _work.value = Work.Restoring(entry.name, done, total) }
        val original = File(entry.originalPath)
        val fileTarget = when {
            original.parentFile?.canWrite() == true && !original.exists() -> original
            else -> {
                val movies = File(Environment.getExternalStoragePublicDirectory(
                    if (isAudio(entry)) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES), "HiOne")
                if ((movies.isDirectory || movies.mkdirs()) && movies.canWrite()) uniqueFile(movies, entry.name) else null
            }
        }
        if (fileTarget != null) {
            val ok = runCatching {
                entry.file.inputStream().use { copy(it, fileTarget, total, progress) }
                fileTarget.length() == total
            }.getOrDefault(false)
            if (ok) {
                File(context.filesDir, "$DIR/${entry.id}").deleteRecursively()
                MediaScannerConnection.scanFile(context, arrayOf(fileTarget.absolutePath), null, null)
                return true
            }
            fileTarget.delete()
        }
        // Without file access, Android 10+ still lets HiOne add a video to Movies/HiOne.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val audio = isAudio(entry)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, entry.name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (audio) entry.mimeType.takeIf { it != "audio/*" } ?: "audio/mpeg"
                else entry.mimeType.takeIf { it.startsWith("video/") && it != "video/*" } ?: "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/HiOne")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values) ?: return false
        val ok = runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                entry.file.inputStream().use { input -> copyStream(input, out, progress) }
            } != null
        }.getOrDefault(false)
        if (!ok) { resolver.delete(uri, null, null); return false }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        File(context.filesDir, "$DIR/${entry.id}").deleteRecursively()
        return true
    }

    /** Deletes the video for good. */
    fun deleteForever(context: Context, entry: Entry) {
        val app = context.applicationContext
        scope.launch {
            File(app.filesDir, "$DIR/${entry.id}").deleteRecursively()
            _entries.value = readEntries(app)
            _message.value = "Deleted."
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        var n = 1
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
        while (candidate.exists()) candidate = File(dir, "$stem ($n)$ext").also { n++ }
        return candidate
    }

    private fun copy(input: InputStream, target: File, total: Long, onProgress: (Long) -> Unit) {
        target.outputStream().use { out -> copyStream(input, out, onProgress) }
        if (total >= 0) onProgress(total)
    }

    private fun copyStream(input: InputStream, out: java.io.OutputStream, onProgress: (Long) -> Unit) {
        val buffer = ByteArray(1 shl 20)
        var done = 0L
        var lastReport = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            done += read
            if (done - lastReport >= 8L * 1024 * 1024) { onProgress(done); lastReport = done }
        }
        out.flush()
        if (out is java.io.FileOutputStream) runCatching { out.fd.sync() }
    }
}
