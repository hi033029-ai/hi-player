package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.model.AudioItem
import com.example.ui.screens.AudioTrackCard
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1200dp")
class LibraryGridCardsTest {
    @get:Rule val compose = createComposeRule()

    private fun height(tag: String): Float = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height

    /** The same sum as an adaptive grid with 12 dp sides and 10 dp gaps. */
    private fun columns(screen: Float, min: Float) = ((screen - 24f + 10f) / (min + 10f)).toInt()

    @Test fun folderCardsAreTheSameHeightWhateverTheirNameAndNewTag() {
        compose.setContent { HiPlayerTheme { Column(Modifier.width(106.dp)) {
            FolderGridCard("Muse", 6, hasNewVideo = true, onClick = {})
            FolderGridCard("Sent", 1, onClick = {})
            FolderGridCard("WhatsApp Video and more", 48, isSelected = true, onClick = {})
        } } }
        val first = height("folder_grid_Muse")
        assertEquals(first, height("folder_grid_Sent"), 1f)
        assertEquals(first, height("folder_grid_WhatsApp Video and more"), 1f)
    }

    @Test fun songCardsInAGridAreTheSameHeightAndKeepTheirMenu() {
        fun song(id: Long, title: String, artist: String) = AudioItem(id, Uri.parse("content://test/audio/$id"), title, artist,
            "Album", 200000, 4096, "/test/$id.mp3", "audio/mpeg")
        var deleted = false
        compose.setContent { HiPlayerTheme { Column(Modifier.width(163.dp).verticalScroll(rememberScrollState())) {
            AudioTrackCard(song(1, "Enemy", "A"), false, false, {}, inGrid = true, showReorderHandle = true, onDelete = { deleted = true })
            AudioTrackCard(song(2, "Playground from the series Arcane League of Legends", "Bea Miller and a long list of other artists"),
                true, true, {}, inGrid = true)
        } } }
        assertEquals(height("audio_track_1"), height("audio_track_2"), 1f)
        compose.onNodeWithContentDescription("Hold to reorder audio").assertExists()
        compose.onNodeWithContentDescription("Audio options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.runOnIdle { assertTrue(deleted) }
    }

    @Test fun threeFoldersFitAcrossAPhoneAndLargerTextGetsWiderCards() {
        val normal = LibraryGrid.folderMin(160, 1f).value
        assertEquals(3, columns(360f, normal))
        assertEquals(3, columns(412f, normal))
        assertTrue(LibraryGrid.folderMin(160, 1.3f).value > normal)
        assertEquals(2, columns(360f, LibraryGrid.folderMin(160, 1.3f).value))
        assertTrue(LibraryGrid.folderMin(110, 1f).value >= 92f)
    }
}
