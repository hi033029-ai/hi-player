package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.Mp3Converter
import com.example.ui.theme.AppAlertDialog as AlertDialog
import com.example.ui.theme.LocalHiPalette

/** Asks before converting, so a tap in a menu never starts a long job by surprise. */
@Composable
fun Mp3ConvertConfirmDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalHiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Convert to MP3?") },
        text = {
            Text(
                "HiOne saves the sound of \"$title\" as an MP3 in Music/HiOne. The video stays as it is.",
                color = palette.textSecondary,
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Convert") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Progress while an MP3 is being made, then where it was saved or why it couldn't be. */
@Composable
fun Mp3ConvertStatusDialog() {
    val palette = LocalHiPalette.current
    val state by Mp3Converter.state.collectAsState()
    when (val current = state) {
        is Mp3Converter.State.Idle -> Unit
        is Mp3Converter.State.Running -> AlertDialog(
            onDismissRequest = { },
            title = { Text("Making MP3") },
            text = {
                Column {
                    Text(current.title, color = palette.textPrimary, maxLines = 2)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { current.progress },
                        color = palette.primary,
                        trackColor = palette.surfaceElevated,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("${(current.progress * 100).toInt()}%", color = palette.textSecondary, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { Mp3Converter.cancel() }) { Text("Cancel") } },
        )
        is Mp3Converter.State.Done -> AlertDialog(
            onDismissRequest = { Mp3Converter.dismiss() },
            title = { Text("MP3 saved") },
            text = { Text("Saved to ${current.savedTo}. You'll find it in Music.", color = palette.textSecondary) },
            confirmButton = { TextButton(onClick = { Mp3Converter.dismiss() }) { Text("OK") } },
        )
        is Mp3Converter.State.Failed -> AlertDialog(
            onDismissRequest = { Mp3Converter.dismiss() },
            title = { Text("MP3 not made") },
            text = { Text(current.reason, color = palette.textSecondary) },
            confirmButton = { TextButton(onClick = { Mp3Converter.dismiss() }) { Text("OK") } },
        )
    }
}
