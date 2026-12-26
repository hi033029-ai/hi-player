package com.example.browser.gecko

import com.example.ui.screens.HiBrowserSavedTab
import com.example.ui.screens.HiBrowserEntry
import org.junit.Assert.*
import org.junit.Test

class GeckoBrowserCoordinatorTest {
    private class Store(var tabs: List<HiBrowserSavedTab> = emptyList(), var active: Int = -1) : GeckoTabStore {
        var writes = 0
        val visits = mutableListOf<HiBrowserEntry>()
        override fun recordVisit(entry: HiBrowserEntry) { visits += entry }
        override fun clearHistory(completion: (Boolean) -> Unit) { visits.clear(); completion(true) }
        override fun removeHistory(url: String, completion: (Boolean) -> Unit) { visits.removeAll { it.url == url }; completion(true) }
        override fun readTabs() = tabs
        override fun readActiveId() = active
        override fun writeTabs(tabs: List<HiBrowserSavedTab>, activeId: Int) { this.tabs = tabs; active = activeId; writes++ }
    }
    private class Fake(private val tab: GeckoTabRegistry.Tab, val callback: (GeckoTabSnapshot) -> Unit) : GeckoManagedSession<Any> {
        val urls = mutableListOf<String>()
        var desktopEnabled = false
        var closed = false
        var fullscreenExits = 0
        override fun attach(view: Any) = Unit
        override fun detach() = Unit
        override fun load(url: String) { urls += url; callback(GeckoTabSnapshot(tab.id, tab.privateTab, url)) }
        override fun reload() = Unit
        override fun stop() = Unit
        override fun back() = Unit
        override fun forward() = Unit
        override fun exitFullScreen() { fullscreenExits++ }
        override fun purgeHistory() = Unit
        override fun setDesktop(enabled: Boolean) { desktopEnabled = enabled }
        override fun close() { closed = true }
    }

