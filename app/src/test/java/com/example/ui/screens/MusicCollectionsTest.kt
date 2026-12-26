package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.model.AudioItem
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp")
class MusicCollectionsTest {
    @get:Rule val compose = createComposeRule()

    private fun song(id: Long) = AudioItem(id, Uri.parse("content://test/audio/$id"), "Song $id", "Artist", "Album",
        200000, 4096, "/test/$id.mp3", "audio/mpeg")
    private fun top(name: String) = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    @Test fun theViewButtonSwitchesFoldersBetweenAListAndAGrid() {
        val grid = mutableStateOf(false)
        var opened = ""
        var held = 0
        compose.setContent { HiPlayerTheme {
            MusicCollections(
                groups = linkedMapOf("Music" to listOf(song(1)), "WhatsApp Audio" to listOf(song(2), song(3))),
                mode = "Folders", grid = grid.value, gridMinSize = 160,
                gridState = rememberLazyGridState(), listState = rememberLazyListState(),
                isSelected = { false }, onClick = { name, _ -> opened = name }, onLongClick = { held = it.size },
            )
        } }
        assertTrue("In the list each folder has its own row", top("WhatsApp Audio") > top("Music"))
        compose.onNodeWithText("2 tracks", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("WhatsApp Audio").performClick()
        compose.runOnIdle { assertEquals("WhatsApp Audio", opened); grid.value = true }
        assertEquals("In the grid folders sit side by side", top("Music"), top("WhatsApp Audio"), 1f)
        compose.onNodeWithText("WhatsApp Audio").performTouchInput { longClick() }
        compose.onNodeWithText("Music").performClick()
        compose.runOnIdle { assertEquals(2, held); assertEquals("Music", opened) }
    }

    @Test fun besideTheSongsTheFirstLineShowsThemAllAndEachFolderItsOwn() {
        val groups = linkedMapOf("Music" to listOf(song(1)), "WhatsApp Audio" to listOf(song(2), song(3)))
        val rows = musicPaneRows(groups, "Folders", 3, selecting = false) { it.size == 2 }
        assertEquals(listOf(null, "Music", "WhatsApp Audio"), rows.map { it.key })
        assertEquals(listOf("All folders", "Music", "WhatsApp Audio"), rows.map { it.name })
        assertEquals(listOf("3 tracks", "1 track", "2 tracks"), rows.map { it.details })
        assertEquals(listOf(false, false, true), rows.map { it.isTicked })
        assertTrue(rows.all { it.enabled })
        // Folders can be ticked together with songs; albums, artists and playlists cannot.
        assertEquals(listOf(false, true, true), musicPaneRows(groups, "Folders", 3, selecting = true) { false }.map { it.enabled })
        assertEquals(listOf(false, false, false), musicPaneRows(groups, "Albums", 3, selecting = true) { false }.map { it.enabled })
    }
}
