package com.example.browser.gecko

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.ui.screens.HiBrowserStore
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

/** The host owns the coordinator across UI reattachments and closes it when the browser exits. */
internal fun createGeckoBrowserCoordinator(
    context: Context,
    store: HiBrowserStore,
    navigationPolicy: (Int, Boolean) -> GeckoNavigationPolicy,
    onNavigationDecision: (Int, GeckoNavigationDecision) -> Unit,
    promptDelegate: GeckoSession.PromptDelegate,
    permissionDelegate: GeckoSession.PermissionDelegate,
    onCloseRequested: (Int) -> Unit,
    onExternalResponse: (Int, GeckoDownloadOffer) -> Unit,
    onContextLink: (Int, String?, String?) -> Unit,
    requestPopupReview: (Int, String, String, (Boolean) -> Unit) -> Unit = { _, _, _, finish -> finish(false) },
): GeckoBrowserCoordinator<GeckoView> {
    val siteRules = context.getSharedPreferences("gecko_popup_sites", Context.MODE_PRIVATE)
    lateinit var coordinator: GeckoBrowserCoordinator<GeckoView>
    // The navigation delegate owns top-level decisions, including explicit site rules.
    fun explicitDocumentBlock(url: String): Boolean {
        if (GeckoPopupPolicy.isChallenge(url) || !store.adBlock || !GeckoFeatureBridge.validWebUrl(url) ||
            com.example.auth.SecureWebSessions.isGoogleAuthentication(url)) return false
        val host = android.net.Uri.parse(url).host
        return com.example.ui.screens.BrowserAdvancedRules.decision(host, host) == true
    }
    fun advertising(url: String, openerPage: String): Boolean = GeckoFeatureBridge.validWebUrl(url) &&
        !GeckoPopupPolicy.isChallenge(url) &&
        !com.example.auth.SecureWebSessions.isGoogleAuthentication(url) &&
        (android.net.Uri.parse(url).host.orEmpty().let { it.equals("werefilledwit.org", true) || it.endsWith(".werefilledwit.org", true) } || explicitDocumentBlock(url) || com.example.ui.screens.HiBrowserFilterEngine.shouldBlock(
            android.net.Uri.parse(url), store.adBlock, android.net.Uri.parse(openerPage).host, true))
    // A tap on a link opens that link and nothing else. A window to a third site fired by the same
    // tap is an ad script hijacking it; the link's own tab is still allowed.
    fun hijacksTap(session: GeckoSession, target: String, page: String): Boolean =
        !GeckoPopupPolicy.isChallenge(target) && !com.example.auth.SecureWebSessions.isGoogleAuthentication(target) &&
            GeckoFeatureBridge.hijacksTappedLink(session, target, page)
    fun createTab(tab: GeckoTabRegistry.Tab, changed: (GeckoTabSnapshot) -> Unit, open: Boolean,
                  openerPage: String = "", approvedInitialTarget: String? = null,
                  blankSearch: GeckoSearchIntent? = null): GeckoManagedTab {
        lateinit var owned: GeckoManagedTab
        
        var selectedOrigin = openerPage
        var promptTicket: Triple<String, String, Long>? = null
        var promptedBySearch = false
        // A window opened blank for a search still has to go to that search.
        var searchToReach = blankSearch
        var lastOpenedAt = -2000L
        fun siteRule(page: String) = if (tab.privateTab) "default" else siteRules.getString(android.net.Uri.parse(page).host.orEmpty(), "default")
        owned = GeckoManagedTab(
            context = context.applicationContext,
            tab = tab,
            desktop = false,
            onChanged = changed,
            navigationPolicy = navigationPolicy(tab.id, tab.privateTab).withPopupOpener(openerPage),
            onNavigationDecision = { decision ->
                // Defer until construction finishes and reject callbacks from replaced/closed sessions.
                Handler(Looper.getMainLooper()).post {
                    if (coordinator.controller.isSession(tab.id, owned)) {
                        val active = coordinator.activeId
                        if (tab.id == active) {
                            onNavigationDecision(tab.id, decision)
                        } else if (decision is GeckoNavigationDecision.SecureSignIn &&
                            coordinator.pendingPopupOpener(tab.id) == active
                        ) {
                            onNavigationDecision(active, decision.copy(userGesture = false))
                            coordinator.closeTab(tab.id)
                        }
                    }
                }
            },
            promptDelegate = promptDelegate,
            openWhenCreated = open,
            allowPopupPrompt = { target, finish ->
                val page = coordinator.snapshots[tab.id]?.url.orEmpty()
                val flagged = advertising(target, page)
                val rule = siteRule(page)
                val search = GeckoFeatureBridge.searchOpening(owned.engine.session, target, page)
                val hijacked = store.popupBlock && rule != "allow" && search == null && hijacksTap(owned.engine.session, target, page)
                val tapped = GeckoFeatureBridge.consumeDownloadClick(owned.engine.session, page, target, store.popupBlock)
                val trusted = tapped || rule == "allow" || !store.popupBlock
                val allow = coordinator.activeId == tab.id && !flagged && !hijacked && rule != "block" &&
                    (trusted || search != null)
                promptedBySearch = !trusted
                promptTicket = if (allow) Triple(page, target, android.os.SystemClock.elapsedRealtime()) else null
                GeckoFeatureBridge.notePopupRequest(owned.engine.session, target, allow)
                finish(allow)
            },
            onPopupRequested = { target ->
                val page = coordinator.snapshots[tab.id]?.url.orEmpty()
                val result = GeckoResult<GeckoSession>()
                fun finish(approved: Boolean, approvedTarget: String?, blankSearch: GeckoSearchIntent?) {
                    if (!approved || !coordinator.controller.isSession(tab.id, owned) ||
                        coordinator.snapshots[tab.id]?.url != page) {
                        result.complete(null)
                        return
                    }
                    val child = try {
                        coordinator.reservePopup(tab.id) { popup, callback ->
                            createTab(popup, callback, false, page, approvedTarget, blankSearch)
                        } as? GeckoManagedTab
                    } catch (error: Exception) {
                        result.completeExceptionally(error)
                        return
                    }
                    if (child != null) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            if (coordinator.isPopupSession(child.tab.id, child) && !child.engine.session.isOpen) coordinator.closeTab(child.tab.id)
                        }, 30_000)
                    }
                    result.complete(child?.engine?.session?.takeUnless { it === owned.engine.session || it.isOpen })
                }
                val flagged = advertising(target, page)
                val now = android.os.SystemClock.elapsedRealtime()
                val ticket = promptTicket
                promptTicket = null
                val reviewed = ticket != null && ticket.first == page && ticket.second == target && now - ticket.third in 0L..1000L
                val rule = siteRule(page)
                val search = GeckoFeatureBridge.searchOpening(owned.engine.session, target, page)
                val hijacked = store.popupBlock && rule != "allow" && search == null && hijacksTap(owned.engine.session, target, page)
                val tapped = GeckoFeatureBridge.consumeDownloadClick(owned.engine.session, page, target, true)
                val activated = owned.engine.consumeWindowGesture(target)
                val trusted = (reviewed && !promptedBySearch) || tapped || activated || rule == "allow" || !store.popupBlock
                val allow = coordinator.activeId == tab.id && !flagged && !hijacked && rule != "block" && now - lastOpenedAt >= 1000L &&
                    (trusted || search != null)
                if (allow) {
                    lastOpenedAt = now
                    if (search != null) GeckoFeatureBridge.finishSearch(owned.engine.session)
                }
                GeckoFeatureBridge.notePopupRequest(owned.engine.session, target, allow)
                finish(allow, target, search.takeIf { !trusted && target == "about:blank" })
                result
            },
            onFailedDocument = { destination ->
                val opener = coordinator.pendingPopupOpener(tab.id)
                if (opener != null && advertising(destination, openerPage)) {
                    Handler(Looper.getMainLooper()).post {
                        if (coordinator.isPopupSession(tab.id, owned) && coordinator.pendingPopupOpener(tab.id) == opener)
                            coordinator.closeTab(tab.id)
                    }
                }
            },
            approveChildNavigation = review@{ target, gesture ->
                if (target == "about:blank" || target.isEmpty()) return@review null
                if (openerPage.isEmpty()) {
                    // A regular tab: block explicit site rules, and stop scripts from
                    // hijacking the page to a filtered ad host. A tapped link still opens.
                    val current = coordinator.snapshots[tab.id]?.url.orEmpty()
                    val hijack = !gesture && store.popupBlock && current.isNotEmpty() && advertising(target, current)
                    return@review if (explicitDocumentBlock(target) || hijack) GeckoResult.deny() else null
                }
                fun closeChild() {
                    Handler(Looper.getMainLooper()).post {
                        if (coordinator.isPopupSession(tab.id, owned)) coordinator.closeTab(tab.id)
                    }
                }
                val expected = searchToReach
                searchToReach = null
                if (advertising(target, selectedOrigin) || (expected != null && !expected.opens(target))) {
                    closeChild()
                    return@review GeckoResult.deny()
                }
                // This tab already passed the tap/popup gate, and every hop above is
                // checked against the ad filters. Download hosts (HubCloud, HubDrive and
                // similar) chain several cross-site script redirects; asking about each
                // hop showed a notice and closed the tab when it timed out.
                selectedOrigin = target
                null
            },
            onCloseRequested = {
                if (coordinator.isPopup(tab.id)) coordinator.closeTab(tab.id) else onCloseRequested(tab.id)
            },
            onExternalResponse = { offer ->
                val opener = coordinator.pendingPopupOpener(tab.id)
                val source = if (opener == coordinator.activeId) coordinator.controller.activeSession() as? GeckoManagedTab else owned
                source?.let { GeckoFeatureBridge.mediaCommand(it.engine.session, "generate-finished") }
                onExternalResponse(tab.id, offer)
            },
            permissionDelegate = permissionDelegate,
            onContextLink = { link, image ->
                Handler(Looper.getMainLooper()).post {
                    if (coordinator.controller.isSession(tab.id, owned)) onContextLink(tab.id, link, image)
                }
            },
        )
        return owned
    }
    coordinator = GeckoBrowserCoordinator(GeckoHiBrowserTabStore(store)) { tab, changed -> createTab(tab, changed, true) }
    return coordinator
}
