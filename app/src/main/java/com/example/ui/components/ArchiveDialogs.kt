package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AppAlertDialog
import com.example.ui.theme.LocalHiPalette

/**
 * Asks for an archive's password. The text lives only in this dialog's memory (never in saved
 * state) and is handed over as a CharArray that the extractor wipes when it is done.
 */
@Composable
fun ArchivePasswordDialog(archiveName: String, wrongPassword: Boolean, onExtract: (CharArray) -> Unit, onDismiss: () -> Unit) {
    val palette = LocalHiPalette.current
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val submit = {
        if (password.isNotEmpty()) {
            val chars = password.toCharArray()
            password = ""
            onExtract(chars)
        }
    }
    AppAlertDialog(
        onDismissRequest = { password = ""; onDismiss() },
        title = { Text("Enter password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (wrongPassword) "That password didn't open $archiveName. Check it and try again."
                    else "$archiveName is locked with a password.",
                    color = if (wrongPassword) MaterialTheme.colorScheme.error else palette.textPrimary,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (visible) "Hide password" else "Show password", tint = palette.textSecondary)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedBorderColor = palette.primary,
                        unfocusedBorderColor = palette.surfaceBorder,
                    ),
                )
                Text("HiOne uses it only for this extraction and doesn't save it.", color = palette.textSecondary)
            }
        },
        confirmButton = { TextButton(enabled = password.isNotEmpty(), onClick = submit) { Text("Extract", color = palette.primary) } },
        dismissButton = { TextButton(onClick = { password = ""; onDismiss() }) { Text("Cancel", color = palette.textSecondary) } },
        containerColor = palette.surfaceElevated,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textSecondary,
    )
}

/** Confirms deleting an archive (and its other parts) after extracting it. */
@Composable
fun DeleteArchiveDialog(archiveName: String, parts: Int, folder: String, busy: Boolean, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalHiPalette.current
    AppAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (parts > 1) "Delete the $parts archive parts?" else "Delete the archive?") },
        text = {
            Text(
                (if (parts > 1) "$archiveName and its other parts will be deleted from your phone." else "$archiveName will be deleted from your phone.") +
                    " The extracted files stay in $folder. This can't be undone.",
                color = palette.textPrimary,
            )
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = onDelete) {
                Text(if (busy) "Deleting…" else "Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel", color = palette.textSecondary) } },
        containerColor = palette.surfaceElevated,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textSecondary,
    )
}
