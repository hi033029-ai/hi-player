package com.example.ui.theme

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class AppWindowsTest {
    @get:Rule val compose = createComposeRule()

    private fun swipeAway() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
        .performSemanticsAction(SemanticsActions.Dismiss)

    @Test fun aMessageOpensInTheBottomHalfOfTheScreen() {
        compose.setContent { HiPlayerTheme {
            AppAlertDialog(onDismissRequest = {}, title = { Text("Download failed") }, text = { Text("Try again.") },
                confirmButton = { TextButton(onClick = {}) { Text("OK") } })
        } }
        val window = compose.onNode(isRoot() and hasAnyDescendant(hasText("Download failed"))).getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("Download failed").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(title.top > (window.top + window.bottom) / 2f)
    }

    @Test fun longTextLeavesTheTitleAndButtonsInView() {
        compose.setContent { HiPlayerTheme {
            AppAlertDialog(onDismissRequest = {}, title = { Text("Notices") }, text = { Text("Long text. ".repeat(1_000)) },
                confirmButton = { TextButton(onClick = {}) { Text("Close") } })
        } }
        compose.onNodeWithText("Notices").assertIsDisplayed()
        compose.onNodeWithText("Close").assertIsDisplayed()
    }

    @Test fun aWindowItsCallerKeepsOpenComesBackAfterASwipe() {
        var asked by mutableIntStateOf(0)
        compose.setContent { HiPlayerTheme {
            AppAlertDialog(onDismissRequest = { asked++ }, title = { Text("Deleting") }, confirmButton = {})
        } }
        repeat(2) { round ->
            swipeAway()
            compose.mainClock.advanceTimeBy(2_000)
            compose.runOnIdle { assertEquals(round + 1, asked) }
            compose.onNodeWithText("Deleting").assertIsDisplayed()
        }
    }

    @Test fun aMenuNamesItsItemAndClosesOnAChoice() {
        var open by mutableStateOf(true)
        compose.setContent { HiPlayerTheme {
            AppDropdownMenu(open, { open = false }, title = "Holiday.mp4") {
                DropdownMenuItem(text = { Text("Rename") }, onClick = { open = false })
            }
        } }
        compose.onNodeWithText("Holiday.mp4").assertIsDisplayed()
        compose.onNodeWithText("Rename").assertIsDisplayed().performClick()
        compose.onNodeWithText("Holiday.mp4").assertDoesNotExist()
    }
}
