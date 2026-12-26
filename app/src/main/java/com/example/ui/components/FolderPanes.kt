package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.hiContainerBorder

/** One line of the folder list in [FolderPanes]. */
internal data class FolderPaneRow(
    /** What to open, or null for the line that shows everything. */
    val key: String?,
    val name: String,
    val count: Int,
    /** The count in words, for people who listen to the screen. */
    val details: String,
    val icon: ImageVector,
    val isNew: Boolean = false,
    /** Ticked together with others, to delete or move them. */
    val isTicked: Boolean = false,
    val enabled: Boolean = true,
)

private val ROW_SHAPE = RoundedCornerShape(12.dp)

/**
 * [content] alone, or, where [rows] are given, with a list of folders down its start and a line in
 * between, as in the file window of a computer. [content] then shows what is in the folder [openKey].
 *
 * It is one layout for both, so turning the phone keeps the content where it was.
 */
@Composable
internal fun FolderPanes(
    rows: List<FolderPaneRow>?,
    openKey: String?,
    onOpen: (String?) -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: ((String) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Row(modifier) {
        if (rows != null) {
            // Starts at the open folder, which may be far down when the phone is turned.
            val list = rememberLazyListState(
                initialFirstVisibleItemIndex = rows.indexOfFirst { it.key == openKey }.coerceAtLeast(0))
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.folderPaneWidth().fillMaxHeight().testTag("folder_pane"),
            ) {
                items(rows, key = { it.key ?: "" }) { row ->
                    FolderPaneItem(row, isOpen = row.key == openKey, onClick = { onOpen(row.key) },
                        onLongClick = row.key?.let { key -> onLongPress?.let { press -> { press(key) } } })
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(LocalHiPalette.current.surfaceBorder).testTag("folder_pane_line"))
        }
        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
    }
}

/** A third of the window, but never so narrow that names are cut nor more than half. */
private fun Modifier.folderPaneWidth() = layout { measurable, constraints ->
    val width = (constraints.maxWidth / 3).coerceIn(190.dp.roundToPx(), 300.dp.roundToPx()).coerceAtMost(constraints.maxWidth / 2)
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderPaneItem(row: FolderPaneRow, isOpen: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val palette = LocalHiPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .alpha(if (row.enabled) 1f else 0.5f)
            .clip(ROW_SHAPE)
            .background(if (isOpen || row.isTicked) palette.selectionSurface else Color.Transparent)
            .then(if (row.isTicked) Modifier.hiContainerBorder(ROW_SHAPE, selected = true) else Modifier)
            .combinedClickable(enabled = row.enabled, onClick = onClick, onLongClick = onLongClick)
            .semantics {
                selected = isOpen || row.isTicked
                contentDescription = listOfNotNull(row.name, row.details, "new".takeIf { row.isNew }).joinToString()
            }
            .testTag("folder_pane_${row.key ?: "all"}")
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            if (row.isTicked) Icons.Default.CheckCircle else row.icon,
            contentDescription = null,
            tint = if (isOpen || row.isTicked) palette.primary else palette.textSecondary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            row.name,
            modifier = Modifier.weight(1f),
            color = palette.textPrimary,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = if (isOpen) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (row.isNew) Text("New", color = palette.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text("${row.count}", color = palette.textSecondary, fontSize = 12.sp)
    }
}
