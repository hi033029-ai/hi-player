package com.example.browser.gecko

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import com.example.ui.screens.HiBrowserEntry
import com.example.ui.screens.HiBrowserStore
import java.util.concurrent.Executor
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import com.example.ui.screens.HiBrowserSavedTab

/** Small boundary for the existing tab store; never stores a private Gecko session. */
internal interface GeckoTabStore {
    fun readTabs(): List<HiBrowserSavedTab>
    fun readActiveId(): Int
    fun opensStartPage(): Boolean = false
    fun writeTabs(tabs: List<HiBrowserSavedTab>, activeId: Int)
    fun recordVisit(entry: HiBrowserEntry)
    fun clearHistory(completion: (Boolean) -> Unit)
    fun removeHistory(url: String, completion: (Boolean) -> Unit)
}

internal class GeckoHiBrowserTabStore(private val store: HiBrowserStore, private val executor: Executor = historyExecutor) : GeckoTabStore {
    override fun readTabs() = store.savedTabs()
    override fun readActiveId() = store.savedActiveTabId
    override fun opensStartPage() = store.openStartPage
    override fun writeTabs(tabs: List<HiBrowserSavedTab>, activeId: Int) = store.saveTabs(tabs, activeId)
    override fun recordVisit(entry: HiBrowserEntry) { executor.execute { runCatching { store.addHistory(entry) } } }
    override fun clearHistory(completion: (Boolean) -> Unit) {
        // FIFO executor ensures writes queued before the clear cannot resurrect old history.
        executor.execute {
            val success = runCatching { store.clearHistoryAndWait() }.getOrDefault(false)
            Handler(Looper.getMainLooper()).post { completion(success) }
        }
    }
    override fun removeHistory(url: String, completion: (Boolean) -> Unit) {
        executor.execute {
            val success = runCatching { store.removeHistory(url) }.isSuccess
            Handler(Looper.getMainLooper()).post { completion(success) }
        }
    }
    private companion object {
        val historyExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "gecko-history").apply { isDaemon = true } }
    }
}

/**
 * Screen-independent tab owner. The caller owns and closes it on the main thread, not on each
 * Compose view detach. Pages and private state live in memory until their tabs are closed.
 * Snapshot callbacks must be delivered on the main thread.
 */
