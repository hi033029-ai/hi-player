package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.model.AudioItem
import com.example.ui.components.LibraryGrid
import com.example.ui.components.LibraryGridCard
import com.example.ui.components.LibraryListRow

/** The folders, albums or artists of the music library, in the view chosen with the list/grid button. */
@Composable
internal fun MusicCollections(
    groups: Map<String, List<AudioItem>>,
    mode: String,
    grid: Boolean,
    gridMinSize: Int,
    gridState: LazyGridState,
    listState: LazyListState,
    isSelected: (List<AudioItem>) -> Boolean,
    onClick: (String, List<AudioItem>) -> Unit,
    onLongClick: ((List<AudioItem>) -> Unit)?,
) {
    val icon = when (mode) {
        "Artists" -> Icons.Default.Headphones
        "Albums" -> Icons.Default.Audiotrack
        else -> Icons.Default.MusicNote
    }
    fun details(tracks: List<AudioItem>) = "${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}"
    val entries = groups.entries.toList()
    if (grid) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = LibraryGrid.folderMin(gridMinSize, LocalDensity.current.fontScale)),
            state = gridState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(entries, key = { "audio_collection_${it.key}" }) { (name, tracks) ->
                LibraryGridCard(
                    name = name, details = details(tracks), icon = icon,
                    onClick = { onClick(name, tracks) },
                    onLongClick = onLongClick?.let { select -> { select(tracks) } },
                    isSelected = isSelected(tracks),
                )
            }
        }
    } else {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(entries, key = { "audio_collection_${it.key}" }) { (name, tracks) ->
                LibraryListRow(
                    name = name, details = details(tracks), icon = icon,
                    onClick = { onClick(name, tracks) },
                    onLongClick = onLongClick?.let { select -> { select(tracks) } },
                    isSelected = isSelected(tracks),
                )
            }
        }
    }
}
