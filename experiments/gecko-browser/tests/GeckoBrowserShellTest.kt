package com.example.browser.gecko

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.HiBrowserEntry
import com.example.ui.screens.HiBrowserStore
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoView
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fake session and fake surface: UI wiring only, not a Gecko device test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class GeckoBrowserShellTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortcutLoadsPageAndReloadUsesActiveSession() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        store.saveShortcuts(listOf(HiBrowserEntry("Example", "https://example.org")))
        var loaded = ""
        var reloads = 0
        val coordinator = GeckoBrowserCoordinator<GeckoView>(GeckoHiBrowserTabStore(store)) { tab, changed ->
            object : GeckoManagedSession<GeckoView> {
                override fun attach(view: GeckoView) = Unit
                override fun detach() = Unit
                override fun load(url: String) { loaded = url; changed(GeckoTabSnapshot(tab.id, tab.privateTab, url, "Example")) }
                override fun reload() { reloads++ }
                override fun stop() = Unit
                override fun back() = Unit
                override fun forward() = Unit
                override fun exitFullScreen() = Unit
                override fun purgeHistory() = Unit
                override fun setDesktop(enabled: Boolean) = Unit
                override fun close() = Unit
            }
        }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                pageContent = { Text("Gecko page") })
        } }
        compose.onNodeWithText("Example").performClick()
        compose.onNodeWithText("Gecko page").assertIsDisplayed()
        compose.onNodeWithContentDescription("Browser home").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open tabs, 1 tab").assertIsDisplayed()
        val addressBounds = compose.onNodeWithTag("browser_address_capsule").fetchSemanticsNode().boundsInRoot
        val tabsBounds = compose.onNodeWithTag("browser_tabs_capsule").fetchSemanticsNode().boundsInRoot
        assertTrue("The buttons sit under the address bar", addressBounds.bottom <= tabsBounds.top)
        val density = context.resources.displayMetrics.density
        val inputWidth = compose.onNodeWithTag("browser_address_input").fetchSemanticsNode().boundsInRoot.width / density
        assertTrue("The address needs room to read and type, was ${inputWidth}dp", inputWidth >= 200)
        compose.onNodeWithContentDescription("Reload").performClick()
        compose.onNodeWithContentDescription("Browser home").performClick()
        compose.onNodeWithText("Example").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("https://example.org", loaded)
            assertEquals(1, reloads)
            coordinator.close()
        }
    }
    @Test fun typingStartedBeforeTheEngineGoesOn() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        var loaded = ""
        val coordinator = fakeCoordinator(store) { loaded = it }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                typedSoFar = "https://exam", pageContent = { Text("Gecko page") })
        } }
        compose.onNodeWithTag("browser_address_input").assertIsFocused().assertTextEquals("https://exam")
        compose.onNodeWithTag("browser_address_input").performTextInput("ple.org")
        compose.onNodeWithTag("browser_address_input").performImeAction()
        compose.runOnIdle { assertEquals("https://example.org", loaded); coordinator.close() }
    }
    @Test fun aTapBeforeTheEngineKeepsTheAddressBarOpenAndNoTapLeavesItAlone() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        val coordinator = fakeCoordinator(store) { }
        val typed = androidx.compose.runtime.mutableStateOf<String?>("")
        compose.setContent { HiPlayerTheme {
            androidx.compose.runtime.key(typed.value) {
                GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                    typedSoFar = typed.value, pageContent = { Text("Gecko page") })
            }
        } }
        compose.onNodeWithTag("browser_address_input").assertIsFocused()
        compose.runOnIdle { typed.value = null }
        compose.onNodeWithTag("browser_address_input").assertIsNotFocused()
        compose.onNodeWithContentDescription("Browser home").assertIsDisplayed()
        compose.runOnIdle { coordinator.close() }
    }
    @Test fun fullscreenHidesBrowserToolbarAndRestoresItOnExit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        lateinit var update: (GeckoTabSnapshot) -> Unit
        val coordinator = GeckoBrowserCoordinator<GeckoView>(GeckoHiBrowserTabStore(store)) { _, changed ->
            update = changed
            object : GeckoManagedSession<GeckoView> {
                override fun attach(view: GeckoView) = Unit
                override fun detach() = Unit
                override fun load(url: String) = Unit
                override fun reload() = Unit
                override fun stop() = Unit
                override fun back() = Unit
                override fun forward() = Unit
                        override fun exitFullScreen() = Unit
                        override fun purgeHistory() = Unit
                override fun setDesktop(enabled: Boolean) = Unit
                override fun close() = Unit
            }
        }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                pageContent = { Text("Gecko page") })
        } }
        compose.runOnIdle { update(GeckoTabSnapshot(1, false, "https://example.org", fullscreen = true)) }
        compose.onNodeWithText("Gecko page").assertIsDisplayed()
        compose.onNodeWithContentDescription("Reload").assertDoesNotExist()
        compose.runOnIdle { update(GeckoTabSnapshot(1, false, "https://example.org", fullscreen = false)) }
        compose.onNodeWithContentDescription("Reload").assertIsDisplayed()
        compose.runOnIdle { coordinator.close() }
    }
    @Test fun pageScrollHidesAndRestoresBrowserControls() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = HiBrowserStore(context)
        val coordinator = GeckoBrowserCoordinator<GeckoView>(GeckoHiBrowserTabStore(store)) { tab, changed ->
            object : GeckoManagedSession<GeckoView> {
                override fun attach(view: GeckoView) = Unit
                override fun detach() = Unit
                override fun load(url: String) { changed(GeckoTabSnapshot(tab.id, tab.privateTab, url)) }
                override fun reload() = Unit
                override fun stop() = Unit
                override fun back() = Unit
                override fun forward() = Unit
                override fun exitFullScreen() = Unit
                override fun purgeHistory() = Unit
                override fun setDesktop(enabled: Boolean) = Unit
                override fun close() = Unit
            }
        }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                pageContent = { Text("Gecko page") })
        } }
        compose.runOnIdle { coordinator.load("https://example.org") }
        compose.onNodeWithContentDescription("Reload").assertIsDisplayed()
        compose.runOnIdle { coordinator.controller.scrollChrome.onScroll(100f) }
        compose.onNodeWithContentDescription("Reload").assertIsNotDisplayed()
        compose.runOnIdle { coordinator.controller.scrollChrome.onScroll(-100f) }
        compose.onNodeWithContentDescription("Reload").assertIsDisplayed()
        compose.runOnIdle { coordinator.close() }
    }
    @Test fun historySuggestionsOpenPageAndStayHiddenInPrivateTabs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        store.clearHistory()
        store.addHistory(HiBrowserEntry("Previous page", "https://visited.example/page"))
        var loaded = ""
        val coordinator = GeckoBrowserCoordinator<GeckoView>(GeckoHiBrowserTabStore(store)) { tab, changed ->
            object : GeckoManagedSession<GeckoView> {
                override fun attach(view: GeckoView) = Unit
                override fun detach() = Unit
                override fun load(url: String) { loaded = url; changed(GeckoTabSnapshot(tab.id, tab.privateTab, url)) }
                override fun reload() = Unit
                override fun stop() = Unit
                override fun back() = Unit
                override fun forward() = Unit
                override fun exitFullScreen() = Unit
                override fun purgeHistory() = Unit
                override fun setDesktop(enabled: Boolean) = Unit
                override fun close() = Unit
            }
        }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                pageContent = { Text("Gecko page") })
        } }
        compose.onNode(hasSetTextAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Visited websites").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Previous page").performClick()
        compose.runOnIdle {
            assertEquals("https://visited.example/page", loaded)
            coordinator.open(true)
        }
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNodeWithText("Visited websites").assertDoesNotExist()
        compose.runOnIdle { coordinator.close(); store.clearHistory() }
    }
    @Test fun typingShowsPredictionsAndSendsNothingFromPrivateTabs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        var loaded = ""
        val asked = mutableListOf<String>()
        val coordinator = fakeCoordinator(store) { loaded = it }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                searchUrl = { "https://search.example/?q=$it" },
                predict = { engine, words -> asked += "$engine:$words"; listOf("node.js", "node.js download") },
                pageContent = { Text("Gecko page") })
        } }
        fun type(text: String) = compose.onNodeWithTag("browser_address_input")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performTextReplacement(text)
        type("node")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("node.js download").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Search with Google").assertIsDisplayed()
        compose.onNodeWithContentDescription("Add node.js download to the search").performClick()
        compose.onNodeWithTag("browser_address_input").assertTextEquals("node.js download ")
        compose.onNodeWithText("node.js").performClick()
        compose.runOnIdle {
            assertEquals("A predicted search is never opened as an address", "https://search.example/?q=node.js", loaded)
            assertTrue(asked.first() == "Google:node")
            asked.clear()
            coordinator.open(true)
        }
        type("secret words")
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Search with Google").assertDoesNotExist()
        compose.runOnIdle { assertTrue(asked.isEmpty()); store.searchPredictions = false; coordinator.open(false) }
        type("other words")
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Search with Google").assertIsDisplayed()
        compose.runOnIdle { assertTrue("Turned off in settings", asked.isEmpty()); coordinator.close() }
    }
    @Test fun slidingTheAddressBarChangesTabAndAClosedTabComesBack() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("hibrowser", Context.MODE_PRIVATE).edit().clear().commit()
        val store = HiBrowserStore(context)
        val coordinator = fakeCoordinator(store) {}
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {}, pageContent = { Text("Gecko page") })
        } }
        compose.runOnIdle { coordinator.load("https://one.example"); coordinator.open(false); coordinator.load("https://two.example") }
        val second = coordinator.activeId
        compose.onNodeWithTag("browser_address_capsule").performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals("https://one.example", coordinator.activeSnapshot.url) }
        compose.onNodeWithTag("browser_address_capsule").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(second, coordinator.activeId) }
        compose.onNodeWithContentDescription("Open tabs, 2 tabs").performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        compose.onNodeWithText("Close this tab").performClick()
        compose.runOnIdle { assertEquals(1, coordinator.tabs.size) }
        compose.onNodeWithContentDescription("Open tabs, 1 tab").performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        compose.onNodeWithText("Reopen closed tab").performClick()
        compose.runOnIdle {
            assertEquals("https://two.example", coordinator.activeSnapshot.url)
            assertFalse(coordinator.canReopenTab)
            coordinator.open(true); coordinator.load("https://private.example"); coordinator.closeTab(coordinator.activeId)
            assertFalse("Private tabs can't be brought back", coordinator.canReopenTab)
            coordinator.close()
        }
    }
    private fun fakeCoordinator(store: HiBrowserStore, onLoad: (String) -> Unit) =
        GeckoBrowserCoordinator<GeckoView>(GeckoHiBrowserTabStore(store)) { tab, changed ->
            object : GeckoManagedSession<GeckoView> {
                override fun attach(view: GeckoView) = Unit
                override fun detach() = Unit
                override fun load(url: String) { onLoad(url); changed(GeckoTabSnapshot(tab.id, tab.privateTab, url)) }
                override fun reload() = Unit
                override fun stop() = Unit
                override fun back() = Unit
                override fun forward() = Unit
                override fun exitFullScreen() = Unit
                override fun purgeHistory() = Unit
                override fun setDesktop(enabled: Boolean) = Unit
                override fun close() = Unit
            }
        }
    @Test fun historySuggestionsRefreshWhileAddressIsFocused() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = HiBrowserStore(context)
        store.clearHistory()
        store.addHistory(HiBrowserEntry("Previous page", "https://visited.example/page"))
        val revision = mutableIntStateOf(0)
        val coordinator = GeckoBrowserCoordinator<GeckoView>(GeckoHiBrowserTabStore(store)) { _, _ ->
            object : GeckoManagedSession<GeckoView> {
                override fun attach(view: GeckoView) = Unit
                override fun detach() = Unit
                override fun load(url: String) = Unit
                override fun reload() = Unit
                override fun stop() = Unit
                override fun back() = Unit
                override fun forward() = Unit
                override fun exitFullScreen() = Unit
                override fun purgeHistory() = Unit
                override fun setDesktop(enabled: Boolean) = Unit
                override fun close() = Unit
            }
        }
        compose.setContent { HiPlayerTheme {
            GeckoBrowserShell(coordinator, store, listOf("Google"), "Google", {}, { it }, {}, {},
                historyRevision = revision.intValue, pageContent = { Text("Gecko page") })
        } }
        compose.onNode(hasSetTextAction()).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Previous page").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { store.clearHistory(); revision.intValue++ }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Previous page").fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { coordinator.close() }
    }

}
