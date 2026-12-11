package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.*
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.auth.GoogleAccountViewModel
import com.example.auth.SecureWebSessions
import com.example.ui.screens.HiProviderIcon
import com.example.ui.theme.LocalHiPalette

private tailrec fun Context.accountActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.accountActivity()
    else -> null
}

/** Android's own Google account screen: accounts added here are offered to every app's Google sign-in. */
private fun openDeviceGoogleAccounts(context: Context): Boolean {
    val add = android.content.Intent(android.provider.Settings.ACTION_ADD_ACCOUNT)
        .putExtra(android.provider.Settings.EXTRA_ACCOUNT_TYPES, arrayOf("com.google"))
    val sync = android.content.Intent(android.provider.Settings.ACTION_SYNC_SETTINGS)
    for (intent in listOf(add, sync)) {
        if (context !is Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    return false
}

@Composable
internal fun GoogleAccountCard(onPlayDriveMedia: (com.example.model.VideoItem) -> Unit = {}, model: GoogleAccountViewModel = viewModel(),
    includeDriveConnection: Boolean = true, premiumWindowRequest: Int = 0) {
    val palette = LocalHiPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val toolbarColor = palette.surface.toArgb()
    fun openWebsiteAccountChooser() {
        val activity = context.accountActivity() ?: return
        if (activity.isFinishing || activity.isDestroyed || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (SecureWebSessions.open(activity, SecureWebSessions.GOOGLE_ACCOUNT_CHOOSER, toolbarColor).isFailure) {
            Toast.makeText(activity, "Couldn't open Google website sign-in. Install or enable a browser with Custom Tabs, then retry.", Toast.LENGTH_LONG).show()
        }
    }
    var showDrive by remember { mutableStateOf(false) }
    var showPremiumWindow by remember { mutableStateOf(false) }
    // A locked Premium feature was tapped somewhere: open the Premium window.
    LaunchedEffect(premiumWindowRequest) { if (premiumWindowRequest > 0) showPremiumWindow = true }
    if (showPremiumWindow) PremiumWindow(onDismiss = { showPremiumWindow = false })
    val profile by model.profile.collectAsState()
    var confirmDelete by remember(profile?.uid) { mutableStateOf(false) }
    if (confirmDelete && profile != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete your HiOne account?") },
            text = { Text("Your HiOne sign-in profile will be permanently deleted. Your Google account, Drive files and local media will be kept.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; model.deleteAccount() }) { Text("Delete account") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    LaunchedEffect(profile?.uid) { showDrive = false }
    val busy by model.busy.collectAsState()
    val message by model.message.collectAsState()
    val awaitingChooser by model.awaitingChooser.collectAsState()
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val appInFront = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    // Google's chooser runs as its own screen, so HiOne is paused while it is up. If HiOne is
    // back in front and still waiting, the answer was lost: stop waiting and say so.
    // Google may take a few seconds to open its chooser, so only count it once it has opened.
    var chooserOpened by remember { mutableStateOf(false) }
    LaunchedEffect(awaitingChooser, appInFront) {
        if (!awaitingChooser) chooserOpened = false
        else if (!appInFront) chooserOpened = true
        if (awaitingChooser && appInFront && chooserOpened) {
            kotlinx.coroutines.delay(3_000)
            model.cancelSignIn("Google didn't return an account. Please try again. If it keeps happening, update Google Play services and restart your phone.")
        }
    }
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.surfaceBorder)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val photo = profile?.photoUrl
                if (photo != null) AsyncImage(photo, "Google account profile photo", Modifier.size(48.dp).clip(CircleShape))
                else Icon(Icons.Default.AccountCircle, null, Modifier.size(48.dp), tint = palette.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile?.name?.ifBlank { "Google account" } ?: "HiOne Google account", color = palette.textPrimary, fontWeight = FontWeight.Bold)
                    Text(profile?.email ?: "Official Google account chooser and authentication", color = palette.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            PremiumAccountRow(onClick = { showPremiumWindow = true })
            if (profile == null) {
                // Google's neutral button treatment and existing unmodified Google G artwork.
                OutlinedButton(enabled = model.configured && !busy, onClick = {
                    context.accountActivity()?.let { activity -> model.signIn(activity) }
                },
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = Color(0xFF1F1F1F)),
                    border = BorderStroke(1.dp, Color(0xFF747775))) {
                    HiProviderIcon("Google", 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(if (busy) "Signing in…" else "Sign in with Google")
                }
                if (busy) {
                    TextButton(onClick = { model.cancelSignIn() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Cancel sign-in")
                    }
                }
                Text("Choose an account to sign in to HiOne. To sign in to a website, open the website and use its sign-in button in the browser.", color = palette.textSecondary)
                if (!model.configured) Text("Google sign-in setup required: configure the OAuth Web client ID and enable Google in Firebase Authentication.", color = palette.textSecondary)
            } else {
                Text("Signed in to HiOne. Your session is managed by Firebase Authentication.", color = palette.textSecondary)
            }
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            // One swipeable row of small buttons; each keeps what it did before.
            val rowButtonPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (profile != null) {
                    OutlinedButton(enabled = !busy, onClick = { openWebsiteAccountChooser() }, contentPadding = rowButtonPadding) {
                        Text("Google website sign-in", fontSize = 13.sp, maxLines = 1)
                    }
                    OutlinedButton(enabled = !busy, onClick = model::signOut, contentPadding = rowButtonPadding) {
                        Text("Sign out", fontSize = 13.sp, maxLines = 1)
                    }
                    OutlinedButton(enabled = !busy, onClick = { confirmDelete = true }, contentPadding = rowButtonPadding) {
                        Text("Delete account", fontSize = 13.sp, maxLines = 1)
                    }
                }
                OutlinedButton(onClick = {
                    runCatching { uriHandler.openUri("https://github.com/hi033029-ai/hi-player/blob/fix/popup-confirmation-source-only/docs/privacy.md") }
                        .onFailure { Toast.makeText(context, "Could not open privacy policy.", Toast.LENGTH_SHORT).show() }
                }, contentPadding = rowButtonPadding) { Text("Privacy policy", fontSize = 13.sp, maxLines = 1) }
                // Independent of HiOne sign-in, so it stays usable while sign-in is in progress.
                OutlinedButton(onClick = {
                    if (!openDeviceGoogleAccounts(context)) Toast.makeText(context, "Open Android Settings > Accounts to add a Google account.", Toast.LENGTH_LONG).show()
                }, contentPadding = rowButtonPadding) { Text("Add Google account to phone", fontSize = 13.sp, maxLines = 1) }
            }
            message?.let { Text(it, color = palette.textSecondary) }
            if (includeDriveConnection && profile != null) FilledTonalButton(enabled = !busy, onClick = { showDrive = true }) { Text("My Drive · videos & music") }

        }
    }
    if (showDrive && profile != null) GoogleDriveBrowserSheet(onDismiss = { showDrive = false }, onPlay = onPlayDriveMedia)
}

@Composable
internal fun GoogleAccountAvatar(onClick: () -> Unit, model: GoogleAccountViewModel = viewModel()) {
    val profile by model.profile.collectAsState()
    val palette = LocalHiPalette.current
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        val photo = profile?.photoUrl
        if (photo != null) AsyncImage(photo, "Google account settings", Modifier.size(30.dp).clip(CircleShape))
        else Icon(Icons.Default.AccountCircle, "Google account settings", tint = palette.textPrimary)
    }
}

/** Same activity-scoped Firebase account as Settings; never a WebView login. */
@Composable
internal fun GoogleAccountDialog(
    onDismiss: () -> Unit,
    onPlayDriveMedia: (com.example.model.VideoItem) -> Unit = {},
    model: GoogleAccountViewModel = viewModel(),
) {
    val palette = LocalHiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.background,
        title = { Text("HiOne account", color = palette.textPrimary) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                GoogleAccountCard(onPlayDriveMedia = onPlayDriveMedia, model = model)
                Text("This account is shared across HiOne settings, browser controls and the player. Websites keep their own sign-in: Google signs you in on its own pages, and HiOne never copies passwords or tokens into websites.", color = palette.textSecondary)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** App identity only: never implies the displayed website has authenticated. */
@Composable
internal fun GoogleAccountStatusRow(
    profile: com.example.auth.GoogleAccountProfile?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalHiPalette.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val photo = profile?.photoUrl
        if (photo != null) AsyncImage(photo, "HiOne account photo", Modifier.size(40.dp).clip(CircleShape))
        else Icon(Icons.Default.AccountCircle, null, Modifier.size(40.dp), tint = palette.textPrimary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (profile != null) "Signed in to HiOne" else "HiOne account: not signed in",
                color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
            if (profile != null) {
                if (profile.name.isNotBlank()) Text(profile.name, color = palette.textPrimary)
                if (profile.email.isNotBlank()) Text(profile.email, color = palette.textPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val premiumGradient = androidx.compose.ui.graphics.Brush.linearGradient(
    listOf(Color(0xFFFFB300), Color(0xFFFF4081), Color(0xFF7C4DFF))
)

/** Colourful Premium line on the account card; tapping it opens the Premium window. */
@Composable
private fun PremiumAccountRow(onClick: () -> Unit) {
    val palette = LocalHiPalette.current
    val isPremium by com.example.billing.PremiumStore.isPremium.collectAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, premiumGradient, RoundedCornerShape(12.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(premiumGradient).padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.WorkspacePremium, null, Modifier.size(14.dp), tint = Color.White)
                Spacer(Modifier.width(4.dp))
                Text(if (isPremium) "PREMIUM ON" else "PREMIUM", color = Color.White,
                    fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (isPremium) "HiOne Premium is on" else "Get HiOne Premium",
                style = androidx.compose.ui.text.TextStyle(brush = premiumGradient),
                fontWeight = FontWeight.Bold,
            )
            Text("No ads, early access, private folder, Drive backup", color = palette.textSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = palette.textSecondary)
    }
}

/** Premium features and price. Paying goes through Google Play, which offers card, Google Pay and other methods. */
@Composable
private fun PremiumWindow(onDismiss: () -> Unit) {
    val palette = LocalHiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.background,
        title = {
            Text("HiOne Premium", style = androidx.compose.ui.text.TextStyle(brush = premiumGradient), fontWeight = FontWeight.Bold)
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                com.example.ui.screens.PremiumEarlyAccessPanel(showHeading = false)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
