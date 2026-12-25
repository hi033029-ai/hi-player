package com.example.ui.screens

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.components.InlineSelectionToolbar
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class LibrarySelectionLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectionActionsUseLabeledIconsAndInvokeCallbacks() {
        val called = mutableListOf<String>()
        compose.setContent {
            HiPlayerTheme {
                InlineSelectionToolbar(2, { called += "close" }, { called += "all" }, { called += "clear" },
                    { called += "info" }, { called += "delete" })
            }
        }
        listOf("Select all", "Deselect all", "Properties", "Delete", "Exit selection").forEach {
            compose.onNodeWithContentDescription(it).performClick()
        }
        compose.runOnIdle { assertEquals(listOf("all", "clear", "info", "delete", "close"), called) }
        compose.onNodeWithText("Select all").assertDoesNotExist()
        compose.onNodeWithTag("inline_selection_toolbar").assertHeightIsEqualTo(64.dp)
    }
}
