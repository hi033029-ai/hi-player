package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Recycling
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.filemanager.StoragePermission
import com.example.ui.components.ContentSkeleton
import com.example.ui.components.SkeletonLayout
import com.example.ui.theme.AppAlertDialog
import com.example.ui.theme.AppModalBottomSheet
import com.example.ui.theme.LocalHiPalette
import com.example.viewmodel.RecycleBinText
import com.example.viewmodel.RecycleBinViewModel

/** The Recycle Bin's own mark: a recycling symbol, so it can't be mistaken for a delete button. */
val RecycleBinIcon: ImageVector get() = Icons.Default.Recycling

private val DeleteRed = Color(0xFFDC2626)

/**
 * Removed videos and songs. A tap shows the choices for one file, a double tap puts it back
 * where it came from, and holding selects several.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun RecycleBinScreen(model: RecycleBinViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val items by model.recycleBinItems.collectAsStateWithLifecycle()
    val loaded by model.recycleBinLoaded.collectAsStateWithLifecycle()
    val selectedIds by model.selectedRecycleBinIds.collectAsStateWithLifecycle()
    val action by model.binAction.collectAsStateWithLifecycle()
    val palette = LocalHiPalette.current
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var optionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    var hasStorageAccess by remember { mutableStateOf(StoragePermission.isGranted()) }
    val selecting = selectedIds.isNotEmpty()
    val busy = action != null

    fun leave() {
        model.clearRecycleBinSelection()
        onBack()
    }
    BackHandler { if (selecting) model.clearRecycleBinSelection() else leave() }

    // Runs on opening too, and after coming back from Android's storage settings.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasStorageAccess = StoragePermission.isGranted()
                model.refreshRecycleBin()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier.fillMaxSize().testTag("recycle_bin_screen")) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (selecting) model.clearRecycleBinSelection() else leave() }) {
                Icon(
                    if (selecting) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (selecting) "Cancel selection" else "Back to Settings",
                    tint = palette.textPrimary,
                )
            }
            if (!selecting) {
                Icon(RecycleBinIcon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                if (selecting) "${selectedIds.size} selected" else "Recycle Bin",
                color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (selecting) TextButton(onClick = { model.selectAllRecycleBin() }) { Text("Select all", color = palette.primary) }
        }

        if (action != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = palette.primary)
            Text(action.orEmpty(), color = palette.textSecondary, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }

        if (!hasStorageAccess) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp)).background(palette.surfaceElevated).padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Some removed files may not show until you allow full storage access.",
                    color = palette.textPrimary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    try {
                        context.startActivity(StoragePermission.buildRequestIntent(context))
                    } catch (_: ActivityNotFoundException) {
                        // Some phones only have the list of all apps.
                        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    }
                }) { Text("Allow", color = palette.primary) }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !loaded -> ContentSkeleton(label = "Loading Recycle Bin…", layout = SkeletonLayout.FILES)
                items.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(RecycleBinIcon, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Recycle Bin is empty", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("Videos and songs you remove are kept here, so you can restore them or delete them for good.",
                        color = palette.textSecondary, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "hint") {
                        Text("Tap for options · Double-tap to restore · Hold to select", color = palette.textSecondary,
                            fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                    }
                    items(items, key = { it.id }) { item ->
                        val selected = item.id in selectedIds
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) palette.selectionSurface else palette.surface)
                                .combinedClickable(
                                    onClickLabel = if (selecting) "Select" else "Show options",
                                    onLongClickLabel = "Select",
                                    onLongClick = { model.toggleRecycleBinSelection(item.id) },
                                    // While selecting, taps only tick rows and respond at once.
                                    onDoubleClick = if (selecting) null else ({
                                        if (!busy) model.restoreRecycleBinItems(setOf(item.id))
                                    }),
                                    onClick = {
                                        if (selecting) {
                                            model.toggleRecycleBinSelection(item.id)
                                        } else {
                                            optionsFor = item.id
                                        }
                                    },
                                )
                                .semantics {
                                    if (selecting) {
                                        stateDescription = if (selected) "Selected" else "Not selected"
                                    } else {
                                        customActions = listOf(CustomAccessibilityAction("Restore") {
                                            model.restoreRecycleBinItems(setOf(item.id)); true
                                        })
                                    }
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = when {
                                    !selecting -> binItemIcon(item)
                                    selected -> Icons.Default.CheckCircle
                                    else -> Icons.Default.RadioButtonUnchecked
                                },
                                contentDescription = null,
                                tint = palette.primary,
                                modifier = Modifier.size(28.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            BinItemDetails(item, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (selecting) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { model.restoreRecycleBinItems() }, enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Restore")
                }
                OutlinedButton(
                    onClick = { confirmDelete = selectedIds.toSet() }, enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.DeleteForever, contentDescription = null, tint = DeleteRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Delete permanently", color = DeleteRed, textAlign = TextAlign.Center)
                }
            }
        }
    }

    items.firstOrNull { it.id == optionsFor }?.let { item ->
        AppModalBottomSheet(onDismissRequest = { optionsFor = null }, containerColor = palette.surfaceElevated) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(binItemIcon(item), contentDescription = null, tint = palette.primary, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.width(12.dp))
                    BinItemDetails(item, Modifier.weight(1f))
                }
                Button(
                    onClick = { optionsFor = null; model.restoreRecycleBinItems(setOf(item.id)) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Restore to ${RecycleBinText.folder(item.originalPath)}", textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { optionsFor = null; confirmDelete = setOf(item.id) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.DeleteForever, contentDescription = null, tint = DeleteRed, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Delete permanently", color = DeleteRed)
                }
            }
        }
    }

    confirmDelete?.let { ids ->
        val name = items.firstOrNull { it.id == ids.singleOrNull() }?.name
        AppAlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete permanently?") },
            text = {
                Text((if (name != null) "“$name”" else "${ids.size} ${if (ids.size == 1) "item" else "items"}") +
                    " will be erased from this phone. This can't be undone.")
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; model.permanentlyDeleteRecycleBinItems(ids) }) {
                    Text("Delete permanently", color = DeleteRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BinItemDetails(item: RecycleBinViewModel.RecycleBinItem, modifier: Modifier = Modifier) {
    val palette = LocalHiPalette.current
    val context = LocalContext.current
    Column(modifier) {
        Text(item.name, color = palette.textPrimary, fontSize = 14.sp, lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (item.originalPath.isNotBlank()) Text("From ${RecycleBinText.folder(item.originalPath)}",
            color = palette.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val size = if (item.isDirectory) "Folder" else Formatter.formatShortFileSize(context, item.sizeBytes)
        val removed = if (item.deletedAt <= 0) "" else " · Removed " +
            DateUtils.getRelativeTimeSpanString(item.deletedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        Text(size + removed, color = palette.textSecondary, fontSize = 12.sp, maxLines = 2)
    }
}

private fun binItemIcon(item: RecycleBinViewModel.RecycleBinItem): ImageVector = when {
    item.isDirectory -> Icons.Default.Folder
    else -> when (item.name.substringAfterLast('.', "").lowercase()) {
        "mp4", "mkv", "webm", "mov", "avi", "ts", "m4v", "3gp", "flv", "wmv", "mpg", "mpeg" -> Icons.Default.Movie
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr" -> Icons.Default.MusicNote
        "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp" -> Icons.Default.Image
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
}
