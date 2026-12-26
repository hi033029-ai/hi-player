package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.example.ui.theme.AppDropdownMenu as DropdownMenu
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.LibraryToolbarRow
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.contrastContentColor
import com.example.ui.theme.hiBarBackground
import com.example.viewmodel.LibraryNavMode
import com.example.viewmodel.LibraryViewMode
import com.example.viewmodel.VideoSortOption

/** Stable controls: only the library content below these controls participates in the pager. */
@Composable
internal fun VideoLibraryHeaderControls(
    modes: List<LibraryNavMode>, selected: LibraryNavMode, folderCount: Int, videoCount: Int,
    favoriteCount: Int, query: String, onQueryChange: (String) -> Unit,
    viewMode: LibraryViewMode, onToggleView: () -> Unit, onSort: (VideoSortOption) -> Unit,
    onSelect: (LibraryNavMode) -> Unit,
    /** Puts the search box and the tabs in one row, where the window is wide but short. */
    sideBySide: Boolean = com.example.ui.components.isSidewaysPhone(),
) {
    val palette = LocalHiPalette.current
    var searching by rememberSaveable { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val rowState = rememberLazyListState()
    LaunchedEffect(searching) { if (searching) focus.requestFocus() }
    LaunchedEffect(selected) { modes.indexOf(selected).takeIf { it >= 0 }?.let { rowState.animateScrollToItem(it) } }
    val bar = if (sideBySide) Modifier.background(com.example.ui.theme.hiBarSurfaceColor()).then(Modifier.hiBarBackground()) else Modifier
    SearchAndTabs(sideBySide, Modifier.fillMaxWidth().then(bar).testTag("video_library_stable_controls")) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                .heightIn(min = 56.dp).clickable { searching = true }.testTag("search_video_card"),
            shape = RoundedCornerShape(10.dp), colors = CardDefaults.cardColors(containerColor = com.example.ui.theme.hiChipColor()),
            border = androidx.compose.foundation.BorderStroke(1.dp, palette.surfaceBorder),
        ) {
            if (searching) {
                OutlinedTextField(value = query, onValueChange = onQueryChange, singleLine = true,
                    placeholder = { Text("Search video here", color = palette.textSecondary, fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary) },
                    trailingIcon = { IconButton(onClick = { onQueryChange(""); searching = false }) {
                        Icon(Icons.Default.Clear, "Close search", tint = palette.textSecondary)
                    } },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary, focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus))
            } else Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Search, null, tint = palette.textSecondary)
                Text(if (query.isBlank()) "Search video here" else query, color = palette.textSecondary, fontSize = 14.sp)
            }
        }
        if (query.isBlank()) LibraryToolbarRow(
            drawsBar = !sideBySide,
            categories = { categoryModifier ->
                LazyRow(state = rowState, modifier = categoryModifier.testTag("video_category_row"),
                    contentPadding = PaddingValues(end = 4.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    items(modes, key = { it.name }) { mode ->
                        val label = when (mode) {
                            LibraryNavMode.FOLDERS -> "Folders ($folderCount)"
                            LibraryNavMode.ALL_VIDEOS -> "Videos ($videoCount)"
                            LibraryNavMode.RECENT -> mode.displayName
                            LibraryNavMode.TREE_FOLDERS -> "Tree Folders ($folderCount)"
                            LibraryNavMode.FAVORITES -> "Favorites ($favoriteCount)"
                            LibraryNavMode.ALL_FOLDERS -> "Folders ($folderCount)"
                        }
                        val icon = when (mode) {
                            LibraryNavMode.FOLDERS, LibraryNavMode.ALL_FOLDERS -> Icons.Default.Folder
                            LibraryNavMode.ALL_VIDEOS -> Icons.Default.VideoLibrary
                            LibraryNavMode.RECENT -> Icons.Default.Refresh
                            LibraryNavMode.TREE_FOLDERS -> Icons.Default.FolderOpen
                            LibraryNavMode.FAVORITES -> Icons.Default.Star
                        }
                        val chosen = selected == mode
                        val background by animateColorAsState(if (chosen) palette.primary else com.example.ui.theme.hiChipColor(),
                            animationSpec = tween(220), label = "category_background")
                        Row(Modifier.heightIn(min = 48.dp).clickable { onSelect(mode) }.padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(8.dp)).background(background).padding(horizontal = 8.dp)
                            .testTag("video_category_${mode.name}"), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val tint = if (chosen) contrastContentColor(palette.primary, palette.surface) else palette.textSecondary
                            Icon(icon, label, tint = tint, modifier = Modifier.size(14.dp))
                            Text(label, color = if (chosen) tint else palette.textPrimary,
                                fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            },
            actions = {
                IconButton(onClick = onToggleView, modifier = Modifier.size(48.dp).testTag("view_mode_toggle")) {
                    Icon(if (viewMode == LibraryViewMode.LAYER_LIST) Icons.Default.GridView else Icons.Default.ViewList,
                        "Toggle view", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                }
                Box {
                    IconButton(onClick = { sortOpen = true }, modifier = Modifier.size(48.dp).testTag("sort_by_button")) {
                        Icon(Icons.Default.Sort, "Sort videos", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }, title = "Sort videos") {
                        VideoSortOption.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.displayName, color = palette.textPrimary, fontSize = 14.sp) },
                                onClick = { sortOpen = false; onSort(option) })
                        }
                    }
                }
            },
        )
    }
}

/**
 * The search box above the tabs, or beside them when [sideBySide]. It is one layout for both, so
 * turning the phone keeps the search as it was. Without the tabs the search box has the full width.
 */
@Composable
private fun SearchAndTabs(sideBySide: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val beside = sideBySide && measurables.size > 1
        val searchWidth = if (beside) width * 2 / 5 else width
        val placeables = measurables.mapIndexed { index, measurable ->
            val share = if (index == 0 || !beside) searchWidth else width - searchWidth
            measurable.measure(constraints.copy(minWidth = share, maxWidth = share, minHeight = 0))
        }
        val height = if (beside) placeables.maxOf { it.height } else placeables.sumOf { it.height }
        layout(width, height) {
            var x = 0
            var y = 0
            placeables.forEach { placeable ->
                placeable.placeRelative(x, if (beside) (height - placeable.height) / 2 else y)
                if (beside) x += placeable.width else y += placeable.height
            }
        }
    }
}
