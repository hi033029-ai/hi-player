package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.model.AspectRatioMode
import com.example.model.VideoTrackInfo
import com.example.ui.KeepPlayerPictureBehindDialog
import com.example.ui.theme.AppDropdownMenu

/**
 * The player's one-tap pickers: each lists its choices in a bottom window and marks the current
 * one. They open over a playing video, so none may change its brightness or HDR colour mode.
 */
@Composable
fun AspectRatioSheet(
    visible: Boolean,
    current: AspectRatioMode,
    onSelect: (AspectRatioMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AppDropdownMenu(visible, onDismiss, title = "Screen size") {
        KeepPlayerPictureBehindDialog()
        AspectRatioMode.entries.forEach { mode ->
            ChoiceRow(mode.displayName, selected = mode == current) { onSelect(mode) }
        }
    }
}

@Composable
fun EqualizerPresetSheet(
    visible: Boolean,
    current: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AppDropdownMenu(visible, onDismiss, title = "Equalizer presets") {
        KeepPlayerPictureBehindDialog()
        EqualizerPresetNames.forEach { preset ->
            ChoiceRow(preset, selected = preset == current) { onSelect(preset) }
        }
    }
}

@Composable
fun AudioTrackSheet(
    audioTracks: List<VideoTrackInfo>,
    onSelectTrack: (VideoTrackInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    AppDropdownMenu(expanded = true, onDismissRequest = onDismiss, title = "Audio language") {
        KeepPlayerPictureBehindDialog()
        if (audioTracks.isEmpty()) {
            Text("Default Stereo Stream (Internal)", Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                style = MaterialTheme.typography.bodyMedium)
        }
        audioTracks.forEach { track ->
            ChoiceRow(
                audioTrackTitle(track),
                detail = audioTrackChannels(track) + if (track.isSupported) "" else " · Not supported on this device",
                selected = track.isSelected,
                enabled = track.isSupported,
            ) { onSelectTrack(track) }
        }
    }
}

/** One choice in a bottom window, with a tick on the current one. */
@Composable
internal fun ChoiceRow(
    label: String,
    selected: Boolean,
    detail: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(label)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        },
        leadingIcon = {
            if (selected) Icon(Icons.Default.Check, contentDescription = null) else Spacer(Modifier.size(24.dp))
        },
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected },
    )
}

private fun audioTrackTitle(track: VideoTrackInfo): String {
    val label = track.label.trim()
    if (label.isNotEmpty() && !label.equals("und", ignoreCase = true) && !label.equals("unknown", ignoreCase = true)) {
        return label
    }
    return when (track.language?.lowercase()) {
        "hi", "hin" -> "Hindi"
        "en", "eng" -> "English"
        "ta", "tam" -> "Tamil"
        "te", "tel" -> "Telugu"
        "ml", "mal" -> "Malayalam"
        "kn", "kan" -> "Kannada"
        "bn", "ben" -> "Bengali"
        else -> "Audio track"
    }
}

private fun audioTrackChannels(track: VideoTrackInfo): String {
    return when (track.channelCount) {
        1 -> "Mono · 1.0"
        2 -> "Stereo · 2.0"
        6 -> "Surround · 5.1"
        8 -> "Surround · 7.1"
        in 3..5 -> "${track.channelCount} channels"
        else -> "Audio stream"
    }
}
