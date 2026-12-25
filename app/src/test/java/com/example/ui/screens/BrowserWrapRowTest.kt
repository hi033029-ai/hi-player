package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.WrapRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The row that holds the buttons of every question window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
class BrowserWrapRowTest {
    @get:Rule val compose = createComposeRule()

    private fun show(width: Dp, alignment: Alignment.Horizontal, direction: LayoutDirection = LayoutDirection.Ltr) =
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.size(300.dp, 200.dp), contentAlignment = Alignment.TopStart) {
                    WrapRow(8.dp, Modifier.width(width).testTag("row"), alignment) {
                        Box(Modifier.size(100.dp, 40.dp).testTag("first"))
                        Box(Modifier.size(80.dp, 40.dp).testTag("second"))
                    }
                }
            }
        }

    private fun at(tag: String, left: Dp, top: Dp) {
        compose.onNodeWithTag(tag).assertLeftPositionInRootIsEqualTo(left)
        compose.onNodeWithTag(tag).assertTopPositionInRootIsEqualTo(top)
    }

    @Test fun buttonsThatFitShareOneLineAtTheEnd() {
        show(200.dp, Alignment.End)
        at("first", 12.dp, 0.dp); at("second", 120.dp, 0.dp)
        compose.onNodeWithTag("row").assertHeightIsEqualTo(40.dp)
    }

    @Test fun aButtonThatDoesNotFitGoesToTheNextLine() {
        show(187.dp, Alignment.End)
        at("first", 87.dp, 0.dp); at("second", 107.dp, 40.dp)
        compose.onNodeWithTag("row").assertHeightIsEqualTo(80.dp)
    }

    @Test fun rowsCanBeCentred() {
        show(200.dp, Alignment.CenterHorizontally)
        at("first", 6.dp, 0.dp); at("second", 114.dp, 0.dp)
    }

    @Test fun rightToLeftLanguagesAreMirrored() {
        show(300.dp, Alignment.End, LayoutDirection.Rtl)
        at("first", 88.dp, 0.dp); at("second", 0.dp, 0.dp)
    }
}
