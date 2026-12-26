package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// How many folders are in view depends on their text, so it is measured with Android's own fonts.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp")
class FolderPanesTest {
    @get:Rule val compose = createComposeRule()

    private fun folder(name: String, ticked: Boolean = false) =
        FolderPaneRow(name, name, "2 videos", Icons.Default.Folder, isTicked = ticked)

    private val rows = mutableStateOf<List<FolderPaneRow>?>(listOf(folder("Alarms"), folder("Camera"), folder("Download")))
    private val open = mutableStateOf<String?>("Alarms")
    private val held = mutableListOf<String>()

    private fun show() = compose.setContent { HiPlayerTheme {
        FolderPanes(rows.value, open.value, { open.value = it }, Modifier.fillMaxSize().testTag("panes"), { held += it }) {
            var taps by remember { mutableIntStateOf(0) }
            Text("Tapped $taps", Modifier.fillMaxSize().clickable { taps++ }.testTag("content"))
        }
    } }

    @Test fun theFoldersStandLeftOfALineAndTheOpenOneFillsTheRest() {
        show()
        val panes = compose.onNodeWithTag("panes").getUnclippedBoundsInRoot()
        val list = compose.onNodeWithTag("folder_pane").getUnclippedBoundsInRoot()
        val line = compose.onNodeWithTag("folder_pane_line").getUnclippedBoundsInRoot()
        val content = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        assertEquals("the folders are not at the left edge", panes.left.value, list.left.value, 0.5f)
        assertTrue("$list $line $content", list.right <= line.left && line.right <= content.left)
        assertEquals("the line does not reach the bottom", panes.bottom.value, line.bottom.value, 0.5f)
        assertEquals("the content does not reach the right edge", panes.right.value, content.right.value, 0.5f)
        // Narrow enough to leave the videos about three quarters of the width.
        assertTrue("the folders take too much room: $list", (list.right - list.left) * 3 <= content.right - content.left + 4.dp)
        assertTrue("the folders are too narrow for their names: $list", list.right - list.left >= 150.dp)
    }

    @Test fun swipingOneSideLeavesTheOtherWhereItIs() {
        rows.value = (1..40).map { folder("Folder $it") }
        compose.setContent { HiPlayerTheme {
            FolderPanes(rows.value, "Folder 1", {}, Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().testTag("videos")) {
                    items(60) { Text("Video $it", Modifier.fillMaxWidth().height(48.dp).testTag("video_$it")) }
                }
            }
        } }
        fun top(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
        fun swipeUpOn(tag: String) = compose.onNodeWithTag(tag).performTouchInput {
            swipe(center, center - Offset(0f, 80.dp.toPx()), durationMillis = 600)
        }
        val folder = top("folder_pane_Folder 5")
        val video = top("video_5")
        swipeUpOn("folder_pane")
        val folderAfter = top("folder_pane_Folder 5")
        assertTrue("the folders did not move", folderAfter < folder - 30.dp)
        assertEquals("the videos moved with the folders", video.value, top("video_5").value, 0.01f)
        swipeUpOn("videos")
        assertTrue("the videos did not move", top("video_5") < video - 30.dp)
        assertEquals("the folders moved with the videos", folderAfter.value, top("folder_pane_Folder 5").value, 0.01f)
    }

    @Test fun theSearchBesideTheTitleStartsWhereTheVideosStart() {
        compose.setContent { HiPlayerTheme { Column(Modifier.fillMaxSize()) {
            HiPlayerHeader(showSearch = false, middle = { Box(Modifier.fillMaxWidth().height(48.dp).testTag("middle")) })
            FolderPanes(rows.value, open.value, {}, Modifier.weight(1f)) { Box(Modifier.fillMaxSize().testTag("content")) }
        } } }
        val middle = compose.onNodeWithTag("middle").getUnclippedBoundsInRoot()
        val content = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        val header = compose.onNodeWithTag("hi_player_header").getUnclippedBoundsInRoot()
        assertEquals(content.left.value, middle.left.value, 2f)
        assertTrue("no room is left for the title bar's buttons", middle.right <= header.right - 96.dp)
        assertTrue("the title bar is too tall for a phone held sideways: $header", header.bottom - header.top <= 64.dp)
    }

    @Test fun tappingAFolderOpensItAloneAndHoldingItTicksIt() {
        show()
        compose.onNodeWithTag("folder_pane_Alarms").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("folder_pane_Download").assertIsNotSelected().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("Download", open.value) }
        compose.onNodeWithTag("folder_pane_Download").assertIsSelected()
        compose.onNodeWithTag("folder_pane_Alarms").assertIsNotSelected()
        compose.onNodeWithTag("folder_pane_Camera").performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(listOf("Camera"), held)
            assertEquals("Holding a folder does not open it", "Download", open.value)
            rows.value = listOf(folder("Alarms").copy(enabled = false), folder("Camera", ticked = true), folder("Download"))
        }
        compose.onNodeWithTag("folder_pane_Camera").assertIsSelected()
        compose.onNodeWithTag("folder_pane_Alarms").assertIsNotEnabled()
    }

    @Test fun turningThePhoneKeepsWhatIsOpenAndShowsItsFolder() {
        rows.value = null
        open.value = "Folder 30"
        show()
        compose.onNodeWithTag("folder_pane").assertDoesNotExist()
        compose.onNodeWithTag("content").performClick()
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()
        rows.value = (1..40).map { folder("Folder $it") }
        compose.onNodeWithTag("folder_pane_Folder 30").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()
        rows.value = null
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()
    }
}
