package com.example.browser.gecko

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.mozilla.geckoview.GeckoView

/**
 * A video tab kept playing in a small window while another tab is browsed.
 * The tab's own session is shown here; tapping the window returns to that tab.
 */
@Composable
internal fun GeckoFloatingVideo(
    tab: GeckoManagedTab,
    playing: Boolean,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val controls = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = .55f), contentColor = Color.White)
    Box(modifier.size(width = 224.dp, height = 126.dp).shadow(8.dp, shape).clip(shape).background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                GeckoView(context).also { view ->
                    runCatching {
                        tab.engine.attach(view)
                        tab.engine.setHostActive(true)
                        GeckoFeatureBridge.mediaCommand(tab.engine.session, "float-enter")
                    }
                }
            },
            // Returning to the tab moves its session to the main view first; leave that alone.
            onRelease = { view -> if (view.session === tab.engine.session) tab.engine.detach() },
        )
        // Taps reach these controls rather than the page underneath.
        Box(Modifier.fillMaxSize().clickable(onClickLabel = "Return to video", onClick = onExpand))
        IconButton(
            onClick = { GeckoFeatureBridge.mediaCommand(tab.engine.session, "media-toggle") },
            modifier = Modifier.align(Alignment.Center),
            colors = controls,
        ) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (playing) "Pause video" else "Play video")
        }
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp), colors = controls) {
            Icon(Icons.Default.Close, contentDescription = "Close video")
        }
    }
}
