package com.example.ui.components

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class HiBottomNavigationBarTest {
    @get:Rule val compose = createComposeRule()
    private val tags = listOf("nav_item_home", "nav_item_music", "nav_item_browser", "nav_item_settings")

    @Test fun choosingATabSelectsItAloneAndEveryTabStaysEasyToHit() {
        val current = mutableStateOf(NavTab.VIDEOS)
        compose.setContent { HiPlayerTheme {
            HiBottomNavigationBar(current.value, { current.value = it }, onOpenHubSheet = {})
        } }
        listOf(3, 1, 2, 0).forEach { index ->
            compose.onNodeWithTag(tags[index]).performClick()
            compose.waitForIdle()
            assertEquals(NavTab.entries[index], current.value)
            tags.forEachIndexed { i, tag ->
                val node = compose.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                if (i == index) node.assertIsSelected() else node.assertIsNotSelected()
            }
        }
    }

    @Test fun theCircleSlidesAcrossAndSettlesOnTheChosenTab() {
        val current = mutableStateOf(NavTab.VIDEOS)
        lateinit var slide: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>
        compose.mainClock.autoAdvance = false
        compose.setContent { HiPlayerTheme {
            slide = rememberTabSlide(current.value)
            HiBottomNavigationBar(current.value, { current.value = it }, onOpenHubSheet = {}, slide = slide)
        } }
        compose.runOnUiThread { current.value = NavTab.SETTINGS }
        compose.mainClock.advanceTimeBy(100)
        val partWay = compose.runOnUiThread { slide.value }
        assertTrue("part way was $partWay", partWay > 0f && partWay < 3f)
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals(3f, compose.runOnUiThread { slide.value }, 0.01f)
    }

    @Test fun positionsStayInsideTheBarAndMirrorForRightToLeft() {
        val first = TabBarGeometry.middle(0f, 4, 420f, 10f, rtl = false)
        val last = TabBarGeometry.middle(3f, 4, 420f, 10f, rtl = false)
        assertEquals(60f, first, 0.01f)
        assertEquals(360f, last, 0.01f)
        assertEquals(last, TabBarGeometry.middle(0f, 4, 420f, 10f, rtl = true), 0.01f)
        assertEquals(40f, TabBarGeometry.keepInside(-5f, 40f, 420f), 0.01f)
        assertEquals(380f, TabBarGeometry.keepInside(500f, 40f, 420f), 0.01f)
        assertEquals(30f, TabBarGeometry.keepInside(10f, 40f, 60f), 0.01f)
    }

    @Test fun onlyTheTabUnderTheCircleHoldsItsIcon() {
        assertEquals(1f, TabBarGeometry.hold(2f, 2), 0f)
        assertEquals(0f, TabBarGeometry.hold(2f, 1), 0f)
        assertEquals(0f, TabBarGeometry.hold(2f, 3), 0f)
        assertTrue(TabBarGeometry.hold(1.8f, 2) in 0.1f..0.99f)
    }
}
