package com.example.ui.screens

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.content.res.Configuration
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.HiPlayerTheme
import com.example.viewmodel.LibraryNavMode
import com.example.viewmodel.LibraryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.StorageVolumeBuilder

/** The Home tab with two real folders: Camera holds videos 1 and 2, Trip holds video 3. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp")
class HomeFoldersSidewaysTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val camera = "/storage/emulated/0/DCIM/Camera"
    private val trip = "/storage/emulated/0/Movies/Trip"
    private lateinit var library: LibraryViewModel
    /** The window after the phone has been turned, or null for the one the test started with. */
    private val turned = mutableStateOf<Configuration?>(null)

    class PhoneMedia(private val files: List<String>) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val columns = projection ?: arrayOf("_id")
            val cursor = MatrixCursor(columns)
            if ("video" in uri.pathSegments) files.forEachIndexed { index, path ->
                val values = mapOf("_id" to index + 1L, "_display_name" to path.substringAfterLast('/'), "duration" to 60_000L,
                    "_size" to 4_096L, "width" to 1280, "height" to 720, "mime_type" to "video/mp4",
                    "date_added" to 1_000_000L, "date_modified" to 1_000_000L, "_data" to path)
                cursor.addRow(columns.map { values[it] })
            }
            return cursor
        }
        override fun getType(uri: Uri) = "video/mp4"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Before fun phoneWithTwoFolders() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        shadowOf(app.getSystemService(android.os.storage.StorageManager::class.java)).addStorageVolume(
            StorageVolumeBuilder("emulated", java.io.File("/storage/emulated/0"), "Internal storage",
                android.os.Process.myUserHandle(), android.os.Environment.MEDIA_MOUNTED)
                .setIsPrimary(true).setIsEmulated(true).build())
        // Asking about all-files access looks at the first storage folder, so there has to be one.
        ShadowEnvironment.addExternalDir("emulated")
        val media = PhoneMedia(listOf("$camera/Beach.mp4", "$camera/Birthday.mp4", "$trip/Lake.mp4"))
        media.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", media)
        // The hand that shows how to swipe is not part of this test.
        app.getSharedPreferences("first_use_tips", Context.MODE_PRIVATE).edit().putBoolean("library_swipe_tabs_v2", true).commit()
        library = LibraryViewModel(app)
        compose.setContent {
            CompositionLocalProvider(LocalConfiguration provides (turned.value ?: LocalConfiguration.current)) {
                HiPlayerTheme { HomeScreen(library, {}, {}, {}) }
            }
        }
    }

    /** Where a video's row is on the page in view; the pages beside it hold rows of their own. */
    private fun place(video: Int): Rect? = compose.onAllNodesWithTag("video_card_$video").fetchSemanticsNodes()
        .map { it.boundsInRoot }.firstOrNull { it.width > 0f && it.height > 0f }
    private fun waitForVideos(vararg videos: Int) =
        compose.waitUntil(15_000) { (1..3).filter { place(it) != null } == videos.toList() }
    private fun tapVideo(video: Int) {
        val rows = compose.onAllNodesWithTag("video_card_$video")
        rows[rows.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f }].performClick()
    }
    private fun folder(path: String) = compose.onNodeWithTag("folder_pane_dir:$path")
    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    private fun backIsUsedHere() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() }

    @Test fun theFirstFolderIsOpenAndAnotherOpensBesideTheListUntilBack() {
        waitForVideos(1, 2)
        val backAtTheStart = backIsUsedHere()
        val folders = compose.onNodeWithTag("folder_pane").fetchSemanticsNode().boundsInRoot
        assertTrue("the videos are not right of the folders", (1..2).all { place(it)!!.left >= folders.right })
        folder(camera).assertIsSelected()
        compose.onNodeWithTag("video_category_row").assertDoesNotExist()

        folder(trip).performClick().assertIsSelected()
        waitForVideos(3)
        folder(camera).assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithTag("search_video_card").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to Folders").assertDoesNotExist()

        back()
        waitForVideos(1, 2)
        folder(camera).assertIsSelected().performClick()
        waitForVideos(1, 2)
        assertEquals("Back would do nothing at the first folder", backAtTheStart, backIsUsedHere())
    }

    @Test fun theSearchBoxStaysWhereItIsWhileEitherSideIsSwiped() {
        waitForVideos(1, 2)
        fun search() = compose.onNodeWithTag("search_video_card").fetchSemanticsNode().boundsInRoot
        val before = search()
        val folders = compose.onNodeWithTag("folder_pane").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("folder_pane").performTouchInput { swipeUp() }
        assertEquals(before, search())
        compose.onNodeWithTag("video_library_pager").performTouchInput { swipeUp() }
        assertEquals(before, search())
        assertEquals(folders, compose.onNodeWithTag("folder_pane").fetchSemanticsNode().boundsInRoot)
    }

    @Test @Config(qualifiers = "w393dp-h800dp") fun theTabThatWasOpenComesBackWhenThePhoneIsUprightAgain() {
        compose.onNodeWithTag("video_category_ALL_VIDEOS").performClick()
        waitForVideos(1, 2, 3)
        compose.runOnIdle {
            turned.value = Configuration(compose.activity.resources.configuration).apply { screenWidthDp = 800; screenHeightDp = 393 }
        }
        waitForVideos(1, 2)
        folder(camera).assertIsSelected()
        compose.onNodeWithTag("video_category_ALL_VIDEOS").assertDoesNotExist()
        compose.runOnIdle { turned.value = null }
        waitForVideos(1, 2, 3)
        compose.onNodeWithTag("video_category_ALL_VIDEOS").assertIsDisplayed()
        compose.runOnIdle { assertEquals(LibraryNavMode.ALL_VIDEOS, library.navMode.value) }
    }

    @Test fun aTickedFolderCanLoseOneOfItsVideos() {
        waitForVideos(1, 2)
        folder(camera).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("2 selected").assertIsDisplayed()
        folder(camera).assertIsSelected()
        folder(trip).assertIsNotSelected()
        tapVideo(2)
        compose.onNodeWithContentDescription("1 selected").assertIsDisplayed()
        folder(camera).assertIsNotSelected()
        folder(trip).performClick()
        compose.onNodeWithContentDescription("2 selected").assertIsDisplayed()
        assertEquals("ticking a folder does not open it", null, library.selectedFolder.value)
        back()
        compose.onNodeWithTag("search_video_card").assertIsDisplayed()
        folder(trip).assertIsNotSelected()
        folder(camera).assertIsSelected()
    }

    @Test fun aSearchLooksInEveryFolderUntilOneIsTapped() {
        waitForVideos(1, 2)
        folder(trip).performClick()
        waitForVideos(3)
        compose.onNodeWithTag("search_video_card").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Beach")
        waitForVideos(1)
        listOf(camera, trip).forEach { folder(it).assertIsDisplayed().assertIsNotSelected() }
        compose.onNode(hasSetTextAction()).performTextClearance()
        waitForVideos(1, 2)
        compose.onNode(hasSetTextAction()).performTextInput("Beach")
        waitForVideos(1)
        folder(trip).performClick()
        waitForVideos(3)
        folder(trip).assertIsSelected()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle { assertEquals("", library.searchQuery.value) }
    }

    @Test @Config(qualifiers = "w393dp-h800dp") fun uprightAFolderIsStillAPageOfItsOwn() {
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("folder_item_Trip").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("folder_pane").assertDoesNotExist()
        compose.onNodeWithTag("folder_item_Trip").performClick()
        waitForVideos(3)
        assertNotNull(compose.onNodeWithContentDescription("Back to Folders").fetchSemanticsNode())
        compose.onNodeWithTag("search_video_card").assertDoesNotExist()
        back()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("folder_item_Camera").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("search_video_card").assertIsDisplayed()
    }
}
