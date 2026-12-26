package com.example.filemanager

import android.app.Activity
import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.BaseColumns
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.example.model.VideoItem
import com.example.player.PlaybackSmokeActivity
import com.example.viewmodel.MediaDeleteViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Properties

@RunWith(AndroidJUnit4::class)
class MediaDeleteDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync { block() }
    private fun waitFor(message: String, ready: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 15_000
        while (!ready() && SystemClock.elapsedRealtime() < until) Thread.sleep(50)
        assertTrue(message, ready())
    }

    @Test fun deletesOnlyTheConfirmedFile() {
        val root = File(app.cacheDir, "delete-test-${System.nanoTime()}").canonicalFile.apply { mkdirs() }
        lateinit var model: MediaDeleteViewModel
        main { model = MediaDeleteViewModel(app) }
        try {
            val movie = File(root, "one/film.mp4").apply { parentFile!!.mkdirs(); writeText("first") }
            val other = File(root, "two/film.mp4").apply { parentFile!!.mkdirs(); writeText("second") }
            var reported = emptyList<VideoItem>()
            main { model.deleteVideos(listOf(VideoItem(uri = Uri.fromFile(movie), title = "film", path = movie.path))) { reported = it } }
            waitFor("Delete did not finish") { model.progress.value == null && model.message.value != null }
            assertFalse(movie.exists())
            assertEquals("second", other.readText())
            assertEquals(listOf(movie.path), reported.map { it.path })
            // A folder is never deleted, even if a library entry names one.
            main {
                model.dismissMessage()
                model.deleteVideos(listOf(VideoItem(uri = Uri.EMPTY, title = "two", path = other.parent!!))) { reported = it }
            }
            waitFor("Refused delete did not finish") { model.progress.value == null && model.message.value != null }
            assertTrue(other.exists())
            assertTrue(reported.isEmpty())
        } finally {
            main { model.viewModelScope.cancel() }
            root.deleteRecursively()
        }
    }

    @Test fun putsFilesLeftInTheOldRecycleBinBack() {
        val root = File(app.cacheDir, "old-bin-test-${System.nanoTime()}").canonicalFile.apply { mkdirs() }
        try {
            val folder = File(root, "Movies").apply { mkdirs() }
            File(folder, "taken.mp4").writeText("newer")
            fun binned(bin: File, id: String, name: String, content: String) {
                val entry = File(bin, id).apply { mkdirs() }
                File(entry, "payload").writeText(content)
                File(entry, "metadata.properties").outputStream().use { out ->
                    Properties().apply { setProperty("originalPath", File(folder, name).path) }.store(out, null)
                }
            }
            val sharedBin = File(root, ".hi_player_recycle_bin").apply { mkdirs(); File(this, ".nomedia").createNewFile() }
            val oldPrivateBin = File(root, "app/recycle_bin")
            binned(sharedBin, "a", "film.mp4", "film")
            binned(sharedBin, "b", "taken.mp4", "older")
            binned(oldPrivateBin, "c", "song.mp3", "song")
            // An interrupted move left scraps, and its original never went anywhere.
            File(File(sharedBin, "d").apply { mkdirs() }, "copying").writeText("part")
            val restored = LeftoverRecycleBin(root, File(root, "app")).putBack()
            assertEquals(3, restored.size)
            assertEquals("film", File(folder, "film.mp4").readText())
            assertEquals("newer", File(folder, "taken.mp4").readText())
            assertEquals("older", File(folder, "taken (1).mp4").readText())
            assertEquals("song", File(folder, "song.mp3").readText())
            assertFalse(sharedBin.exists())
            assertFalse(oldPrivateBin.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @SdkSuppress(minSdkVersion = 30)
    @Test fun androidConfirmationCanKeepOrDeleteAUriOnlyVideo() {
        val name = "hi-delete-test-${System.nanoTime()}.mp4"
        val uri = requireNotNull(app.contentResolver.insert(
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/HiPlayerTests")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        lateinit var model: MediaDeleteViewModel
        main { model = MediaDeleteViewModel(app) }
        try {
            app.assets.open("grading_reference.mp4").use { input ->
                app.contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) }
            }
            app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            ActivityScenario.launch<PlaybackSmokeActivity>(Intent(app, PlaybackSmokeActivity::class.java)).use { scenario ->
                scenario.onActivity { host ->
                    val launcher = host.activityResultRegistry.register("delete-fixture", ActivityResultContracts.StartIntentSenderForResult()) {
                        model.finishConsent(it.resultCode == Activity.RESULT_OK)
                    }
                    model.viewModelScope.launch {
                        model.consentRequests.collect { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
                    }
                }
                val video = VideoItem(uri = uri, title = name)
                main { model.deleteVideos(listOf(video)) }
                answerAndroidPrompt(false) { "progress=${model.progress.value}, message=${model.message.value}" }
                waitFor("Refused delete remained busy") { model.progress.value == null }
                assertTrue(exists(uri))
                // Nobody can ask again while Android's prompt still covers the screen.
                waitFor("The refused prompt stayed on screen") { promptWindows().isEmpty() }
                main { model.deleteVideos(listOf(video)) }
                answerAndroidPrompt(true) { "progress=${model.progress.value}, message=${model.message.value}" }
                waitFor("Approved delete did not finish") { model.progress.value == null }
                assertFalse(exists(uri))
            }
        } finally {
            main { model.viewModelScope.cancel() }
            // Android 11 refuses to delete a video that is already gone.
            if (exists(uri)) app.contentResolver.delete(uri, Bundle())
        }
    }

    private fun exists(uri: Uri): Boolean = app.contentResolver.query(uri, arrayOf(BaseColumns._ID), null, null, null)
        ?.use { it.moveToFirst() } == true

    /** Every window counts: which one Android calls active can lag behind when one prompt follows another. */
    private fun promptWindows(): List<AccessibilityNodeInfo> = instrumentation.uiAutomation.windows.mapNotNull { it.root }
        .filter { it.packageName?.toString()?.contains("providers.media") == true }

    private fun answerAndroidPrompt(allow: Boolean, appState: () -> String) {
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        val id = if (allow) "android:id/button1" else "android:id/button2"
        val until = SystemClock.elapsedRealtime() + 12_000
        do {
            for (root in promptWindows()) {
                val button = root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isEnabled }
                if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
            Thread.sleep(100)
        } while (SystemClock.elapsedRealtime() < until)
        val shown = automation.windows.map { "${it.root?.packageName ?: it.title} (type ${it.type}, active=${it.isActive})" }
        throw AssertionError("Android media confirmation did not offer the expected action. On screen: $shown; ${appState()}")
    }
}