internal class GeckoBrowserCoordinator<View : Any>(
    private val store: GeckoTabStore,
    private val createSession: (GeckoTabRegistry.Tab, (GeckoTabSnapshot) -> Unit) -> GeckoManagedSession<View>,
) : AutoCloseable {
    val snapshots = mutableStateMapOf<Int, GeckoTabSnapshot>()
    private val desktop = mutableMapOf<Int, Boolean>()
    private val lastRecordedUrl = mutableMapOf<Int, String>()
    /** Pages of recently closed tabs, for "Reopen closed tab". Kept in memory only. */
    private val closedPages = ArrayDeque<String>()
    private val pendingPopups = mutableSetOf<Int>()
    private val popupForward = mutableMapOf<Int, Int>()
    private val popupIds = mutableSetOf<Int>()
    /** Tabs opened from another tab since the browser started: Back on their start page returns there. */
    private val openedHere = mutableSetOf<Int>()
    /** Tabs that began on a page another tab opened: their first page has nothing before it but that tab. */
    private val openedOnPage = mutableSetOf<Int>()
    /** Addresses to go back to once a tab's own history runs out, oldest first. In memory only. */
    private val earlierPages = mutableMapOf<Int, List<String>>()
    private val suppressHistoryUntilNextLoad = mutableSetOf<Int>()
    private val generations = mutableMapOf<Int, Long>()
    private var nextGeneration = 0L
    private var ready = false
    private var closed = false
    private var lastSaved: GeckoTabPersistence.Saved? = null
    var revision by mutableIntStateOf(0)
        private set
    val controller: GeckoTabController<View>
    val tabs get() = controller.tabs
    val activeId get() = controller.activeId
    val activeSnapshot get() = snapshots[activeId] ?: GeckoTabSnapshot(activeId, tabs.single { it.id == activeId }.privateTab)

    init {
        val restored = GeckoTabPersistence.restore(store.readTabs(), store.readActiveId())
            .let { if (store.opensStartPage()) GeckoTabPersistence.onStartPage(it) else it }
        restored.tabs.forEach { tab ->
            val state = restored.states.getValue(tab.id)
            snapshots[tab.id] = GeckoTabSnapshot(tab.id, false, state.url, state.title)
            desktop[tab.id] = state.desktop
        }
        controller = GeckoTabController(restored.tabs, restored.activeId, restored.states) { tab ->
            if (!snapshots.containsKey(tab.id)) snapshots[tab.id] = GeckoTabSnapshot(tab.id, tab.privateTab)
            val previous = generations[tab.id]
            val generation = ++nextGeneration
            generations[tab.id] = generation
            try {
                createSession(tab) { snapshot ->
                    if (snapshot.id == tab.id && generations[tab.id] == generation) onSnapshot(snapshot)
                }
            } catch (error: Exception) {
                if (previous == null) generations.remove(tab.id) else generations[tab.id] = previous
                throw error
            }
        }
        ready = true
        persist()
    }

    private fun onSnapshot(snapshot: GeckoTabSnapshot) {
        if (closed) return
        val previous = snapshots[snapshot.id]
        // Ignore late callbacks from closed sessions. During initialization all restored IDs
        // are already known; a new tab is registered before its session factory is invoked.
        if (previous == null || previous.privateTab != snapshot.privateTab) return
        snapshots[snapshot.id] = snapshot
        // Gecko opens a reserved child after the onNewSession callback returns. Do not
        // A redirect can fail or become a download before it produces a document.
        // Keep the opener visible until the child paints or finishes loading.
        val painted = previous.awaitingFirstPaint && !snapshot.awaitingFirstPaint && snapshot.loading
        val finished = previous.loading && !snapshot.loading && snapshot.progress == 100
        if (ready && (painted || finished) && snapshot.error == null && snapshot.url.isNotBlank() && snapshot.url != "about:blank") {
            val opener = if (pendingPopups.remove(snapshot.id)) openerOf(snapshot.id) else null
            if (opener != null && activeId == opener) select(snapshot.id)
        }
        if (snapshot.loading && !previous.loading) suppressHistoryUntilNextLoad.remove(snapshot.id)
        if (snapshot.loading || snapshot.error != null) lastRecordedUrl.remove(snapshot.id)
        if (ready && !snapshot.privateTab && snapshot.id !in suppressHistoryUntilNextLoad && !snapshot.loading && snapshot.error == null) {
            val completed = previous.loading && snapshot.progress == 100
            val updatedTitle = lastRecordedUrl[snapshot.id] == snapshot.url && previous.title != snapshot.title
            val safeUrl = GeckoTabPersistence.safeUrl(snapshot.url)
            if ((completed || updatedTitle) && safeUrl.isNotEmpty()) {
                val title = snapshot.title.take(500).takeUnless { it.isBlank() || it == "New tab" } ?: safeUrl
                store.recordVisit(HiBrowserEntry(title, safeUrl))
                lastRecordedUrl[snapshot.id] = safeUrl
            }
        }
        if (ready && (previous.url != snapshot.url || previous.title != snapshot.title)) persist()
    }

    /** [fromPage]: the caller loads a link of the current page in the new tab straight away. */
    fun open(privateTab: Boolean, fromPage: Boolean = false): Boolean {
        check(!closed)
        val before = controller.tabs.map { it.id }.toSet()
        try { controller.open(privateTab) } catch (error: Exception) {
            snapshots.keys.filter { it !in before }.toList().forEach { snapshots.remove(it); generations.remove(it) }
            throw error
        } ?: return false
        openedHere.add(activeId)
        if (fromPage) openedOnPage.add(activeId)
        revision++
        persist()
        return true
    }
    /** The active tab's [earlierPages]. */
    val inheritedPages: List<String> get() = earlierPages[activeId].orEmpty()
    /** The tab whose page opened the active one, while Back would still return to it. */
    val openerOfPage: Int? get() = if (activeId in openedOnPage) popupOpener() else null
    /**
     * Shows the last of [pages], oldest first, in a new tab while the current tab keeps playing its
     * video. Back then goes through the others, as it would have in the video's tab.
     */
    fun openBehindVideo(privateTab: Boolean, pages: List<String>): Boolean {
        if (!open(privateTab)) return false
        // Back must not lead to the video again: it is still on screen, in its floating window.
        openedHere.remove(activeId)
        if (pages.size > 1) earlierPages[activeId] = pages.dropLast(1)
        pages.lastOrNull()?.let(::load)
        return true
    }
    /** Reserves an unopened background child. The factory must not open or load it. */
    fun reservePopup(openerId: Int, factory: (GeckoTabRegistry.Tab, (GeckoTabSnapshot) -> Unit) -> GeckoManagedSession<View>): GeckoManagedSession<View>? {
        check(!closed)
        if (tabs.size >= GeckoTabRegistry.MAX_TABS) {
            pendingPopups.firstOrNull { it != activeId && it != openerId && snapshots[it]?.loadFailed == true }
                ?.let(::closeTab)
        }
        val before = controller.tabs.map { it.id }.toSet()
        val openerDesktop = desktop[openerId] == true
        val reserved = try {
            controller.reservePopup(openerId) { tab ->
                snapshots[tab.id] = GeckoTabSnapshot(tab.id, tab.privateTab)
                val generation = ++nextGeneration
                generations[tab.id] = generation
                factory(tab) { snapshot ->
                    if (snapshot.id == tab.id && generations[tab.id] == generation) onSnapshot(snapshot)
                }
            }
        } catch (error: Exception) {
            snapshots.keys.filter { it !in before }.toList().forEach { snapshots.remove(it); generations.remove(it) }
            throw error
        } ?: return null
        if (openerDesktop) {
            reserved.second.setDesktop(true)
            desktop[reserved.first.id] = true
        }
        popupIds.add(reserved.first.id)
        openedHere.add(reserved.first.id)
        openedOnPage.add(reserved.first.id)
        pendingPopups.add(reserved.first.id)
        revision++
        persist()
        return reserved.second
    }
    fun pendingPopupOpener(id: Int): Int? = openerOf(id)?.takeIf { id in pendingPopups }

    fun isPopup(id: Int): Boolean = !closed && id in popupIds
    fun isPopupSession(id: Int, session: GeckoManagedSession<View>): Boolean = isPopup(id) && controller.isSession(id, session)
    fun select(id: Int): Boolean {
        check(!closed)
        if (!controller.select(id)) return false
        pendingPopups.remove(id)
        revision++
        persist()
        return true
    }
    fun closeTab(id: Int): Boolean {
        check(!closed)
        val closing = snapshots[id]
        if (!controller.closeTab(id)) return false
        // Private tabs, and windows a page opened that were never looked at, can't be brought back.
        val address = if (closing == null || closing.privateTab || id in pendingPopups) "" else GeckoTabPersistence.safeUrl(closing.url)
        if (address.isNotEmpty()) {
            closedPages.addLast(address)
            if (closedPages.size > 10) closedPages.removeFirst()
        }
        snapshots.remove(id)
        desktop.remove(id)
        lastRecordedUrl.remove(id)
        pendingPopups.remove(id)
        popupForward.remove(id)
        popupForward.values.removeAll { it == id }
        popupIds.remove(id)
        openedHere.remove(id)
        openedOnPage.remove(id)
        earlierPages.remove(id)
        suppressHistoryUntilNextLoad.remove(id)
        generations.remove(id)
        revision++
        persist()
        return true
    }
    val canReopenTab: Boolean get() = closedPages.isNotEmpty()
    /** Brings back the page of the tab closed last. [here] uses the open tab, when it is an empty start page. */
    fun reopenTab(here: Boolean): Boolean {
        check(!closed)
        val address = closedPages.lastOrNull() ?: return false
        if (!here && !open(false)) return false
        closedPages.removeLast()
        load(address)
        revision++
        return true
    }
    /** Home starts a fresh session so the previous page is not retained as hidden history. */
    fun home() {
        check(!closed)
        val tab = tabs.single { it.id == activeId }
        val previousGeneration = generations[tab.id]
        val previousSnapshot = snapshots[tab.id]
        try { controller.resetActive() } catch (error: Exception) {
            if (previousGeneration == null) generations.remove(tab.id) else generations[tab.id] = previousGeneration
            if (previousSnapshot == null) snapshots.remove(tab.id) else snapshots[tab.id] = previousSnapshot
            throw error
        }
        controller.setDesktop(desktop[tab.id] ?: false)
        lastRecordedUrl.remove(tab.id)
        openedOnPage.remove(tab.id)
        earlierPages.remove(tab.id)
        snapshots[tab.id] = GeckoTabSnapshot(tab.id, tab.privateTab)
        revision++
        persist()
    }
    /** Clears local history in the same ordered queue as pending visit writes. */
    fun clearHistory(completion: (Boolean) -> Unit) {
        check(!closed)
        // A late title or completion callback for the current page must not recreate
        // an entry the user just cleared. The next new navigation can be recorded.
        suppressHistoryUntilNextLoad.addAll(controller.tabs.map { it.id })
        lastRecordedUrl.clear()
        closedPages.clear()
        earlierPages.clear()
        store.clearHistory(completion)
    }
    fun removeHistory(url: String, completion: (Boolean) -> Unit) {
        check(!closed)
        snapshots.values.filter { it.url == url }.forEach { suppressHistoryUntilNextLoad.add(it.id); lastRecordedUrl.remove(it.id) }
        closedPages.removeAll { it == url }
        earlierPages.keys.toList().forEach { id ->
            val left = earlierPages.getValue(id).filterNot { it == url }
            if (left.isEmpty()) earlierPages.remove(id) else earlierPages[id] = left
        }
        store.removeHistory(url, completion)
    }
    fun load(url: String) {
        check(!closed)
        popupForward.remove(activeId)
        controller.load(url)
    }
    fun reload() { check(!closed); controller.reload() }
    fun stop() { check(!closed); controller.stop() }
    private fun openerOf(id: Int): Int? = tabs.firstOrNull { it.id == id }?.openerId
    private fun popupOpener(): Int? = openerOf(activeId)
    /** Closing the active tab is the way back: a link's tab on its first page, or a new tab still empty. */
    private val backClosesTab get() = popupOpener() != null &&
        (activeId in openedOnPage || (activeId in openedHere && activeSnapshot.url.isBlank()))
    /** An earlier page or tab to return to. Without one, Back on a page still leads to the start page. */
    val canGoBack get() = activeSnapshot.canGoBack || earlierPages[activeId] != null || backClosesTab
    val canGoForward get() = activeSnapshot.canGoForward || popupForward.containsKey(activeId)

    fun back() {
        check(!closed)
        val earlier = inheritedPages
        when {
            activeSnapshot.canGoBack -> controller.back()
            earlier.isNotEmpty() -> {
                val id = activeId
                // A fresh session, so the page being left isn't "back" from the one before it.
                home()
                if (earlier.size > 1) earlierPages[id] = earlier.dropLast(1)
                load(earlier.last())
            }
            backClosesTab -> closeTab(activeId)
            // The tab's first page was opened from its start page. Never close a tab the user opened.
            else -> home()
        }
    }

    fun forward() {
        check(!closed)
        if (activeSnapshot.canGoForward) {
            controller.forward()
            return
        }
        val opener = activeId
        val child = popupForward[opener] ?: return
        if (select(child)) popupForward.remove(opener)
    }
    fun exitFullScreen() { check(!closed); controller.exitFullScreen() }
    fun desktopMode(): Boolean = desktop[activeId] ?: false
    fun setDesktop(enabled: Boolean) {
        check(!closed)
        controller.setDesktop(enabled)
        desktop[activeId] = enabled
        revision++
        persist()
    }

    private fun persist() {
        if (!ready || closed) return
        val states = controller.tabs.associate { tab ->
            val snapshot = snapshots[tab.id] ?: GeckoTabSnapshot(tab.id, tab.privateTab)
            tab.id to GeckoTabPersistence.DisplayState(snapshot.url, snapshot.title, desktop[tab.id] ?: false)
        }
        val saved = GeckoTabPersistence.save(controller.tabs, controller.activeId, states)
        if (saved != lastSaved) {
            store.writeTabs(saved.tabs, saved.activeId)
            lastSaved = saved
        }
    }

    override fun close() {
        if (closed) return
        persist()
        closed = true
        controller.close()
        snapshots.clear()
        desktop.clear()
        lastRecordedUrl.clear()
        closedPages.clear()
        pendingPopups.clear()
        popupForward.clear()
        popupIds.clear()
        suppressHistoryUntilNextLoad.clear()
        generations.clear()
    }
}
