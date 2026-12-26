package com.example.ui.screens

import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.billing.PremiumStore
import com.example.model.VideoItem
import com.example.privatevault.PrivateVault
import com.example.security.AppLock
import com.example.security.UNLOCK_AUTHENTICATORS
import com.example.security.phoneCanUnlock
import com.example.ui.components.HideFromScreenshots
import com.example.ui.theme.AppAlertDialog
import com.example.ui.theme.LocalHiPalette

/** Full-screen private folder: PIN or fingerprint first, then the hidden videos and music. */
@Composable
fun PrivateFolderDialog(
    onDismiss: () -> Unit,
    onPlay: (VideoItem) -> Unit,
    onPlayAudio: ((com.example.model.AudioItem) -> Unit)? = null,
) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    val unlocked by PrivateVault.unlocked.collectAsState()
    val entries by PrivateVault.entries.collectAsState()
    val work by PrivateVault.work.collectAsState()
    val isPremium by PremiumStore.isPremium.collectAsState()
    var hasPin by remember { mutableStateOf(PrivateVault.hasPin(context)) }
    var resettingPin by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<PrivateVault.Entry?>(null) }
    var showMusic by remember { mutableStateOf(false) }

    var opensVideo by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { PrivateVault.refresh(context) }
    // Leaving the folder locks it. A private video opened from here keeps it open until the player is left.
    LockPrivateFolderOnLeave(unless = { opensVideo })
    // A new PIN may be chosen only while unlocked, never by whoever comes back to a half-finished reset.
    LaunchedEffect(unlocked) { if (!unlocked) { resettingPin = false; confirmDelete = null } }
    HideFromScreenshots()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false,
        securePolicy = SecureFlagPolicy.SecureOn)) {
        Column(Modifier.fillMaxSize().background(palette.background).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
                }
                Text("Private folder", color = palette.textPrimary, fontSize = 20.sp, modifier = Modifier.weight(1f))
                if (unlocked && hasPin) {
                    IconButton(onClick = { PrivateVault.lock() }) {
                        Icon(Icons.Default.Lock, contentDescription = "Lock", tint = palette.textPrimary)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            when {
                !isPremium && !PremiumStore.privateFolderUnlocked() && entries.isEmpty() && !hasPin -> {
                    Text(
                        "The private folder is part of HiOne Premium. It hides videos and music behind your PIN or fingerprint.",
                        color = palette.textSecondary, fontSize = 14.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { PremiumStore.showPremium(); onDismiss() }) { Text("See Premium") }
                }
                !hasPin || (resettingPin && unlocked) -> PinSetup(onDone = { pin ->
                    PrivateVault.setPin(context, pin)
                    hasPin = true
                    resettingPin = false
                })
                !unlocked -> PinUnlock(onForgot = {
                    systemUnlock(context, "Reset your private folder PIN") { resettingPin = true; PrivateVault.unlockedBySystem() }
                })
                else -> {
                    work?.let { current ->
                        val (label, done, total) = when (current) {
                            is PrivateVault.Work.Moving -> Triple("Moving ${current.name}", current.done, current.total)
                            is PrivateVault.Work.Restoring -> Triple("Putting back ${current.name}", current.done, current.total)
                        }
                        Text(label, color = palette.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(
                            progress = { if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        )
                    }
                    androidx.compose.material3.TabRow(
                        selectedTabIndex = if (showMusic) 1 else 0,
                        containerColor = palette.background,
                        contentColor = palette.primary,
                    ) {
                        androidx.compose.material3.Tab(selected = !showMusic, onClick = { showMusic = false },
                            text = { Text("Videos (${entries.count { !PrivateVault.isAudio(it) }})") })
                        androidx.compose.material3.Tab(selected = showMusic, onClick = { showMusic = true },
                            text = { Text("Music (${entries.count { PrivateVault.isAudio(it) }})") })
                    }
                    Spacer(Modifier.height(8.dp))
                    val shown = entries.filter { PrivateVault.isAudio(it) == showMusic }
                    if (shown.isEmpty()) {
                        Text(
                            if (showMusic) "No music here yet. To hide a song, select it in Music and tap Move to private folder."
                            else "Nothing here yet. To hide a video, open its menu in your videos and tap Move to private folder.",
                            color = palette.textSecondary, fontSize = 14.sp
                        )
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(shown, key = { it.id }) { entry ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(palette.surface, RoundedCornerShape(14.dp))
                                        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.name, color = palette.textPrimary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(formatPrivateSize(entry.sizeBytes), color = palette.textSecondary, fontSize = 12.sp)
                                    }
                                    IconButton(onClick = {
                                        if (PrivateVault.isAudio(entry) && onPlayAudio != null) onPlayAudio(PrivateVault.asAudioItem(entry))
                                        else { opensVideo = true; onPlay(PrivateVault.asVideoItem(entry)) }
                                    }) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = palette.primary)
                                    }
                                    IconButton(onClick = { PrivateVault.restore(context, entry) }, enabled = work == null) {
                                        Icon(Icons.Default.Restore, contentDescription = if (PrivateVault.isAudio(entry)) "Put back in music" else "Put back in videos", tint = palette.textPrimary)
                                    }
                                    IconButton(onClick = { confirmDelete = entry }, enabled = work == null) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = palette.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.takeIf { unlocked }?.let { entry ->
        AppAlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete for good?") },
            text = { Text("${entry.name} will be deleted for good. It can't be brought back.") },
            confirmButton = {
                TextButton(onClick = { PrivateVault.deleteForever(context, entry); confirmDelete = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}

/** Locks the private folder when this leaves the screen, but not when Android only rebuilds the screen. */
@Composable
fun LockPrivateFolderOnLeave(unless: () -> Boolean = { false }) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true && !unless()) PrivateVault.lock() }
    }
}

/** A private video was open when HiOne was left: it shows again only after the PIN or fingerprint. */
@Composable
fun PrivateVideoGate(onClose: () -> Unit) {
    val palette = LocalHiPalette.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Column(Modifier.fillMaxSize().background(palette.background).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close video", tint = palette.textPrimary)
                }
                Text("Private video", color = palette.textPrimary, fontSize = 20.sp, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            PinUnlock(onForgot = null)
        }
    }
}

@Composable
private fun PinSetup(onDone: (String) -> Unit) {
    val palette = LocalHiPalette.current
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Choose a PIN for your private folder", color = palette.textPrimary, fontSize = 16.sp)
        Text("Use 4 to 8 digits. You can also unlock with your fingerprint once the PIN is set.", color = palette.textSecondary, fontSize = 13.sp)
        PinField(first, "PIN") { first = it; error = null }
        PinField(second, "Repeat PIN") { second = it; error = null }
        error?.let { Text(it, color = palette.primary, fontSize = 13.sp) }
        Button(onClick = {
            error = when {
                first.length !in 4..8 -> "Use 4 to 8 digits."
                first != second -> "The two PINs don't match."
                else -> null
            }
            if (error == null) onDone(first)
        }) { Text("Save PIN") }
    }
}

@Composable
private fun PinUnlock(onForgot: (() -> Unit)?) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val canUseBiometric = remember { phoneCanUnlock(context) }
    val appLocked by AppLock.locked.collectAsState()
    LaunchedEffect(appLocked) {
        // One question at a time: the app's own lock comes first.
        if (canUseBiometric && !appLocked) systemUnlock(context, "Unlock your private folder") { PrivateVault.unlockedBySystem() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Enter your PIN", color = palette.textPrimary, fontSize = 16.sp)
        PinField(pin, "PIN") { pin = it; error = null }
        error?.let { Text(it, color = palette.primary, fontSize = 13.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                when (val result = PrivateVault.checkPin(context, pin)) {
                    PrivateVault.PinResult.Ok -> Unit
                    is PrivateVault.PinResult.Wrong -> { pin = ""; error = "Wrong PIN. ${result.triesLeft} tries left." }
                    is PrivateVault.PinResult.Locked -> { pin = ""; error = "Too many tries. Try again in ${pinWaitText(result.seconds)}." }
                }
            }, enabled = pin.length >= 4) { Text("Unlock") }
            if (canUseBiometric) {
                OutlinedButton(onClick = { systemUnlock(context, "Unlock your private folder") { PrivateVault.unlockedBySystem() } }) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Fingerprint")
                }
            }
        }
        onForgot?.let { TextButton(onClick = it) { Text("Forgot PIN?") } }
    }
}

@Composable
private fun PinField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> onChange(input.filter(Char::isDigit).take(8)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth()
    )
}

internal fun pinWaitText(seconds: Long): String {
    val minutes = (seconds + 59) / 60
    return when {
        seconds < 60 -> if (seconds == 1L) "1 second" else "$seconds seconds"
        minutes == 1L -> "1 minute"
        else -> "$minutes minutes"
    }
}

/** Fingerprint, face or the phone's own screen lock, through Android's own prompt. */
internal fun systemUnlock(context: Context, title: String, onSuccess: () -> Unit) {
    val activity = context.findFragmentActivity() ?: return
    if (!phoneCanUnlock(context)) {
        Toast.makeText(context, "Set a screen lock on your phone to use this.", Toast.LENGTH_LONG).show()
        return
    }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
    })
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(UNLOCK_AUTHENTICATORS)
            .build()
    )
}

internal tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

private fun formatPrivateSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}