    @Test fun restoresTabsAndPersistsRegularUpdatesWithoutPrivateUrls() {
        val store = Store(listOf(HiBrowserSavedTab(4, "https://example.org", "Example", true)), 4)
        val sessions = mutableMapOf<Int, Fake>()
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback -> Fake(tab, callback).also { sessions[tab.id] = it } }
        assertEquals(4, coordinator.activeId)
        assertTrue(sessions.getValue(4).desktopEnabled)
        assertEquals(listOf("https://example.org"), sessions.getValue(4).urls)
        assertTrue(coordinator.open(true))
        val privateId = coordinator.activeId
        coordinator.load("https://private.example/secret")
        assertEquals(listOf(4), store.tabs.map { it.id })
        assertEquals(-1, store.active)
        assertFalse(store.tabs.toString().contains("private.example"))
        assertTrue(coordinator.select(4))
        coordinator.setDesktop(false)
        coordinator.load("https://example.org/other")
        assertEquals(4, store.active)
        assertEquals("https://example.org/other", store.tabs.single().url)
        assertFalse(store.tabs.single().desktop)
        assertTrue(coordinator.closeTab(privateId))
        coordinator.close()
        assertTrue(sessions.values.all { it.closed })
    }

    @Test fun ignoresLateCallbacksAndDoesNotPersistProgressOnlyChanges() {
        val store = Store()
        val sessions = mutableMapOf<Int, Fake>()
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback -> Fake(tab, callback).also { sessions[tab.id] = it } }
        val initialWrites = store.writes
        sessions.getValue(1).callback(GeckoTabSnapshot(1, false, loading = true, progress = 30))
        assertEquals(initialWrites, store.writes)
        assertTrue(coordinator.open(true))
        val id = coordinator.activeId
        val old = sessions.getValue(id)
        assertTrue(coordinator.closeTab(id))
        old.callback(GeckoTabSnapshot(id, true, "https://private.example"))
        assertFalse(coordinator.snapshots.containsKey(id))
        assertFalse(store.tabs.toString().contains("private.example"))
        coordinator.close()
    }

    @Test fun homeReplacesSessionAndIgnoresStaleCallbacks() {
        val store = Store()
        val sessions = mutableListOf<Fake>()
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback -> Fake(tab, callback).also(sessions::add) }
        coordinator.setDesktop(true)
        coordinator.load("https://example.org/page")
        val old = sessions.single()
        coordinator.home()
        assertTrue(old.closed)
        assertEquals(2, sessions.size)
        assertTrue(sessions.last().desktopEnabled)
        assertEquals("", coordinator.activeSnapshot.url)
        old.callback(GeckoTabSnapshot(1, false, "https://stale.example"))
        assertEquals("", coordinator.activeSnapshot.url)
        assertEquals("", store.tabs.single().url)
        coordinator.close()
    }

    @Test fun failedHomeKeepsOldSessionAndCallbacks() {
        val store = Store()
        var calls = 0
        lateinit var first: Fake
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback ->
            if (++calls > 1) error("creation failed")
            Fake(tab, callback).also { first = it }
        }
        coordinator.load("https://example.org")
        try { coordinator.home(); fail("expected failure") } catch (_: IllegalStateException) { }
        assertFalse(first.closed)
        first.callback(GeckoTabSnapshot(1, false, "https://example.org/next"))
        assertEquals("https://example.org/next", coordinator.activeSnapshot.url)
        assertEquals("https://example.org/next", store.tabs.single().url)
        coordinator.close()
    }

    @Test fun backAndForwardBetweenPopupAndOpenerKeepBothTabsOpen() {
        val coordinator = GeckoBrowserCoordinator<Any>(Store(), ::Fake)
        val opener = coordinator.activeId
        coordinator.setDesktop(true)
        coordinator.load("https://example.org/start")
        var child = -1
        val popup = coordinator.reservePopup(opener) { tab, callback ->
            child = tab.id
            Fake(tab, callback)
        } as Fake
        assertTrue(popup.desktopEnabled)
        val loading = GeckoLoadingState.start(GeckoTabSnapshot(child, false), "https://example.org/next")
        popup.callback(loading)
        assertEquals(opener, coordinator.activeId)
        popup.callback(loading.copy(awaitingFirstPaint = false))
        assertEquals(child, coordinator.activeId)
        assertTrue(coordinator.desktopMode())
        assertTrue(coordinator.canGoBack)
        // The page before this one is in the tab that opened it, so Back returns there.
        coordinator.back()
        assertEquals(opener, coordinator.activeId)
        assertEquals(1, coordinator.tabs.size)
        assertTrue(popup.closed)
        assertFalse(coordinator.canGoForward)
        coordinator.close()
    }

    @Test fun backOnTheFirstPageOfAnOwnTabShowsItsStartPageAndKeepsEveryTab() {
        val coordinator = GeckoBrowserCoordinator<Any>(Store(), ::Fake)
        val first = coordinator.activeId
        coordinator.load("https://example.org/first")
        assertTrue(coordinator.open(false))
        val second = coordinator.activeId
        coordinator.load("https://example.org/second")
        assertFalse(coordinator.canGoBack)
        coordinator.back()
        assertEquals(second, coordinator.activeId)
        assertEquals("", coordinator.activeSnapshot.url)
        assertEquals(listOf(first, second), coordinator.tabs.map { it.id })
        // An empty new tab has nothing to lose: Back returns to the page it was opened from.
        assertTrue(coordinator.canGoBack)
        coordinator.back()
        assertEquals(first, coordinator.activeId)
        assertEquals("https://example.org/first", coordinator.activeSnapshot.url)
        coordinator.close()
    }

    @Test fun backNeverClosesTabsRestoredFromLastTime() {
        val store = Store(listOf(HiBrowserSavedTab(1, "https://example.org/a", "A", false), HiBrowserSavedTab(2, "https://example.org/b", "B", false)), 2)
        val coordinator = GeckoBrowserCoordinator<Any>(store, ::Fake)
        coordinator.back()
        assertEquals(2, coordinator.activeId)
        assertEquals("", coordinator.activeSnapshot.url)
        assertFalse(coordinator.canGoBack)
        assertEquals(listOf(1, 2), coordinator.tabs.map { it.id })
        coordinator.close()
    }

    @Test fun backOnALinkOpenedInANewTabReturnsToThePageWithTheLink() {
        val coordinator = GeckoBrowserCoordinator<Any>(Store(), ::Fake)
        val page = coordinator.activeId
        coordinator.load("https://example.org/list")
        assertTrue(coordinator.open(false, fromPage = true))
        coordinator.load("https://example.org/item")
        assertEquals(page, coordinator.openerOfPage)
        assertTrue(coordinator.canGoBack)
        coordinator.back()
        assertEquals(page, coordinator.activeId)
        assertEquals("https://example.org/list", coordinator.activeSnapshot.url)
        coordinator.close()
    }

    @Test fun backBehindAFloatingVideoGoesThroughTheEarlierPagesAndKeepsTheVideoTab() {
        val coordinator = GeckoBrowserCoordinator<Any>(Store(), ::Fake)
        val video = coordinator.activeId
        coordinator.load("https://example.org/watch")
        assertTrue(coordinator.openBehindVideo(false, listOf("https://example.org/one", "https://example.org/two", "https://example.org/three")))
        val behind = coordinator.activeId
        assertEquals("https://example.org/three", coordinator.activeSnapshot.url)
        for (page in listOf("https://example.org/two", "https://example.org/one")) {
            assertTrue(coordinator.canGoBack)
            coordinator.back()
            assertEquals(page, coordinator.activeSnapshot.url)
        }
        assertFalse(coordinator.canGoBack)
        coordinator.back()
        assertEquals("", coordinator.activeSnapshot.url)
        assertFalse(coordinator.canGoBack)
        assertEquals(behind, coordinator.activeId)
        assertEquals(listOf(video, behind), coordinator.tabs.map { it.id })
        coordinator.close()
    }

    @Test fun clearedHistoryIsNotReachableWithBack() {
        val coordinator = GeckoBrowserCoordinator<Any>(Store(), ::Fake)
        coordinator.load("https://example.org/watch")
        assertTrue(coordinator.openBehindVideo(false, listOf("https://example.org/one", "https://example.org/two", "https://example.org/three")))
        coordinator.removeHistory("https://example.org/two") { }
        assertEquals(listOf("https://example.org/one"), coordinator.inheritedPages)
        coordinator.clearHistory { }
        assertTrue(coordinator.inheritedPages.isEmpty())
        coordinator.close()
    }

    @Test fun sensitiveUrlIsNotWrittenToStore() {
        val store = Store()
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback -> Fake(tab, callback) }
        coordinator.load("https://example.org/?access_token=secret")
        assertEquals("", store.tabs.single().url)
        coordinator.close()
    }
    @Test fun exitsFullscreenOnTheSelectedSessionOnly() {
        val sessions = mutableMapOf<Int, Fake>()
        val coordinator = GeckoBrowserCoordinator<Any>(Store()) { tab, callback -> Fake(tab, callback).also { sessions[tab.id] = it } }
        assertTrue(coordinator.open(false))
        val active = coordinator.activeId
        coordinator.exitFullScreen()
        assertEquals(1, sessions.getValue(active).fullscreenExits)
        assertEquals(0, sessions.filterKeys { it != active }.values.single().fullscreenExits)
        coordinator.close()
    }
    @Test fun onlySuccessfulNonPrivateNonSensitiveVisitsAreRecorded() {
        val store = Store()
        val sessions = mutableMapOf<Int, Fake>()
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback -> Fake(tab, callback).also { sessions[tab.id] = it } }
        val first = sessions.getValue(1)
        first.callback(GeckoTabSnapshot(1, false, "https://example.org", loading = true, progress = 20))
        assertTrue(store.visits.isEmpty())
        first.callback(GeckoTabSnapshot(1, false, "https://example.org", "Example", progress = 100))
        assertEquals(listOf(HiBrowserEntry("Example", "https://example.org")), store.visits)
        first.callback(GeckoTabSnapshot(1, false, "https://example.org", "Updated", progress = 100))
        assertEquals("Updated", store.visits.last().title)
        first.callback(GeckoTabSnapshot(1, false, "https://example.org/?code=secret", loading = true))
        first.callback(GeckoTabSnapshot(1, false, "https://example.org/?code=secret", progress = 100))
        assertEquals(2, store.visits.size)
        first.callback(GeckoTabSnapshot(1, false, "https://failed.example", loading = true))
        first.callback(GeckoTabSnapshot(1, false, "https://failed.example", error = GeckoPageError.NETWORK))
        assertEquals(2, store.visits.size)
        assertTrue(coordinator.open(true))
        val id = coordinator.activeId
        val privateSession = sessions.getValue(id)
        privateSession.callback(GeckoTabSnapshot(id, true, "https://private.example", loading = true))
        privateSession.callback(GeckoTabSnapshot(id, true, "https://private.example", progress = 100))
        assertEquals(2, store.visits.size)
        coordinator.close()
    }
    @Test fun cancelledNavigationAtFullProgressDoesNotRecordVisit() {
        val store = Store()
        lateinit var fake: Fake
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, callback -> Fake(tab, callback).also { fake = it } }
        val loading = GeckoTabSnapshot(1, false, "https://example.org", loading = true, progress = 100)
        fake.callback(loading)
        fake.callback(GeckoLoadingState.cancel(loading))
        assertTrue(store.visits.isEmpty())
        coordinator.close()
    }
    @Test fun clearHistorySuppressesLateCompletionAndTitleUntilNextLoad() {
        val store = Store()
        lateinit var session: Fake
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, changed -> Fake(tab, changed).also { session = it } }
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", loading = true))
        var completed = false
        coordinator.clearHistory { completed = it }
        assertTrue(completed)
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", "Late", progress = 100))
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", "Later", progress = 100))
        assertTrue(store.visits.isEmpty())
        session.callback(GeckoTabSnapshot(1, false, "https://example.org/next", loading = true))
        session.callback(GeckoTabSnapshot(1, false, "https://example.org/next", "Next", progress = 100))
        assertEquals(listOf(HiBrowserEntry("Next", "https://example.org/next")), store.visits)
        coordinator.close()
    }

    @Test fun deletingCurrentHistoryEntrySuppressesLateTitleUntilNextLoad() {
        val store = Store()
        lateinit var session: Fake
        val coordinator = GeckoBrowserCoordinator<Any>(store) { tab, changed -> Fake(tab, changed).also { session = it } }
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", loading = true))
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", "First", progress = 100))
        assertEquals(1, store.visits.size)
        coordinator.removeHistory("https://example.org") { assertTrue(it) }
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", "Late", progress = 100))
        assertTrue(store.visits.isEmpty())
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", loading = true))
        session.callback(GeckoTabSnapshot(1, false, "https://example.org", "Returned", progress = 100))
        assertEquals("Returned", store.visits.single().title)
        coordinator.close()
    }

}
