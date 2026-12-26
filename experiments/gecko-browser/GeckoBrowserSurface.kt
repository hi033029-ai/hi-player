package com.example.browser.gecko

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.mozilla.geckoview.GeckoView

internal object GeckoTabPreviews {
    val views = java.util.WeakHashMap<GeckoTabController<GeckoView>, java.lang.ref.WeakReference<GeckoView>>()

    /**
     * Pictures the page on screen for its tab card. Gecko refuses while the page's window isn't
     * ready, and gives an empty picture before the page is drawn, so a failed try is repeated
     * [retries] times for as long as that page stays on screen.
     */
    fun capture(controller: GeckoTabController<GeckoView>, url: String, retries: Int = 3, urlOf: (Int) -> String?) {
        val view = views[controller]?.get() ?: return
        val id = controller.activeId
        if (!isWebPage(url) || urlOf(id) != url || controller.tabs.none { it.id == id && !it.privateTab }) return
        fun again() {
            if (retries > 0) view.postDelayed({
                if (controller.activeId == id) capture(controller, url, retries - 1, urlOf)
            }, 500)
        }
        if (view.width <= 0 || view.height <= 0 || !view.isAttachedToWindow) return again()
        runCatching {
            view.capturePixels().accept({ bitmap ->
                val picture = bitmap?.let { runCatching { shrink(it) }.getOrNull() }
                // The tab may no longer be the one on screen: the picture is still of its page.
                if (picture == null) again()
                else if (urlOf(id) == url) com.example.ui.screens.WebPagePreviews.store(view.context, id, url, picture)
            }, { again() })
        }.onFailure { again() }
    }

    /** Any address of a website without a sign-in in it. Stricter checks refuse ones that sites really use. */
    fun isWebPage(url: String) = (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) &&
        '@' !in url.substringAfter("://").substringBefore('/')

    /** A card-sized copy, or null when nothing was drawn yet. */
    private fun shrink(full: android.graphics.Bitmap): android.graphics.Bitmap? {
        // The page fills the picture; a see-through copy would leave the card looking empty.
        full.setHasAlpha(false)
        val width = minOf(360, full.width)
        val height = (full.height.toLong() * width / full.width).toInt().coerceIn(1, 800)
        val small = android.graphics.Bitmap.createScaledBitmap(full, width, height, true)
        if (small !== full) full.recycle()
        val row = IntArray(width)
        val rows = (0 until height).asSequence().map { y -> small.getPixels(row, 0, width, 0, y, width, 1); row }
        return small.takeUnless { isPlain(rows) }
    }

    /** One colour all over: a page that hasn't drawn anything. */
    fun isPlain(rows: Sequence<IntArray>): Boolean {
        var first: Int? = null
        return rows.all { row -> row.all { pixel -> pixel == (first ?: pixel.also { first = it }) } }
    }
}

/** View host only: tab chrome, settings, error UI and feature parity remain with the caller. */
@Composable
internal fun GeckoBrowserSurface(controller: GeckoTabController<GeckoView>, modifier: Modifier = Modifier) {
    val surfaceColor = com.example.ui.theme.LocalHiPalette.current.background.toArgb()
    AndroidView(
        modifier = modifier,
        factory = { context ->
            GeckoView(context).also { view ->
                GeckoTabPreviews.views[controller] = java.lang.ref.WeakReference(view)
                controller.attach(view)
                var previousY: Float? = null
                view.setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { previousY = event.y; controller.scrollChrome.endGesture() }
                        MotionEvent.ACTION_MOVE -> {
                            if (event.pointerCount == 1) {
                                previousY?.let { y -> controller.scrollChrome.onScroll(y - event.y) }
                                previousY = event.y
                            } else {
                                previousY = null
                                controller.scrollChrome.endGesture()
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            previousY = null
                            controller.scrollChrome.endGesture()
                        }
                    }
                    // Observation only: Gecko receives the original event and owns all gestures.
                    false
                }
            }
        },
        update = { view -> view.setBackgroundColor(surfaceColor); controller.attach(view) },
        onRelease = { view -> controller.detach(view); controller.scrollChrome.endGesture() },
    )
}
