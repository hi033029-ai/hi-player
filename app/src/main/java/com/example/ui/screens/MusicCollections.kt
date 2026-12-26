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
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.model.AudioItem
import com.example.ui.components.FolderPaneRow
import com.example.ui.components.LibraryGrid
import com.example.ui.components.LibraryGridCard
import com.example.ui.components.LibraryListRow

/** The same collections for the list beside the songs, on a phone held sideways. The first line shows them all. */
internal fun musicPaneRows(
    groups: Map<String, List<AudioItem>>,
    mode: String,
    songCount: Int,
    selecting: Boolean,
    isSelected: (List<AudioItem>) -> Boolean,
): List<FolderPaneRow> {
    val icon = if (mode == "Folders") Icons.Default.Folder else collectionIcon(mode)
    // While songs are being ticked only folders can be ticked along with them.
    return listOf(FolderPaneRow(null, "All ${mode.lowercase()}", songCount, trackCount(songCount), Icons.Default.LibraryMusic, enabled = !selecting)) +
        groups.map { (name, tracks) ->
            FolderPaneRow(name, name, tracks.size, trackCount(tracks.size), icon,
                isTicked = isSelected(tracks), enabled = !selecting || mode == "Folders")
        }
}

private fun collectionIcon(mode: String) = when (mode) {
    "Artists" -> Icons.Default.Headphones
    "Albums" -> Icons.Default.Audiotrack
    else -> Icons.Default.MusicNote
}

private fun trackCount(count: Int) = "$count ${if (count == 1) "track" else "tracks"}"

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
    val icon = collectionIcon(mode)
    fun details(tracks: List<AudioItem>) = trackCount(tracks.size)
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
