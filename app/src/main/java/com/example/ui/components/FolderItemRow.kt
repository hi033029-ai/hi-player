package com.example.ui.components

import com.example.ui.theme.hiContainerBorder

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.HiCardShape
import com.example.ui.theme.HiThumbnailShape
import com.example.viewmodel.VideoFolder

@Composable
fun FolderItemRow(
    folder: VideoFolder,
    isSelected: Boolean = false,
    hasNewVideo: Boolean = folder.hasNewVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    LibraryListRow(
        name = folder.name,
        details = if (folder.videoCount == 1) "1 video" else "${folder.videoCount} videos",
        icon = Icons.Default.Folder,
        onClick = onClick,
        modifier = modifier,
        onLongClick = onLongClick,
        isSelected = isSelected,
        isNew = hasNewVideo,
        tag = "folder_item_${folder.name}",
    )
}

/** A folder, artist, album or playlist in a list: the row that [LibraryGridCard] is in a grid. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryListRow(
    name: String,
    details: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isSelected: Boolean = false,
    isNew: Boolean = false,
    tag: String = "library_row_$name",
) {
    val palette = LocalHiPalette.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(HiCardShape).hiContainerBorder(HiCardShape, selected = isSelected)
            .background(if (isSelected) palette.selectionSurface else palette.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(palette.selectionSurface, HiThumbnailShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.primary,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Name and count
        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = name,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )


            Spacer(modifier = Modifier.height(2.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = details,
                    fontSize = 12.sp,
                    color = palette.textSecondary,
                    fontWeight = FontWeight.Normal
                )
                if (isNew) {
                    Text(
                        text = "New",
                        modifier = Modifier
                            .background(palette.selectionSurface, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.primary
                    )
                }
            }
        }
    }
}

/** Folder card used when the library's grid/list toggle is set to grid. */
@Composable
fun FolderGridCard(
    name: String,
    videoCount: Int,
    isSelected: Boolean = false,
    hasNewVideo: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    LibraryGridCard(
        name = name,
        details = if (videoCount == 1) "1 video" else "$videoCount videos",
        icon = Icons.Default.Folder,
        onClick = onClick,
        modifier = modifier.testTag("folder_grid_$name"),
        onLongClick = onLongClick,
        isSelected = isSelected,
        isNew = hasNewVideo,
    )
}
