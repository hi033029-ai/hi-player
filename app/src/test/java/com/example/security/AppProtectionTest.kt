package com.example.security

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.lyrics.LyricsRepository
import com.example.model.AudioItem
import com.example.privatevault.PrivateVault
import com.example.privatevault.PrivateVault.PinResult
import com.example.ui.components.HideFromScreenshots
import com.example.ui.screens.AppLockContent
import com.example.ui.screens.LockPrivateFolderOnLeave
import com.example.ui.screens.pinWaitText
import com.example.ui.theme.HiPlayerTheme
import java.io.File
import java.nio.file.Files
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class AppProtectionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val vaultPrefs get() = context.getSharedPreferences("hione_private_vault", Context.MODE_PRIVATE)
    private fun privateFile(name: String) = File(context.filesDir, "private_vault/some-id/$name").apply {
        parentFile!!.mkdirs()
        writeText("hidden")
    }
    private fun wrongPins(count: Int): PinResult {
        repeat(count - 1) { assertTrue(PrivateVault.checkPin(context, "0000") is PinResult.Wrong) }
        return PrivateVault.checkPin(context, "0000")
    }

    @Before @After fun startOver() {
        AppLock.setEnabled(context, false)
        AppLock.forgetForTest()
        PrivateVault.lock()
        vaultPrefs.edit().clear().commit()
        File(context.filesDir, "private_vault").deleteRecursively()
    }

    // ---- App lock

    @Test fun appLockIsOffUntilTurnedOn() {
        AppLock.start(context) { true }
        assertFalse(AppLock.enabled.value)
        assertFalse(AppLock.locked.value)
        AppLock.left()
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        AppLock.returned(context) { true }
        assertFalse(AppLock.locked.value)
    }

    @Test fun appLockAsksAtTheNextStartAndAfterTimeAway() {
        AppLock.setEnabled(context, true)
        assertFalse("Turning it on must not lock the user out of the page they are on", AppLock.locked.value)
        AppLock.forgetForTest()
        AppLock.start(context) { true }
        assertTrue(AppLock.locked.value)
        AppLock.unlock()

        AppLock.left()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        AppLock.returned(context) { true }
        assertFalse("A quick visit to a file picker doesn't ask again", AppLock.locked.value)

        AppLock.left()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        AppLock.returned(context) { true }
        assertTrue(AppLock.locked.value)
    }

    @Test fun phoneWithoutScreenLockNeverShutsTheUserOut() {
        AppLock.setEnabled(context, true)
        AppLock.forgetForTest()
        AppLock.start(context) { false }
        assertTrue(AppLock.enabled.value)
        assertFalse(AppLock.locked.value)
        AppLock.left()
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        AppLock.returned(context) { false }
        assertFalse(AppLock.locked.value)
    }

    @Test fun lockScreenOffersUnlock() {
        var asked = 0
        compose.setContent { HiPlayerTheme { AppLockContent(onUnlock = { asked++ }) } }
        compose.onNodeWithText("HiOne is locked").assertIsDisplayed()
        compose.onNodeWithTag("app_lock_unlock").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, asked) }
    }

    // ---- Private folder PIN

    @Test fun wrongPinsWaitLongerEachTime() {
        PrivateVault.setPin(context, "1234")
        PrivateVault.lock()
        assertEquals(PinResult.Locked(30), wrongPins(5))
        assertTrue("The right PIN has to wait too", PrivateVault.checkPin(context, "1234") is PinResult.Locked)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        assertEquals(PinResult.Locked(60), wrongPins(5))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        assertEquals(PinResult.Locked(300), wrongPins(5))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(301))
        assertFalse(PrivateVault.unlocked.value)
        assertEquals(PinResult.Ok, PrivateVault.checkPin(context, "1234"))
        assertTrue(PrivateVault.unlocked.value)
        PrivateVault.lock()
        assertEquals("The right PIN starts the waits over", PinResult.Locked(30), wrongPins(5))
    }

    @Test fun restartingThePhoneDoesNotSkipTheWait() {
        PrivateVault.setPin(context, "1234")
        PrivateVault.lock()
        assertEquals(PinResult.Locked(30), wrongPins(5))
        // After a restart the phone's uptime is lower than when the wait began.
        vaultPrefs.edit().putLong("pin_lock_start", SystemClock.elapsedRealtime() + 1_000_000L).commit()
        assertEquals(PinResult.Locked(30), PrivateVault.checkPin(context, "1234"))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        assertEquals(PinResult.Ok, PrivateVault.checkPin(context, "1234"))
    }

    @Test fun leavingThePrivateFolderLocksIt() {
        val folder = mutableStateOf(true)
        PrivateVault.unlockedBySystem()
        compose.setContent { if (folder.value) LockPrivateFolderOnLeave() }
        compose.runOnIdle { assertTrue(PrivateVault.unlocked.value); folder.value = false }
        compose.runOnIdle { assertFalse(PrivateVault.unlocked.value) }
    }

    @Test fun aPrivateVideoOpenedFromTheFolderStaysOpenUntilThePlayerIsLeft() {
        val folder = mutableStateOf(true)
        val player = mutableStateOf(false)
        PrivateVault.unlockedBySystem()
        compose.setContent {
            if (folder.value) LockPrivateFolderOnLeave(unless = { true })
            if (player.value) LockPrivateFolderOnLeave()
        }
        compose.runOnIdle { folder.value = false; player.value = true }
        compose.runOnIdle { assertTrue(PrivateVault.unlocked.value); player.value = false }
        compose.runOnIdle { assertFalse(PrivateVault.unlocked.value) }
    }

    @Test fun waitsReadNaturally() {
        assertEquals("1 second", pinWaitText(1))
        assertEquals("30 seconds", pinWaitText(30))
        assertEquals("1 minute", pinWaitText(60))
        assertEquals("5 minutes", pinWaitText(300))
        assertEquals("60 minutes", pinWaitText(3600))
    }

    // ---- Files handed over by other apps

    @Test fun otherAppsCannotOpenHiOnesOwnFiles() {
        val hidden = privateFile("video.mp4")
        val provider = "${context.packageName}.provider"
        val link = File(Files.createTempDirectory("shared").toFile(), "holiday.mp4")
        Files.createSymbolicLink(link.toPath(), hidden.toPath())
        listOf(
            Uri.fromFile(hidden),
            Uri.fromFile(File(hidden.parentFile, "../some-id/video.mp4")),
            Uri.fromFile(link),
            Uri.parse("file:///data/data/${context.packageName}/files/private_vault/some-id/video.mp4"),
            Uri.parse("content://$provider/app_files/private_vault/some-id/video.mp4"),
            Uri.parse("content://0@$provider/app_files/private_vault/some-id/video.mp4"),
            Uri.parse("content://$provider/app_files/Hi%20Browser/../private_vault/some-id/video.mp4"),
            Uri.parse("content://$provider/app_files/Hi%20Browser/%2E%2E/private_vault/some-id/video.mp4"),
        ).forEach { assertFalse("$it must be refused", IncomingFiles.mayOpen(context, it)) }
    }

    @Test fun ordinaryVideosFromOtherAppsStillOpen() {
        listOf(
            "file:///storage/emulated/0/Movies/holiday.mp4",
            "file:///storage/emulated/0/Android/data/${context.packageName}/files/Download/clip.mp4",
            "content://media/external/video/media/12",
            "content://com.whatsapp.provider.media/item/7",
            "content://${context.packageName}.provider/external_files/Download/clip.mp4",
            "content://${context.packageName}.provider/app_files/Hi%20Browser/clip.mp4",
            "https://example.com/clip.mp4",
        ).forEach { assertTrue("$it should open", IncomingFiles.mayOpen(context, Uri.parse(it))) }
    }

    // ---- What others are told about playback

    @Test fun onlyAndroidHeadsetsAndHiOneReachPlayback() {
        fun allowed(uid: Int, trusted: Boolean = false, browser: Boolean = false) =
            PlaybackVisitors.mayConnect(uid = uid, ownUid = 10_100, trustedByAndroid = trusted, isUnknownBrowserApp = browser)
        assertTrue("HiOne itself", allowed(10_100))
        assertTrue("System controls, cars and watches", allowed(1_000, trusted = true))
        assertTrue("Headset button", allowed(-1))
        assertFalse("Any other installed app", allowed(10_200))
        assertFalse("An app that can't be identified", allowed(-1, browser = true))
    }

    @Test fun privateFilesShowNoNameOrPictureOutsideHiOne() {
        listOf(true to "Private video", false to "Private song").forEach { (video, label) ->
            val shown = privateMediaMetadata(context, video).build()
            assertEquals(label, shown.title.toString())
            assertEquals(label, shown.displayTitle.toString())
            assertEquals("HiOne", shown.artist.toString())
            assertEquals("", shown.albumTitle.toString())
            assertNull(shown.artworkUri)
        }
    }

    @Test fun privateSongNamesAreNotSentToLyricsSites() = runBlocking {
        val hidden = privateFile("audio.mp3")
        assertTrue(PrivateVault.isPrivate(context, Uri.fromFile(hidden)))
        val result = LyricsRepository(context).find(
            AudioItem(uri = Uri.fromFile(hidden), title = "Secret song", artist = "Someone", path = hidden.absolutePath))
        assertNull(result.text)
        assertEquals("Lyrics for private songs aren't looked up online.", result.message)
        assertFalse(result.retryable)
    }

    @Test fun privateScreensStayOutOfScreenshotsUntilTheLastOneCloses() {
        val first = mutableStateOf(false)
        val second = mutableStateOf(false)
        compose.setContent {
            if (first.value) HideFromScreenshots()
            if (second.value) HideFromScreenshots()
        }
        fun hidden() = compose.runOnIdle {
            compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        }
        assertFalse(hidden())
        first.value = true; second.value = true
        assertTrue(hidden())
        first.value = false
        assertTrue(hidden())
        second.value = false
        assertFalse(hidden())
    }
}
