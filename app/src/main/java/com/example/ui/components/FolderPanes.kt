package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.HiCardShape
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.hiContainerBorder

/** One line of the folder list in [FolderPanes]. */
internal data class FolderPaneRow(
    val key: String,
    val name: String,
    /** How much is in it, in words. */
    val details: String,
    val icon: ImageVector,
    val isNew: Boolean = false,
    /** Ticked together with others, to delete or move them. */
    val isTicked: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * [content] alone, or, where [rows] are given, with a list of folders down its start and a line in
 * between, as in the file window of a computer. [content] then shows what is in the folder [openKey].
 * Each side scrolls by itself and leaves the other where it is.
 *
 * It is one layout for both, so turning the phone keeps the content where it was.
 */
@Composable
internal fun FolderPanes(
    rows: List<FolderPaneRow>?,
    openKey: String?,
    onOpen: (String) -> Unit,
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
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.folderPaneWidth().fillMaxHeight().testTag("folder_pane"),
            ) {
                items(rows, key = { it.key }) { row ->
                    FolderPaneItem(row, isOpen = row.key == openKey, onClick = { onOpen(row.key) },
                        onLongClick = onLongPress?.let { press -> { press(row.key) } })
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(LocalHiPalette.current.surfaceBorder).testTag("folder_pane_line"))
        }
        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
    }
}

/** A quarter of the window, with more for larger text, but always less than what is beside it. */
internal fun Modifier.folderPaneWidth() = layout { measurable, constraints ->
    val width = (constraints.maxWidth / 4).coerceIn(150.sp.roundToPx(), 200.sp.roundToPx()).coerceAtMost(constraints.maxWidth * 2 / 5)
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
            // The same card as a folder has when the phone is upright.
            .clip(HiCardShape).hiContainerBorder(HiCardShape, selected = isOpen || row.isTicked)
            .background(if (isOpen || row.isTicked) palette.selectionSurface else palette.surface)
            .combinedClickable(enabled = row.enabled, onClick = onClick, onLongClick = onLongClick)
            .semantics {
                selected = isOpen || row.isTicked
                contentDescription = listOfNotNull(row.name, row.details, "new".takeIf { row.isNew }).joinToString()
            }
            .testTag("folder_pane_${row.key}")
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (row.isTicked) Icons.Default.CheckCircle else row.icon,
            contentDescription = null,
            tint = if (isOpen || row.isTicked) palette.primary else palette.textSecondary,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                row.name,
                color = palette.textPrimary,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = if (isOpen) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildAnnotatedString {
                    append(row.details)
                    if (row.isNew) withStyle(SpanStyle(color = palette.primary, fontWeight = FontWeight.SemiBold)) { append("  New") }
                },
                color = palette.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}
