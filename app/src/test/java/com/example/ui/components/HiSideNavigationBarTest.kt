package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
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

// The room the tabs need depends on their text, so it is measured with Android's own fonts.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp")
class HiSideNavigationBarTest {
    @get:Rule val compose = createComposeRule()
    private val tags = listOf("nav_item_home", "nav_item_music", "nav_item_browser", "nav_item_settings")
    private val current = mutableStateOf(NavTab.VIDEOS)

    @Test fun everyTabFitsBelowTheLastAndChoosingOneSelectsItAlone() {
        compose.setContent { HiPlayerTheme { Box(Modifier.requiredHeight(300.dp)) {
            HiSideNavigationBar(current.value, { current.value = it })
        } } }
        val bounds = tags.map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        bounds.zipWithNext { above, below -> assertTrue("$above overlaps $below", above.bottom <= below.top) }
        // 300 less the bar's own margins: shorter than any phone held sideways.
        assertTrue("the tabs do not fit: $bounds", bounds.last().bottom - bounds.first().top <= 278.dp)
        listOf(3, 1, 2, 0).forEach { index ->
            compose.onNodeWithTag(tags[index]).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(NavTab.entries[index], current.value)
            tags.forEachIndexed { i, tag ->
                val node = compose.onNodeWithTag(tag).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                if (i == index) node.assertIsSelected() else node.assertIsNotSelected()
            }
        }
    }

    @Test fun withVeryLargeTextTheLastTabCanStillBeReached() {
        compose.setContent { HiPlayerTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.requiredHeight(240.dp)) { HiSideNavigationBar(current.value, { current.value = it }) }
            }
        } }
        compose.onNodeWithTag("nav_item_settings").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(NavTab.SETTINGS, current.value) }
    }

    @Test fun theCircleGoesFromOneTabsPlaceToTheNext() {
        val places = listOf(10f, 80f, 150f, 220f)
        assertEquals(10f, TabBarGeometry.along(places, 0f), 0f)
        assertEquals(115f, TabBarGeometry.along(places, 1.5f), 0.01f)
        assertEquals(220f, TabBarGeometry.along(places, 3f), 0f)
        assertEquals("past the last tab", 220f, TabBarGeometry.along(places, 3.2f), 0f)
        assertEquals("before the first tab", 10f, TabBarGeometry.along(places, -0.2f), 0f)
    }
}
