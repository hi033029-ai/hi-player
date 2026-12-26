package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.HiPlayerTheme
import com.example.ui.theme.HiThemePalette
import com.example.ui.theme.LocalHiPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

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

    @Test fun theCircleLeansOutOfADipTowardsTheContentBesideTheChosenTabOnly() {
        lateinit var view: View
        lateinit var palette: HiThemePalette
        compose.setContent { HiPlayerTheme {
            view = LocalView.current
            palette = LocalHiPalette.current
            Box(Modifier.requiredHeight(300.dp)) { HiSideNavigationBar(current.value, { current.value = it }) }
        } }
        compose.runOnIdle { current.value = NavTab.MUSIC }
        compose.waitForIdle()
        val picture = compose.runOnUiThread {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        /** The colour [across] from the bar's inner edge and [down] from the middle of the tab's icon. */
        fun colour(tag: String, across: Dp, down: Dp = 0.dp): Int {
            val tab = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            return with(compose.density) { picture.getPixel((tab.left + across).roundToPx(), (tab.top + 14.dp + down).roundToPx()) }
        }
        // Blending may round a colour up or down by one.
        fun Int.isLike(colour: Color) = listOf(0, 8, 16, 24).all { abs((this shr it and 0xFF) - (colour.toArgb() shr it and 0xFF)) <= 2 }
        assertTrue("the circle does not lean out of the bar", colour("nav_item_music", (-10).dp).isLike(palette.primary))
        assertFalse("there is no dip around the circle", colour("nav_item_music", 2.dp, 25.dp).isLike(palette.surface))
        listOf("nav_item_home", "nav_item_browser", "nav_item_settings").forEach { tag ->
            assertFalse("$tag has a circle as well", colour(tag, (-10).dp).isLike(palette.primary))
        }
        assertTrue("the bar does not reach its edge beside the other tabs", colour("nav_item_settings", 2.dp).isLike(palette.surface))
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
