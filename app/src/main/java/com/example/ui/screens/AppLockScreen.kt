package com.example.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.security.AppLock
import com.example.ui.components.HideFromScreenshots
import com.example.ui.components.HiPlayerLogoBadge
import com.example.ui.theme.LocalHiPalette

/** Covers everything, open windows included, until Android confirms it is the phone's owner. */
@Composable
fun AppLockGate() {
    val context = LocalContext.current
    val enabled by AppLock.enabled.collectAsState()
    val locked by AppLock.locked.collectAsState()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Blanks only the recent-apps preview; screenshots keep working.
        LaunchedEffect(enabled) { context.findFragmentActivity()?.setRecentsScreenshotEnabled(!enabled) }
    } else if (enabled) HideFromScreenshots()
    if (!locked) return
    val unlock = { systemUnlock(context, "Unlock HiOne") { AppLock.unlock() } }
    LaunchedEffect(Unit) { unlock() }
    Dialog(
        onDismissRequest = { context.findFragmentActivity()?.moveTaskToBack(true) },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false,
            securePolicy = SecureFlagPolicy.SecureOn),
    ) { AppLockContent(onUnlock = unlock) }
}

@Composable
internal fun AppLockContent(onUnlock: () -> Unit) {
    val palette = LocalHiPalette.current
    Column(
        Modifier.fillMaxSize().background(palette.background).padding(20.dp).testTag("app_lock_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            HiPlayerLogoBadge(size = 72.dp, shape = RoundedCornerShape(percent = 38))
            Spacer(Modifier.height(16.dp))
            Text("HiOne is locked", color = palette.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("Use your fingerprint or screen lock to open it.", color = palette.textSecondary, fontSize = 14.sp,
                lineHeight = 20.sp, textAlign = TextAlign.Center)
        }
        Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("app_lock_unlock")) {
            Text("Unlock")
        }
    }
}
