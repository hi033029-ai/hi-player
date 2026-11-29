package com.example.browser.gecko

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.ui.screens.HiBrowserStore
import org.mozilla.geckoview.AllowOrDeny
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
    fun createTab(tab: GeckoTabRegistry.Tab, changed: (GeckoTabSnapshot) -> Unit, open: Boolean,
                  openerPage: String = "", approvedInitialTarget: String? = null): GeckoManagedTab {
        lateinit var owned: GeckoManagedTab
        
        var initialApproval = approvedInitialTarget
        var selectedOrigin = openerPage
        var promptTicket: Triple<String, String, Long>? = null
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
                val tapped = GeckoFeatureBridge.consumeDownloadClick(owned.engine.session, page, target, store.popupBlock)
                val rule = siteRule(page)
                val allow = coordinator.activeId == tab.id && !flagged && rule != "block" &&
                    (tapped || rule == "allow" || !store.popupBlock)
                promptTicket = if (allow) Triple(page, target, android.os.SystemClock.elapsedRealtime()) else null
                finish(allow)
            },
            onPopupRequested = { target ->
                val page = coordinator.snapshots[tab.id]?.url.orEmpty()
                val result = GeckoResult<GeckoSession>()
                fun finish(approved: Boolean, approvedTarget: String?) {
                    if (!approved || !coordinator.controller.isSession(tab.id, owned) ||
                        coordinator.snapshots[tab.id]?.url != page) {
                        result.complete(null)
                        return
                    }
                    val child = try {
                        coordinator.reservePopup(tab.id) { popup, callback ->
                            createTab(popup, callback, false, page, approvedTarget)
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
                val tapped = GeckoFeatureBridge.consumeDownloadClick(owned.engine.session, page, target, true)
                val activated = owned.engine.consumeWindowGesture(target)
                val rule = siteRule(page)
                val allow = coordinator.activeId == tab.id && !flagged && rule != "block" && now - lastOpenedAt >= 1000L &&
                    (reviewed || tapped || activated || rule == "allow" || !store.popupBlock)
                if (allow) lastOpenedAt = now
                finish(allow, target)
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
                if (openerPage.isEmpty()) return@review if (explicitDocumentBlock(target)) GeckoResult.deny() else null
                fun closeChild() {
                    Handler(Looper.getMainLooper()).post {
                        if (coordinator.isPopupSession(tab.id, owned)) coordinator.closeTab(tab.id)
                    }
                }
                val direct = initialApproval == target
                initialApproval = null
                if (advertising(target, selectedOrigin)) {
                    closeChild()
                    return@review GeckoResult.deny()
                }
                if (direct || gesture || !store.popupBlock || GeckoPopupPolicy.isChallenge(target) ||
                    GeckoPopupPolicy.allowsAutomaticHop(selectedOrigin, target)) {
                    selectedOrigin = target
                    return@review null
                }
                val reviewer = coordinator.pendingPopupOpener(tab.id) ?: tab.id
                val result = GeckoResult<AllowOrDeny>()
                requestPopupReview(reviewer, target, "Review cross-site redirect") { approved ->
                    val current = coordinator.isPopupSession(tab.id, owned)
                    if (approved && current) selectedOrigin = target
                    result.complete(if (approved && current) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                    if (!approved && current) closeChild()
                }
                result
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
