package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import com.example.ui.theme.AppDropdownMenu as DropdownMenu
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.downloads.*
import kotlinx.coroutines.launch
import com.example.filemanager.userMessage
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.hiContainerBorder

@Composable
internal fun BrowserDownloadsPanel(downloads: List<BrowserDownload>, query: String, onPlay: (Long) -> Unit,
                                   onPlayFile: ((String) -> Unit)? = null, onOpenFolder: ((String) -> Unit)? = null) =
    BrowserDownloadsPanel(downloads, query, onCancelGecko = null, onPlay = onPlay, onPlayFile = onPlayFile, onOpenFolder = onOpenFolder)

@Composable
internal fun BrowserDownloadsPanel(
    downloads: List<BrowserDownload>,
    query: String,
    onCancelGecko: ((Long) -> Unit)?,
    onPlay: (Long) -> Unit,
    onPauseGecko: ((Long) -> Unit)? = null,
    onResumeGecko: ((Long) -> Unit)? = null,
    /** Plays a file extracted from a downloaded archive (a content or file Uri). */
    onPlayFile: ((String) -> Unit)? = null,
    /** Opens a folder (full path) in the phone's Files app. */
    onOpenFolder: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    var rename by remember { mutableStateOf<BrowserDownload?>(null) }
    var name by remember { mutableStateOf("") }
    var details by remember { mutableStateOf<BrowserDownload?>(null) }
    val shown = downloads.filter { query.isBlank() || it.fileName.contains(query, true) }.sortedByDescending { it.id }

    Column(Modifier.fillMaxSize().background(palette.background)) {
        if (shown.isEmpty()) {
            val emptyTitle = if (downloads.isEmpty()) "No downloads yet" else "No matching downloads"
            val emptyMessage = if (downloads.isEmpty()) {
                "Files you download in the browser will appear here."
            } else {
                "Try a different name or clear your search."
            }
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = palette.primary, modifier = Modifier.size(36.dp))
                    Text(emptyTitle, color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text(
                        emptyMessage,
                        color = if (palette.isDark) palette.textSecondary else palette.textPrimary.copy(alpha = .68f),
                        fontSize = 14.sp,
                    )
                }
            }
        } else {
            val needsBackground = downloads.any { it.isActive || (it.status == BrowserDownloadStatus.FAILED && it.resumable) }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.id }) { download ->
                    DownloadProgressRow(
                        download = download,
                        onPlay = { onPlay(download.id) },
                        onCancelGecko = { onCancelGecko?.invoke(download.id) ?: BrowserDownloads.cancel(context, download.id) },
                        onPauseGecko = { onPauseGecko?.invoke(download.id) ?: BrowserDownloads.pause(context, download.id) },
                        onResumeGecko = { onResumeGecko?.invoke(download.id) ?: BrowserDownloads.retry(context, download.id) },
                        onRename = { rename = download; name = download.fileName },
                        onDetails = { details = download },
                    )
                }
                // After the downloads, so it never moves them or shrinks the list.
                if (needsBackground) item(key = "background-hint") { BackgroundDownloadsHint() }
            }
        }
    }

    ArchiveExtractionDialogs(downloads, onPlayFile, onOpenFolder)

    rename?.let { download ->
        AlertDialog(
            modifier = Modifier.hiContainerBorder(RoundedCornerShape(28.dp)),
            onDismissRequest = { rename = null },
            title = { Text("Rename file") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("File name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedBorderColor = palette.primary,
                        unfocusedBorderColor = palette.surfaceBorder,
                    ),
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    BrowserDownloads.rename(context, download.id, name)
                    rename = null
                }) { Text("Save", color = palette.primary) }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Cancel", color = palette.textSecondary) } },
            containerColor = palette.surfaceElevated,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textSecondary,
        )
    }

    details?.let { original ->
        val download = downloads.firstOrNull { it.id == original.id } ?: original
        AlertDialog(
            modifier = Modifier.hiContainerBorder(RoundedCornerShape(28.dp)),
            onDismissRequest = { details = null },
            title = { Text("Download details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(download.fileName, color = palette.textPrimary)
                    Text("Status: ${download.status.name.lowercase()}")
                    Text("Saved to: ${download.saveLocation}")
                    Text("${downloadBytes(download.downloadedBytes)} / ${if (download.totalBytes > 0) downloadBytes(download.totalBytes) else "unknown size"}")
                    Text("Type: ${download.mimeType ?: "Detecting"}")
                    if (download.sourceUrl.isNotBlank()) {
                        Text("Server: ${runCatching { java.net.URI(download.sourceUrl).host }.getOrDefault("")}")
                    }
                    download.error?.let { Text(it) }
                    if (download.status != BrowserDownloadStatus.COMPLETED && download.isVideo) {
                        Text(
                            "Play while downloading depends on the container. Some MP4 files need the end of the file first."
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { details = null }) { Text("Done", color = palette.primary) } },
            containerColor = palette.surfaceElevated,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textSecondary,
        )
    }
}

@Composable
private fun DownloadProgressRow(
    download: BrowserDownload,
    onPlay: () -> Unit,
    onCancelGecko: () -> Unit,
    onPauseGecko: () -> Unit,
    onResumeGecko: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    val cardShape = RoundedCornerShape(18.dp)
    val fraction = if (download.totalBytes > 0) {
        (download.downloadedBytes.toDouble() / download.totalBytes).toFloat().coerceIn(0f, 1f)
    } else 0f
    val cancelDownload = {
        if (download.ephemeral) onCancelGecko() else BrowserDownloads.cancel(context, download.id)
    }
    val pauseDownload = {
        if (download.ephemeral) onPauseGecko() else BrowserDownloads.pause(context, download.id)
    }
    val resumeDownload = {
        if (download.ephemeral) onResumeGecko() else BrowserDownloads.retry(context, download.id)
    }

    val metadataColor = if (palette.isDark) palette.textSecondary else palette.textPrimary.copy(alpha = .68f)

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 560.dp
        Column(
            Modifier.fillMaxWidth()
                .testTag("download-card-${download.id}")
                .background(palette.surfaceElevated, cardShape)
                .border(1.dp, palette.surfaceBorder, cardShape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().testTag("download-main-row-${download.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).background(palette.primary.copy(alpha = .12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (download.isVideo) Icons.Default.Movie else Icons.Default.InsertDriveFile,
                        contentDescription = null,
                        tint = palette.primary,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(end = if (compact) 0.dp else 8.dp)) {
                    Text(
                        download.fileName,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${downloadBytes(download.downloadedBytes)}${if (download.totalBytes > 0) " / ${downloadBytes(download.totalBytes)}" else ""}",
                        modifier = Modifier.testTag("download-stats-${download.id}"),
                        color = metadataColor,
                        fontSize = 12.sp,
                    )
                    val running = download.status == BrowserDownloadStatus.RUNNING && !download.finalizing
                    Text(
                        when {
                            download.finalizing -> "Saving to ${download.saveLocation}…"
                            running -> download.error ?: if (download.totalBytes > 0) "Downloading · ${(fraction * 100).toInt()}%" else "Downloading"
                            download.status == BrowserDownloadStatus.COMPLETED -> download.saveLocation
                            else -> download.error ?: download.status.name.lowercase().replaceFirstChar { it.uppercase() }
                        },
                        color = metadataColor,
                        fontSize = 12.sp,
                        maxLines = 2,
                    )
                    if (running) {
                        Text(
                            "${downloadBytes(download.speedBytesPerSecond)}/s · ${downloadEta(download.etaSeconds)} left",
                            modifier = Modifier.testTag("download-speed-${download.id}"),
                            color = metadataColor,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                }
                if (!compact) {
                    DownloadRowActions(
                        download, palette, pauseDownload, cancelDownload, resumeDownload,
                        onPlay, onRename, onDetails, Modifier,
                    )
                }
            }

            if (compact) {
                DownloadRowActions(
                    download, palette, pauseDownload, cancelDownload, resumeDownload,
                    onPlay, onRename, onDetails, Modifier.fillMaxWidth(),
                )
            }

            if (download.isActive) {
                if (download.status == BrowserDownloadStatus.RUNNING && download.totalBytes <= 0) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = palette.primary,
                        trackColor = palette.surfaceBorder,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = palette.primary,
                        trackColor = palette.surfaceBorder,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadRowActions(
    download: BrowserDownload,
    palette: com.example.ui.theme.HiThemePalette,
    pauseDownload: () -> Unit,
    cancelDownload: () -> Unit,
    resumeDownload: () -> Unit,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var menu by remember(download.id) { mutableStateOf(false) }
    var unsupported by remember(download.id) { mutableStateOf(false) }
    if (unsupported) AlertDialog(
        onDismissRequest = { unsupported = false },
        title = { Text("Can't extract this ${com.example.filemanager.ArchiveFormats.label(download.fileName)} file") },
        text = {
            // Only .z01-style split ZIP and rarer types (CAB, zstd…) get here.
            val reason = if (Regex(".*\\.z\\d{2}$", RegexOption.IGNORE_CASE).matches(download.fileName))
                com.example.filemanager.ArchiveExtractResult.Reason.MULTIPART else com.example.filemanager.ArchiveExtractResult.Reason.UNSUPPORTED
            Text(reason.userMessage())
        },
        confirmButton = { TextButton(onClick = { unsupported = false; BrowserDownloads.open(context, download.id) }) { Text("Open with…", color = palette.primary) } },
        dismissButton = { TextButton(onClick = { unsupported = false }) { Text("Cancel", color = palette.textSecondary) } },
    )
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A HiBrowser download continued after a stop has no playable copy while it runs.
        val streamable = remember(download.id, download.status, download.downloadedBytes > 0) {
            !download.ephemeral || BrowserDownloads.geckoTransferPart(context, download.id).isFile
        }
        if (download.isVideo && download.isActive && download.downloadedBytes > 0 && streamable) {
            DownloadActionButton(
                Icons.Default.PlayCircle, "Play while downloading", palette.surfaceBorder, palette.textPrimary, onPlay,
            )
        }
        when (download.status) {
            BrowserDownloadStatus.RUNNING, BrowserDownloadStatus.QUEUED -> {
                if (!download.finalizing) {
                    DownloadActionButton(Icons.Default.Pause, "Pause download", palette.surfaceBorder, palette.textPrimary, pauseDownload)
                }
                DownloadActionButton(Icons.Default.Close, "Cancel download", palette.surfaceBorder, palette.textPrimary, cancelDownload)
            }
            BrowserDownloadStatus.PAUSED -> {
                DownloadActionButton(Icons.Default.PlayArrow, "Resume download", palette.surfaceBorder, palette.textPrimary, resumeDownload)
                DownloadActionButton(Icons.Default.Close, "Cancel download", palette.surfaceBorder, palette.textPrimary, cancelDownload)
            }
            BrowserDownloadStatus.FAILED, BrowserDownloadStatus.CANCELLED -> {
                // A stopped HiBrowser download continues from where it stopped when HiBrowser
                // still has it; otherwise it can only be removed.
                val canRetry = !download.ephemeral || (download.status == BrowserDownloadStatus.FAILED && download.resumable)
                DownloadActionButton(
                    if (canRetry) Icons.Default.PlayArrow else Icons.Default.Delete,
                    when {
                        !canRetry -> "Remove download"
                        download.ephemeral && download.downloadedBytes > 0 -> "Resume download"
                        else -> "Retry download"
                    },
                    palette.surfaceBorder,
                    palette.textPrimary,
                ) {
                    if (canRetry) resumeDownload() else BrowserDownloads.removeFromList(context, download.id)
                }
            }
            BrowserDownloadStatus.COMPLETED -> when {
                // Videos and songs play in HiOne; archives extract here. Other files use another app.
                download.isVideo || download.isCompletedAudio -> DownloadActionButton(
                    Icons.Default.PlayCircle, "Play ${download.fileName}", palette.surfaceBorder, palette.textPrimary, onPlay,
                )
                com.example.filemanager.ArchiveFormats.isArchive(download.fileName, download.mimeType) -> {
                    val extracting = DownloadExtractions.state.collectAsState().value[download.id] is DownloadExtractions.State.Running
                    if (extracting) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = palette.primary, strokeWidth = 2.dp)
                    } else DownloadActionButton(Icons.Default.Unarchive, "Extract ${download.fileName}", palette.surfaceBorder, palette.textPrimary) {
                        if (com.example.filemanager.ArchiveFormats.canExtract(download.fileName, download.mimeType)) DownloadExtractions.start(context, download)
                        else unsupported = true
                    }
                }
                else -> DownloadActionButton(Icons.AutoMirrored.Filled.OpenInNew, "Open ${download.fileName}", palette.surfaceBorder, palette.textPrimary) {
                    BrowserDownloads.open(context, download.id)
                }
            }
        }

        Box {
            DownloadActionButton(Icons.Default.MoreVert, "Options for ${download.fileName}", palette.surfaceBorder, palette.textPrimary) {
                menu = true
            }
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                modifier = Modifier.background(palette.surfaceElevated, RoundedCornerShape(12.dp)),
            ) {
                if ((download.isVideo || download.isCompletedAudio) && download.downloadedBytes > 0 &&
                    (download.status == BrowserDownloadStatus.COMPLETED || (!download.isActive && !download.ephemeral))
                ) {
                    DropdownMenuItem(
                        text = { Text(if (download.status == BrowserDownloadStatus.COMPLETED) "Play in HiOne" else "Play while downloading", color = palette.textPrimary) },
                        onClick = { menu = false; onPlay() },
                    )
                }
                if (download.status == BrowserDownloadStatus.COMPLETED) {
                    DropdownMenuItem(text = { Text("Open with…", color = palette.textPrimary) }, onClick = { menu = false; BrowserDownloads.open(context, download.id) })
                    DropdownMenuItem(text = { Text("Share", color = palette.textPrimary) }, onClick = { menu = false; BrowserDownloads.share(context, download.id) })
                }
                DropdownMenuItem(text = { Text("Rename", color = palette.textPrimary) }, enabled = !download.finalizing, onClick = { menu = false; onRename() })
                if (download.sourceUrl.isNotBlank()) {
                    DropdownMenuItem(text = { Text("Copy download link", color = palette.textPrimary) }, onClick = { menu = false; BrowserDownloads.copyLink(context, download.id) })
                }
                DropdownMenuItem(text = { Text("Details", color = palette.textPrimary) }, onClick = { menu = false; onDetails() })
                if (download.isActive) {
                    DropdownMenuItem(text = { Text("Cancel download", color = palette.textPrimary) }, onClick = { menu = false; cancelDownload() })
                } else {
                    DropdownMenuItem(text = { Text("Remove from history", color = palette.textPrimary) }, onClick = { menu = false; BrowserDownloads.removeFromList(context, download.id) })
                }
            }
        }
    }
}

/**
 * Long downloads stop when the phone's battery saving pauses HiOne in the background (Xiaomi's
 * HyperOS does this unless the app has "No restrictions"). Offers the app's own settings page,
 * where Battery can be set to Unrestricted; nothing changes without the user doing it there.
 * Hidden once the app is exempt, after Open settings, and for 3 days after Not now.
 */
@Composable
private fun BackgroundDownloadsHint(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    val prefs = remember(context) { context.getSharedPreferences(BACKGROUND_HINT_PREFS, android.content.Context.MODE_PRIVATE) }
    fun exempt() = context.getSystemService(android.os.PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true
    var unrestricted by remember { mutableStateOf(exempt()) }
    var hidden by remember {
        mutableStateOf(prefs.getBoolean(KEY_HINT_OPENED, false) ||
            System.currentTimeMillis() - prefs.getLong(KEY_HINT_DISMISSED_AT, 0L) < 3L * 24 * 60 * 60 * 1000)
    }
    // Coming back from Settings: hide it if the change was made.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { unrestricted = exempt() }
    if (unrestricted || hidden) return
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.fillMaxWidth().testTag("downloads-background-hint")
            .background(palette.primary.copy(alpha = .10f), shape)
            .border(1.dp, palette.surfaceBorder, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Keep downloads running", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Battery saving can stop long downloads when HiOne is in the background. " +
                "Set Battery to Unrestricted (No restrictions on Xiaomi).",
            color = if (palette.isDark) palette.textSecondary else palette.textPrimary.copy(alpha = .72f),
            fontSize = 13.sp,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = {
                prefs.edit().putLong(KEY_HINT_DISMISSED_AT, System.currentTimeMillis()).apply()
                hidden = true
            }) { Text("Not now", color = palette.textSecondary) }
            FilledTonalButton(onClick = {
                prefs.edit().putBoolean(KEY_HINT_OPENED, true).apply()
                hidden = true
                val app = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", context.packageName, null))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(app) }.onFailure {
                    runCatching {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }, colors = ButtonDefaults.filledTonalButtonColors(containerColor = palette.surface, contentColor = palette.primary)) {
                Text("Open settings", color = palette.primary)
            }
        }
    }
}

private const val BACKGROUND_HINT_PREFS = "hione_downloads"
private const val KEY_HINT_OPENED = "background_hint_opened"
private const val KEY_HINT_DISMISSED_AT = "background_hint_dismissed_at"

@Composable
private fun DownloadActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    borderColor: androidx.compose.ui.graphics.Color,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    IconButton(
        modifier = Modifier.size(48.dp).border(1.dp, borderColor, RoundedCornerShape(14.dp)),
        onClick = onClick,
    ) {
        Icon(icon, contentDescription = description, tint = tint)
    }
}

/** Progress and results for archives extracted from this list. Stopping keeps what was written. */
@Composable
private fun ArchiveExtractionDialogs(downloads: List<BrowserDownload>, onPlayFile: ((String) -> Unit)?, onOpenFolder: ((String) -> Unit)?) {
    val palette = LocalHiPalette.current
    val context = LocalContext.current
    val states by DownloadExtractions.state.collectAsState()
    var hidden by remember { mutableStateOf(setOf<Long>()) }
    var confirmDelete by remember { mutableStateOf<com.example.filemanager.ArchiveExtractResult.Done?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val (id, state) = states.entries.firstOrNull { it.key !in hidden || it.value is DownloadExtractions.State.Finished }
        ?.toPair() ?: return
    val muted = if (palette.isDark) palette.textSecondary else palette.textPrimary.copy(alpha = .68f)
    when (state) {
        is DownloadExtractions.State.Running -> AlertDialog(
            onDismissRequest = { hidden = hidden + id },
            title = { Text("Extracting ${state.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = palette.primary, trackColor = palette.surfaceBorder)
                    Text(if (state.files == 0) "Starting…" else "${state.files} ${if (state.files == 1) "file" else "files"} extracted", color = palette.textPrimary)
                    if (state.current.isNotBlank()) Text(state.current, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { hidden = hidden + id }) { Text("Hide", color = palette.primary) } },
            dismissButton = { TextButton(onClick = { DownloadExtractions.cancel(id) }) { Text("Stop", color = palette.textSecondary) } },
        )
        is DownloadExtractions.State.Finished -> {
            val close = { DownloadExtractions.dismiss(id); hidden = hidden - id }
            when (val result = state.result) {
                is com.example.filemanager.ArchiveExtractResult.Done -> {
                AlertDialog(
                    onDismissRequest = close,
                    title = { Text("Extracted ${result.files} ${if (result.files == 1) "file" else "files"}") },
                    text = {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Saved in ${result.folder}.", color = palette.textPrimary)
                            if (result.skipped > 0) Text(
                                "${result.skipped} ${if (result.skipped == 1) "item was" else "items were"} skipped because they couldn't be saved safely.",
                                color = muted, fontSize = 13.sp,
                            )
                            if (result.media.isNotEmpty() && onPlayFile != null) {
                                Spacer(Modifier.height(4.dp))
                                Text("Play", color = muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                result.media.take(20).forEach { item ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(onClickLabel = "Play ${item.name}") {
                                                // Next/previous in the player go through the rest of this archive.
                                                LocalPlayQueue.offer(result.media.filter { it.video == item.video }.map { it.uri to it.name })
                                                close(); onPlayFile(item.uri)
                                            }
                                            .padding(horizontal = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(if (item.video) Icons.Default.Movie else Icons.Default.MusicNote, contentDescription = null, tint = palette.primary)
                                        Text(item.name, color = palette.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                                if (result.media.size > 20) Text("More files are in the folder.", color = muted, fontSize = 13.sp)
                            } else if (result.media.isEmpty()) {
                                Text("There were no videos or songs in it.", color = muted, fontSize = 13.sp)
                            }
                            if (result.archives.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                TextButton(onClick = { confirmDelete = result }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (result.archives.size > 1) "Delete the ${result.archives.size} archive parts…" else "Delete the archive…", color = palette.textPrimary)
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = close) { Text("Done", color = palette.primary) } },
                    dismissButton = openFolderButton(result.folderPath, onOpenFolder, close),
                )
                // Drawn after the result, so it opens on top of it.
                ArchiveDeleteConfirmation(confirmDelete?.takeIf { it === result }, state.name, deleting, { deleting = it },
                    onCancel = { confirmDelete = null }, onDeleted = { confirmDelete = null; close() })
                }
                is com.example.filemanager.ArchiveExtractResult.Failed -> if (
                    result.reason == com.example.filemanager.ArchiveExtractResult.Reason.NEEDS_PASSWORD ||
                    result.reason == com.example.filemanager.ArchiveExtractResult.Reason.WRONG_PASSWORD
                ) {
                    val download = downloads.firstOrNull { it.id == id }
                    com.example.ui.components.ArchivePasswordDialog(
                        archiveName = state.name,
                        wrongPassword = result.reason == com.example.filemanager.ArchiveExtractResult.Reason.WRONG_PASSWORD,
                        onExtract = { password ->
                            close()
                            if (download != null) DownloadExtractions.start(context, download, password) else password.fill('\u0000')
                        },
                        onDismiss = close,
                    )
                } else AlertDialog(
                    onDismissRequest = close,
                    title = { Text("Couldn't extract ${state.name}") },
                    text = {
                        val reason = result.reason.userMessage()
                        val partial = if (result.filesWritten > 0 && result.folder != null)
                            " ${result.filesWritten} ${if (result.filesWritten == 1) "file was" else "files were"} already saved in ${result.folder}." else ""
                        Text(reason + partial, color = palette.textPrimary)
                    },
                    confirmButton = { TextButton(onClick = close) { Text("OK", color = palette.primary) } },
                    dismissButton = openFolderButton(result.folderPath, onOpenFolder, close),
                )
            }
        }
    }
}

/** Confirms and deletes the archive of a finished extraction. */
@Composable
private fun ArchiveDeleteConfirmation(
    target: com.example.filemanager.ArchiveExtractResult.Done?,
    name: String,
    busy: Boolean,
    onBusy: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onDeleted: () -> Unit,
) {
    target ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    com.example.ui.components.DeleteArchiveDialog(
        archiveName = name, parts = target.archives.size, folder = target.folder, busy = busy,
        onDelete = {
            if (busy) return@DeleteArchiveDialog
            onBusy(true)
            scope.launch {
                val deleted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ArchiveCleanup.delete(context, target.archives) }
                onBusy(false)
                if (deleted > 0) onDeleted() else onCancel()
                android.widget.Toast.makeText(context, when {
                    deleted == target.archives.size -> if (deleted > 1) "Archive parts deleted." else "Archive deleted."
                    deleted == 0 -> "Couldn't delete the archive. Try again from your phone's Files app."
                    else -> "Deleted $deleted of ${target.archives.size} parts. Delete the rest from your phone's Files app."
                }, android.widget.Toast.LENGTH_SHORT).show()
            }
        },
        onDismiss = onCancel,
    )
}

/** "Open folder" for the extraction dialogs, when a folder exists and HiOne can show it. */
private fun openFolderButton(path: String?, onOpenFolder: ((String) -> Unit)?, close: () -> Unit): (@Composable () -> Unit)? {
    if (path == null || onOpenFolder == null) return null
    return {
        TextButton(onClick = { close(); onOpenFolder(path) }) { Text("Open folder", color = LocalHiPalette.current.primary) }
    }
}
