package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.*
import com.example.ui.theme.AppDropdownMenu as DropdownMenu
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalHiPalette

internal fun musicSelectedLabelColor(background: Color): Color =
    com.example.ui.theme.contrastContentColor(background)

@Composable
internal fun MusicLibraryToolbar(
    selected: String, onCategory: (String) -> Unit,
    grid: Boolean, onGridChange: (Boolean) -> Unit,
    sort: String, onSort: (String) -> Unit,
    /** False beside the app's title, where the row is not a bar of its own. */
    drawsBar: Boolean = true,
) {
    val palette = LocalHiPalette.current
    var sortMenu by remember { mutableStateOf(false) }
    val categories = remember { listOf("All Music", "Folders", "Playlists", "Albums", "Artists") }
    val categoryState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(selected) {
        categoryState.animateScrollToItem(categories.indexOf(selected).coerceAtLeast(0))
    }
    com.example.ui.components.LibraryToolbarRow(
        drawsBar = drawsBar,
        categories = { categoryModifier ->
        LazyRow(categoryModifier.testTag("music_library_categories"), state = categoryState,
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            categories.forEach { category ->
                item(key = category) {
                    val active = selected == category
                    Box(Modifier.heightIn(min = 48.dp).clickable { onCategory(category) }
                        .padding(vertical = 6.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (active) palette.primary else Color.Transparent)
                        .padding(horizontal = 8.dp)
                        .testTag("music_library_category_$category"), contentAlignment = Alignment.Center) {
                        Text(if (category == "All Music") "Songs" else category,
                            color = if (active) com.example.ui.theme.contrastContentColor(palette.primary, palette.surface) else palette.textSecondary,
                            fontSize = 10.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1)
                    }
                }
            }
        }
        },
        actions = {
        IconButton(onClick = { onGridChange(!grid) }, modifier = Modifier.size(48.dp).testTag("audio_view_button")) {
            Icon(if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                if (grid) "Switch to list view" else "Switch to grid view", tint = palette.textPrimary, modifier = Modifier.size(18.dp))
        }
        Box {
            IconButton(onClick = { sortMenu = true }, modifier = Modifier.size(48.dp).testTag("audio_sort_button")) {
                Icon(Icons.AutoMirrored.Filled.Sort, "Sort music: $sort", tint = palette.textPrimary, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }, title = "Sort music") {
                listOf("Custom", "Name", "Artist", "Duration", "Newest").forEach { option ->
                    DropdownMenuItem(text = { Text(option, fontSize = 14.sp) },
                        trailingIcon = if (sort == option) {
                            { Icon(Icons.Default.Check, contentDescription = "Selected", tint = palette.primary, modifier = Modifier.size(18.dp)) }
                        } else null,
                        onClick = { onSort(option); sortMenu = false })
                }
            }
        }
        },
    )
}
