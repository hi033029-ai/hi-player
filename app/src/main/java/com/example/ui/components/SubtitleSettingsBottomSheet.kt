package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.example.ui.theme.AppModalBottomSheet as ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.VideoTrackInfo
import com.example.ui.theme.HiPaletteScope
import com.example.ui.theme.LocalHiPalette
import java.util.Locale

// The sheet follows the theme selected in the app (light, dark or custom).
private val PickerTextPrimary: Color @Composable get() = LocalHiPalette.current.textPrimary
private val PickerTextSecondary: Color @Composable get() = LocalHiPalette.current.textSecondary
private val PickerAccent: Color @Composable get() = LocalHiPalette.current.primary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleSettingsBottomSheet(
    subtitleTracks: List<VideoTrackInfo>,
    subtitleOffsetMs: Long,
    onSelectTrack: (VideoTrackInfo?) -> Unit,
    onSubtitleOffsetChange: (Long) -> Unit,
    onLoadExternalSubtitle: (Uri) -> Unit,
    onOpenCustomizeAppearance: () -> Unit = {},
    onDismiss: () -> Unit,
    videoTitle: String? = null,
    videoUri: Uri? = null,
    videoSizeBytes: Long = 0L,
) {
    val subtitlePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onLoadExternalSubtitle) }

    val palette = LocalHiPalette.current
    HiPaletteScope(palette) {
    // Full height, so the track list, online results and sync controls are all reachable.
    ModalBottomSheet(
        sheetMaxWidth = 720.dp,
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
        tonalElevation = 0.dp,
        dragHandle = { BottomSheetDefaults.DragHandle(color = PickerTextSecondary) }
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text("Subtitles", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = PickerTextPrimary)
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                SubtitleTrackRow("Subtitles Off", subtitleTracks.none { it.isSelected }) { onSelectTrack(null) }
                subtitleTracks.forEach { track ->
                    SubtitleTrackRow(track.label, track.isSelected) { onSelectTrack(track) }
                }
            }
            videoTitle?.let { androidx.compose.runtime.key(it) { OnlineSubtitles(it, onLoadExternalSubtitle, onLoaded = onDismiss,
                videoUri = videoUri, videoSizeBytes = videoSizeBytes) } }
            if (subtitleTracks.isEmpty()) {
                Text("No embedded captions detected. Load a subtitle file below.",
                    color = PickerTextSecondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            }
            Button(
                onClick = { subtitlePickerLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("load_external_subtitle_button"),
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = PickerTextPrimary)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Load subtitle file")
            }
            Button(
                onClick = onOpenCustomizeAppearance,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("customize_subtitle_appearance_button"),
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = PickerTextPrimary)
            ) {
                Icon(Icons.Default.FormatColorText, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Subtitle appearance")
            }
            Text("Imported subtitle synchronization", color = PickerTextPrimary, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            Text("Applies to imported SRT/VTT files, not embedded tracks.", color = PickerTextSecondary, fontSize = 12.sp)
            // Subtitles that show before the words are spoken need "Later"; half-second
            // steps for a different release, tenth-second steps to fine-tune.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                SyncStep("−0.5", "Show imported subtitles half a second earlier", subtitleOffsetMs > -10_000L) {
                    onSubtitleOffsetChange((subtitleOffsetMs - 500L).coerceAtLeast(-10_000L)) }
                IconButton(onClick = { onSubtitleOffsetChange((subtitleOffsetMs - 100L).coerceAtLeast(-10_000L)) },
                    enabled = subtitleOffsetMs > -10_000L) {
                    Icon(Icons.Default.Remove, contentDescription = "Show imported subtitles earlier", tint = PickerTextPrimary)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(String.format(Locale.getDefault(), "%+.1f s", subtitleOffsetMs / 1000f), color = PickerTextPrimary)
                    Text(when {
                        subtitleOffsetMs > 0 -> "later"
                        subtitleOffsetMs < 0 -> "earlier"
                        else -> "as in file"
                    }, color = PickerTextSecondary, fontSize = 11.sp)
                }
                IconButton(onClick = { onSubtitleOffsetChange((subtitleOffsetMs + 100L).coerceAtMost(10_000L)) },
                    enabled = subtitleOffsetMs < 10_000L) {
                    Icon(Icons.Default.Add, contentDescription = "Show imported subtitles later", tint = PickerTextPrimary)
                }
                SyncStep("+0.5", "Show imported subtitles half a second later", subtitleOffsetMs < 10_000L) {
                    onSubtitleOffsetChange((subtitleOffsetMs + 500L).coerceAtMost(10_000L)) }
            }
            if (subtitleOffsetMs != 0L) androidx.compose.material3.TextButton(onClick = { onSubtitleOffsetChange(0L) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                colors = ButtonDefaults.textButtonColors(contentColor = PickerAccent)) { Text("Reset timing") }
        }
    }
    }
}

@Composable
private fun SubtitleTrackRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = PickerAccent, unselectedColor = PickerTextSecondary))
        Spacer(Modifier.width(12.dp))
        Text(label, color = PickerTextPrimary, fontSize = 14.sp)
    }
}

@Composable
private fun SyncStep(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = PickerAccent),
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }) { Text(label) }
}
