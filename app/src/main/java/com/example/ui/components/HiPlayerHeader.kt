package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.hiBarBackground
import com.example.ui.theme.LocalHiUiMetrics

/** One status-bar inset and one center-aligned row at every phone width.
 * Only the decorative brand label may ellipsize; action targets remain 48dp.
 */
@Composable
fun HiPlayerHeader(
    title: String = "HiOne",
    modifier: Modifier = Modifier,
    showSearch: Boolean = true,
    searchActive: Boolean = false,
    refreshing: Boolean = false,
    onSearchClick: (() -> Unit)? = {},
    onRefreshClick: (() -> Unit)? = {},
    onStreamClick: (() -> Unit)? = {},
    testTag: String = "hi_player_header",
    onAccountClick: (() -> Unit)? = null,
    extraActions: @Composable (() -> Unit)? = null,
    /** On a phone held sideways: the search box and such, in the one row there is room for. The title is then as wide as the folders below it. */
    middle: @Composable (() -> Unit)? = null,
    /** False while [middle] needs the room of the buttons as well. */
    showActions: Boolean = true,
) {
    val palette = LocalHiPalette.current
    val metrics = LocalHiUiMetrics.current
    val actions: @Composable () -> Unit = {
        if (onRefreshClick != null) IconButton(enabled = !refreshing, onClick = onRefreshClick, modifier = Modifier.size(48.dp)) {
            if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = palette.primary)
            else Icon(Icons.Default.Refresh, "Refresh", tint = palette.textPrimary)
        }
        if (showSearch && onSearchClick != null) IconButton(onClick = onSearchClick, modifier = Modifier.size(48.dp)) {
            Icon(if (searchActive) Icons.Default.Clear else Icons.Default.Search,
                if (searchActive) "Close search" else "Search", tint = palette.textPrimary)
        }
        if (onStreamClick != null) IconButton(onClick = onStreamClick, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Cast, "Stream and Google Cast", tint = palette.textPrimary)
        }
        extraActions?.invoke()
        onAccountClick?.let { GoogleAccountAvatar(onClick = it) }
    }
    val brand: @Composable RowScope.() -> Unit = {
        HiPlayerLogoBadge(size = metrics.logoSize)
        Spacer(Modifier.width(8.dp))
        Text(
            title,
            modifier = Modifier.weight(1f),
            fontSize = metrics.titleTextSize,
            fontWeight = FontWeight.Bold,
            color = palette.primary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (middle != null) {
        // Nothing scrolls under this row, so it needs no band of its own.
        Row(modifier.fillMaxWidth().statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).testTag(testTag)
            .heightIn(min = metrics.headerHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.folderPaneWidth().padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) { brand() }
            Box(Modifier.weight(1f)) { middle() }
            if (showActions) Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        return
    }
    Surface(modifier.fillMaxWidth().statusBarsPadding()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).testTag(testTag).hiBarBackground(), color = com.example.ui.theme.hiBarSurfaceColor()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = metrics.headerHeight)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The badge, brand and all controls share one vertical center. Never
            // put controls in a second row simply because the phone is narrow.
            brand()
            Spacer(Modifier.width(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        }
    }
}
