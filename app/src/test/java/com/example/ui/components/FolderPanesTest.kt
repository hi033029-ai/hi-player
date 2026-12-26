package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp")
class FolderPanesTest {
    @get:Rule val compose = createComposeRule()

    private val everything = FolderPaneRow(null, "All videos", 40, "40 videos", Icons.Default.Folder)
    private fun folder(name: String, ticked: Boolean = false) =
        FolderPaneRow(name, name, 2, "2 videos", Icons.Default.Folder, isTicked = ticked)

    private val rows = mutableStateOf<List<FolderPaneRow>?>(listOf(everything, folder("Camera"), folder("Download")))
    private val open = mutableStateOf<String?>(null)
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
        assertTrue("the videos have less room than the folders", content.right - content.left > list.right - list.left)
    }

    @Test fun tappingAFolderOpensItAloneAndHoldingItTicksIt() {
        show()
        compose.onNodeWithTag("folder_pane_all").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("folder_pane_Download").assertIsNotSelected().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("Download", open.value) }
        compose.onNodeWithTag("folder_pane_Download").assertIsSelected()
        compose.onNodeWithTag("folder_pane_all").assertIsNotSelected()
        compose.onNodeWithTag("folder_pane_Camera").performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(listOf("Camera"), held)
            assertEquals("Holding a folder does not open it", "Download", open.value)
            rows.value = listOf(everything.copy(enabled = false), folder("Camera", ticked = true), folder("Download"))
        }
        compose.onNodeWithTag("folder_pane_Camera").assertIsSelected()
        compose.onNodeWithTag("folder_pane_all").assertIsNotEnabled()
    }

    @Test fun turningThePhoneKeepsWhatIsOpenAndShowsItsFolder() {
        rows.value = null
        open.value = "Folder 30"
        show()
        compose.onNodeWithTag("folder_pane").assertDoesNotExist()
        compose.onNodeWithTag("content").performClick()
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()
        rows.value = listOf(everything) + (1..40).map { folder("Folder $it") }
        compose.onNodeWithTag("folder_pane_Folder 30").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()
        rows.value = null
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()
    }
}
