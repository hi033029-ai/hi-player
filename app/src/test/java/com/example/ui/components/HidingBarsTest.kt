package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp")
class HidingBarsTest {
    @get:Rule val compose = createComposeRule()
    private val list = LazyListState()
    private val hides = mutableStateOf(true)

    private fun show(rows: Int = 100) = compose.setContent {
        Box(Modifier.size(400.dp, 240.dp)) {
            HidingBars(
                bars = { Box(Modifier.fillMaxWidth().height(80.dp).testTag("bars")) },
                modifier = Modifier.fillMaxSize().testTag("window"),
                hides = hides.value,
            ) {
                if (rows == 0) Box(Modifier.fillMaxSize().testTag("content"))
                else LazyColumn(Modifier.fillMaxSize().testTag("content"), state = list) {
                    items(rows) { Box(Modifier.fillMaxWidth().height(40.dp)) }
                }
            }
        }
    }

    /** The touches are given to the window, which stays still while the content moves. */
    private fun drag(from: Dp, to: Dp, millis: Long) {
        compose.onNodeWithTag("window").performTouchInput {
            swipe(Offset(centerX, from.toPx()), Offset(centerX, to.toPx()), millis)
        }
        compose.waitForIdle()
    }

    /** Stops before letting go, so there is no speed left. */
    private fun slowDrag(from: Dp, to: Dp) {
        compose.onNodeWithTag("window").performTouchInput {
            down(Offset(centerX, from.toPx()))
            repeat(10) { moveBy(Offset(0f, (to - from).toPx() / 10f), 30) }
            advanceEventTime(400)
            up()
        }
        compose.waitForIdle()
    }

    private fun contentHeight() = compose.onNodeWithTag("content").getUnclippedBoundsInRoot().height

    @Test fun scrollingDownGivesTheContentTheWholeWindowAndScrollingUpBringsTheBarsBack() {
        show()
        compose.onNodeWithTag("bars").assertIsDisplayed()
        assertEquals(160f, contentHeight().value, 1f)
        drag(from = 220.dp, to = 20.dp, millis = 300)
        compose.onNodeWithTag("bars").assertIsNotDisplayed()
        assertEquals(240f, contentHeight().value, 1f)
        val place = compose.runOnIdle { list.firstVisibleItemIndex }
        assertTrue("the list had not scrolled", place > 0)
        slowDrag(from = 60.dp, to = 180.dp)
        compose.onNodeWithTag("bars").assertIsDisplayed()
        assertEquals(160f, contentHeight().value, 1f)
        assertTrue("the bars came back only at the top", compose.runOnIdle { list.firstVisibleItemIndex } > 0)
    }

    @Test fun aQuickFlickCarriesOnAfterTheBarsHaveGone() {
        show()
        // Shorter than the bars are high, so the finger itself never scrolls the list.
        drag(from = 200.dp, to = 130.dp, millis = 64)
        compose.onNodeWithTag("bars").assertIsNotDisplayed()
        assertTrue("the flick stopped dead", compose.runOnIdle { list.firstVisibleItemIndex } > 0)
    }

    @Test fun theBarsNeverRestHalfHidden() {
        show()
        slowDrag(from = 200.dp, to = 170.dp)
        assertEquals(0f, compose.onNodeWithTag("bars").getUnclippedBoundsInRoot().top.value, 1f)
        slowDrag(from = 200.dp, to = 130.dp)
        compose.onNodeWithTag("bars").assertIsNotDisplayed()
    }

    @Test fun contentWithNothingToScrollStillMovesTheBars() {
        show(rows = 0)
        slowDrag(from = 220.dp, to = 100.dp)
        compose.onNodeWithTag("bars").assertIsNotDisplayed()
        slowDrag(from = 60.dp, to = 180.dp)
        compose.onNodeWithTag("bars").assertIsDisplayed()
    }

    @Test fun uprightTheBarsStayAndTurningThePhoneKeepsTheListsPlace() {
        hides.value = false
        show()
        drag(from = 220.dp, to = 100.dp, millis = 300)
        compose.onNodeWithTag("bars").assertIsDisplayed()
        val place = compose.runOnIdle { list.firstVisibleItemIndex }
        assertTrue(place > 0)
        compose.runOnIdle { hides.value = true }
        assertEquals(place, compose.runOnIdle { list.firstVisibleItemIndex })
        drag(from = 220.dp, to = 20.dp, millis = 300)
        compose.onNodeWithTag("bars").assertIsNotDisplayed()
        compose.runOnIdle { hides.value = false }
        compose.onNodeWithTag("bars").assertIsDisplayed()
        assertTrue(compose.runOnIdle { list.firstVisibleItemIndex } > place)
    }

    @Test fun onlyAPhoneHeldSidewaysCounts() {
        assertTrue(isSideways(873, 393))
        assertTrue(isSideways(640, 360))
        assertFalse("upright", isSideways(393, 873))
        assertFalse("half of an upright split screen", isSideways(393, 420))
        assertFalse("a tablet", isSideways(1280, 800))
        assertFalse("an unfolded phone", isSideways(840, 700))
    }
}
