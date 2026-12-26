package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.theme.HiPlayerTheme
import com.example.viewmodel.LibraryNavMode
import com.example.viewmodel.LibraryViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class VideoLibraryHeaderControlsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun categoriesAndActionsAreAvailableWithNoVideos() {
        val selected = mutableStateOf(LibraryNavMode.FOLDERS)
        compose.setContent { HiPlayerTheme {
            VideoLibraryHeaderControls(
                modes = LibraryNavMode.videoTabs,
                selected = selected.value, folderCount = 0, videoCount = 0, favoriteCount = 0,
                query = "", onQueryChange = {}, viewMode = LibraryViewMode.LAYER_LIST,
                onToggleView = {}, onSort = {}, onSelect = { selected.value = it },
            )
        } }
        compose.onNodeWithTag("video_library_stable_controls").assertIsDisplayed()
        compose.onNodeWithTag("video_category_RECENT").assertDoesNotExist()
        compose.onNodeWithTag("video_category_TREE_FOLDERS").assertDoesNotExist()
        compose.onNodeWithTag("video_category_FOLDERS").assertExists()
        compose.onNodeWithTag("video_category_ALL_VIDEOS").performClick()
        compose.runOnIdle { assertEquals(LibraryNavMode.ALL_VIDEOS, selected.value) }
        compose.onNodeWithTag("view_mode_toggle").assertIsDisplayed()
        compose.onNodeWithTag("sort_by_button").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w800dp-h360dp")
    fun sidewaysTheSearchBoxStandsBesideTheTabsUntilSomethingIsTyped() {
        val query = mutableStateOf("")
        compose.setContent { HiPlayerTheme { Box(Modifier.width(700.dp)) {
            VideoLibraryHeaderControls(
                modes = LibraryNavMode.videoTabs,
                selected = LibraryNavMode.FOLDERS, folderCount = 9, videoCount = 156, favoriteCount = 0,
                query = query.value, onQueryChange = { query.value = it }, viewMode = LibraryViewMode.LAYER_LIST,
                onToggleView = {}, onSort = {}, onSelect = {},
            )
        } } }
        val search = compose.onNodeWithTag("search_video_card").getUnclippedBoundsInRoot()
        val tabs = compose.onNodeWithTag("video_category_row").getUnclippedBoundsInRoot()
        val sort = compose.onNodeWithTag("sort_by_button").getUnclippedBoundsInRoot()
        assertTrue("$search and $tabs share a place", search.right <= tabs.left)
        assertTrue("$search and $tabs are not in one row", search.top < tabs.bottom && tabs.top < search.bottom)
        assertTrue("sorting is outside the window: $sort", sort.right <= 700.dp)
        compose.onNodeWithTag("search_video_card").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("cat")
        compose.runOnIdle { assertEquals("cat", query.value) }
        compose.onNodeWithTag("video_category_row").assertDoesNotExist()
        val wide = compose.onNodeWithTag("search_video_card").getUnclippedBoundsInRoot()
        assertTrue("the search box did not grow: $wide", wide.right - wide.left > search.right - search.left)
    }
}
