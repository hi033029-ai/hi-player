package com.example.browser.gecko

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class GeckoSettingsPageTest {
    @get:Rule val compose = createComposeRule()

    private var appearanceChanges = 0
    private var popup = true
    private val settings = GeckoBrowserSettings(false, 100, true, { _, _, _ -> appearanceChanges++ }, { _, _ -> }, { popup = it })
    private var engine by mutableStateOf("Google")
    private var startPage by mutableStateOf(false)
    private var predictions by mutableStateOf(true)
    private var clearing = false
    private var reloads = 0
    private var dismissed = false

    private fun show(site: String? = null) = compose.setContent { HiPlayerTheme {
        GeckoSettingsPage(
            settings = settings,
            searchEngines = listOf("Google", "Bing"), searchEngine = engine, onSearchEngine = { engine = listOf("Google", "Bing")[it] },
            opensStartPage = startPage, onOpensStartPage = { startPage = it },
            searchPredictions = predictions, onSearchPredictions = { predictions = it },
            defaultBrowser = false, onDefaultBrowser = {}, extensions = "Add Firefox extensions", onExtensions = {},
            onAccount = {}, onClearData = { clearing = true },
            openSite = site, privateSite = false, desktopSite = false, onDesktopSite = {},
            onReloadPage = { reloads++ }, onDismiss = { dismissed = true },
        )
    } }

    @Test fun everySettingIsOnOnePageAndAppliesWithoutReloading() {
        show()
        for (title in listOf("Search engine", "When the browser opens", "Default browser", "Extensions", "Clear browsing data",
            "Block ads and trackers", "Password autofill", "Text size", "Detect website videos", "Play website videos in HiOne", "Skip page transitions",
            "Update ad filters", "About HiBrowser")) compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Desktop site").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Block pop-ups").performScrollTo().performClick()
        compose.onNodeWithText("Search suggestions").performScrollTo().performClick()
        compose.onNodeWithText("Clear browsing data").performScrollTo().performClick()
        compose.runOnIdle { assertFalse(popup); assertFalse(predictions); assertTrue(clearing); assertEquals(0, appearanceChanges); assertEquals(0, reloads) }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun searchEngineAndStartupChoicesShowWhatIsChosen() {
        show()
        compose.onNodeWithText("Search engine").performClick()
        compose.onNodeWithText("Bing").performClick()
        compose.onNodeWithText("Bing").assertIsDisplayed()
        compose.onNodeWithText("Last page you had open").performClick()
        compose.onNodeWithText("Start page").performClick()
        compose.runOnIdle { assertEquals("Bing", engine); assertTrue(startPage) }
        compose.onNodeWithText("Start page").assertIsDisplayed()
    }

    @Test fun aBlockingChangeOffersToReloadTheOpenPage() {
        show(site = "example.org")
        compose.onNodeWithText("Block ads and trackers").performScrollTo().performClick()
        compose.onNodeWithText("Reload").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, reloads); assertFalse(settings.contentNeedsReload) }
        compose.onNodeWithText("Reload").assertDoesNotExist()
    }
}
