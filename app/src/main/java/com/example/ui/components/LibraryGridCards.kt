package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.HiCardShape
import com.example.ui.theme.HiThumbnailShape
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.hiContainerBorder

/** Sizes shared by the video and music grids, so every card in a grid is as tall as the next. */
internal object LibraryGrid {
    /**
     * The narrowest folder card for a grid whose picture cards are at least [pictureMin] wide.
     * Folder cards hold little, so three fit where two pictures do; larger text gets wider cards.
     */
    fun folderMin(pictureMin: Int, fontScale: Float): Dp =
        (pictureMin * 0.64f * (if (fontScale > 1.08f) fontScale else 1f)).coerceIn(92f, 240f).dp

    /** Two lines of name and one of details, whether or not the name needs both. */
    fun textHeight(density: Density): Dp = with(density) { NAME_LINE.toDp() * 2 + DETAIL_LINE.toDp() }

    val NAME_SIZE = 13.sp
    val NAME_LINE = 18.sp
    val DETAIL_SIZE = 11.sp
    val DETAIL_LINE = 15.sp
}

/**
 * As many cards across as fit at [min] wide, but always two or more: with one card across, a
 * grid looks like the list view it was switched from.
 */
internal data class PictureGridCells(private val min: Dp) : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val count = ((availableSize + spacing) / (min.roundToPx() + spacing)).coerceAtLeast(2)
        val width = (availableSize - spacing * (count - 1)).coerceAtLeast(0)
        return List(count) { index -> width / count + if (index < width % count) 1 else 0 }
    }
}

/** A name of up to two lines with one line of details, always the same height. */
@Composable
internal fun GridCardText(name: String, details: String, modifier: Modifier = Modifier) {
    val palette = LocalHiPalette.current
    Column(modifier.heightIn(min = LibraryGrid.textHeight(LocalDensity.current))) {
        Text(name, color = palette.textPrimary, fontSize = LibraryGrid.NAME_SIZE, lineHeight = LibraryGrid.NAME_LINE,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (details.isNotBlank()) Text(details, color = palette.textSecondary, fontSize = LibraryGrid.DETAIL_SIZE,
            lineHeight = LibraryGrid.DETAIL_LINE, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A folder, artist, album or playlist in a grid. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryGridCard(
    name: String,
    details: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isSelected: Boolean = false,
    isNew: Boolean = false,
) {
    val palette = LocalHiPalette.current
    Column(
        modifier = modifier.fillMaxWidth()
            .clip(HiCardShape).hiContainerBorder(HiCardShape, selected = isSelected)
            .background(if (isSelected) palette.selectionSurface else palette.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .padding(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(40.dp).background(palette.selectionSurface, HiThumbnailShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            // Beside the icon, where it doesn't make this card taller than its neighbours.
            if (isNew) Text("New", color = palette.primary, fontSize = 10.sp, lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.background(palette.selectionSurface, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp))
        }
        GridCardText(name, details, Modifier.padding(top = 8.dp).fillMaxWidth())
    }
}

/** The hold-to-move handle on a grid picture: easy to hit, small to look at. [drag] makes it move the card. */
@Composable
internal fun GridDragHandle(description: String, drag: Modifier, modifier: Modifier = Modifier) {
    Box(modifier.size(48.dp).then(drag), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.DragHandle, description, tint = Color.White,
            modifier = Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(6.dp))
    }
}

/** A short fact written on a grid picture, such as the length or the format. */
@Composable
internal fun GridPictureLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        modifier = modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp))
}
