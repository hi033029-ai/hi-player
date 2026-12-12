package com.example.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import com.example.player.VlcNativeLibraries
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.File

/**
 * Saves the sound of a video (or any audio file) as an MP3 in Music/HiOne.
 *
 * LibVLC does the work: it reads every format HiOne plays (AC3, DTS, Opus, FLAC and the rest)
 * and its built-in LAME encoder writes the MP3. With a file as the output VLC runs as fast as
 * the phone can decode, not at playback speed. Multichannel sound is mixed down to stereo.
 *
 * One conversion runs at a time. The MP3 is written to the app's cache first and copied into
 * the shared Music folder only when VLC finishes, so a cancelled or failed run leaves nothing
 * half-written behind.
 */
object Mp3Converter {
    sealed interface State {
        data object Idle : State
        data class Running(val title: String, val progress: Float) : State
        data class Done(val title: String, val savedTo: String) : State
        data class Failed(val title: String, val reason: String) : State
    }

    private const val TAG = "Mp3Converter"
    private const val BITRATE_KBPS = 192
    private const val FOLDER = "HiOne"

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val thread = HandlerThread("hione-mp3").apply { start() }
    private val worker = Handler(thread.looper)

    private var library: LibVLC? = null
    private var player: MediaPlayer? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var output: File? = null
    private var currentTitle = ""
    private var cancelled = false

    fun isRunning(): Boolean = _state.value is State.Running

    /** Starts converting [uri]. [title] is the file's display name; the MP3 gets the same name. */
    fun start(context: Context, uri: Uri, title: String) {
        if (isRunning()) return
        val app = context.applicationContext
        val baseName = title.substringBeforeLast('.', title).ifBlank { "audio" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)
        currentTitle = baseName
        cancelled = false
        _state.value = State.Running(baseName, 0f)
        worker.post { begin(app, uri, baseName) }
    }

    /** Stops the running conversion and removes its half-written file. */
    fun cancel() {
        if (!isRunning()) return
        cancelled = true
        worker.post {
            cleanUp(deleteOutput = true)
            _state.value = State.Idle
        }
    }

    /** Clears a finished or failed result once it has been shown. */
    fun dismiss() {
        if (!isRunning()) _state.value = State.Idle
    }

    private fun begin(app: Context, uri: Uri, baseName: String) {
        try {
            if (!VlcNativeLibraries.ensureLoaded()) {
                fail("This phone couldn't load the converter.")
                return
            }
            val dir = File(app.cacheDir, "mp3").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "convert.mp3")
            output = out
            val lib = LibVLC(app, arrayListOf("--no-video-title-show", "--no-stats", "--no-sub-autodetect-file"))
            library = lib
            val media = if (uri.scheme == "content") {
                val fd = app.contentResolver.openFileDescriptor(uri, "r")
                    ?: run { fail("HiOne can't read this file."); return }
                descriptor = fd
                Media(lib, fd.fileDescriptor)
            } else Media(lib, uri)
            // Quotes keep a path with spaces in one piece for VLC's option parser.
            val dst = out.absolutePath.replace("'", "")
            media.addOption(
                ":sout=#transcode{vcodec=none,scodec=none,acodec=mp3,ab=$BITRATE_KBPS,channels=2,samplerate=44100}" +
                    ":std{access=file,mux=raw,dst='$dst'}"
            )
            media.addOption(":no-sout-video")
            media.addOption(":no-sout-spu")
            media.addOption(":sout-keep")
            val mp = MediaPlayer(lib)
            player = mp
            mp.media = media
            media.release()
            mp.setEventListener { event -> worker.post { onEvent(app, event, baseName) } }
            mp.play()
        } catch (error: LinkageError) {
            Log.w(TAG, "Converter couldn't start", error)
            fail("This phone couldn't load the converter.")
        } catch (error: RuntimeException) {
            Log.w(TAG, "Converter couldn't start", error)
            fail("The MP3 couldn't be made from this file.")
        }
    }

    private fun onEvent(app: Context, event: MediaPlayer.Event, baseName: String) {
        if (cancelled || !isRunning()) return
        when (event.type) {
            MediaPlayer.Event.PositionChanged -> {
                val p = event.positionChanged.coerceIn(0f, 1f)
                _state.value = State.Running(baseName, p)
            }
            MediaPlayer.Event.EndReached -> finish(app, baseName)
            MediaPlayer.Event.EncounteredError -> fail("The MP3 couldn't be made from this file.")
        }
    }

    private fun finish(app: Context, baseName: String) {
        val out = output
        // Stop VLC first so the encoder flushes and closes the file.
        cleanUp(deleteOutput = false)
        if (out == null || !out.exists() || out.length() < 1024) {
            out?.delete()
            fail("This file has no sound HiOne could convert.")
            return
        }
        val saved = try { publish(app, out, baseName) } catch (error: Exception) {
            Log.w(TAG, "Couldn't save MP3", error)
            null
        } finally { out.delete() }
        _state.value = if (saved != null) State.Done(baseName, saved)
        else State.Failed(baseName, "The MP3 was made but couldn't be saved to your Music folder.")
    }

    /** Copies the finished MP3 into Music/HiOne and returns where it went, as people see it. */
    private fun publish(app: Context, file: File, baseName: String): String? {
        val name = "$baseName.mp3"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val target = resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return null
            try {
                resolver.openOutputStream(target)?.use { sink -> file.inputStream().use { it.copyTo(sink) } }
                    ?: throw IllegalStateException("No output stream")
                resolver.update(target, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            } catch (error: Exception) {
                resolver.delete(target, null, null)
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), FOLDER).apply { mkdirs() }
            var target = File(dir, name)
            var n = 1
            while (target.exists()) target = File(dir, "$baseName (${n++}).mp3")
            file.copyTo(target)
            MediaScannerConnection.scanFile(app, arrayOf(target.absolutePath), arrayOf("audio/mpeg"), null)
        }
        return "Music/$FOLDER/$name"
    }

    private fun fail(reason: String) {
        cleanUp(deleteOutput = true)
        _state.value = State.Failed(currentTitle, reason)
    }

    private fun cleanUp(deleteOutput: Boolean) {
        player?.let { mp ->
            runCatching { mp.setEventListener(null) }
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        library?.let { runCatching { it.release() } }
        library = null
        descriptor?.let { runCatching { it.close() } }
        descriptor = null
        if (deleteOutput) output?.delete()
        if (deleteOutput) output = null
    }
}
