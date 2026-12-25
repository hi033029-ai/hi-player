package com.example.browser.gecko

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.ui.theme.AppAlertDialog

internal fun Context.isDefaultBrowser(): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
    else packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
}.getOrDefault(false)

/** Asks Android to make HiOne the default browser and reports the result. The menu and Settings share it. */
@Composable
internal fun rememberDefaultBrowserRequest(): () -> Unit {
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }
    var offerDefaultAppsSettings by remember { mutableStateOf(false) }
    fun openDefaultAppsSettings() {
        try { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
        catch (_: Exception) { notice = "Open Settings > Apps > Default apps > Browser app." }
    }
    // Android's role dialog needs to know which app is asking, so it must be
    // started for a result; a plain startActivity closes it without showing.
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.isDefaultBrowser()) notice = "HiOne is now your default browser."
        else offerDefaultAppsSettings = true
    }
    fun request() {
        if (context.isDefaultBrowser()) { notice = "HiOne is already your default browser."; return }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val roles = context.getSystemService(RoleManager::class.java)
                if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                    roleRequest.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
                    return
                }
            }
        } catch (_: Exception) { }
        openDefaultAppsSettings()
    }
    notice?.let { message -> AppAlertDialog(
        onDismissRequest = { notice = null }, title = { Text("Default browser") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { notice = null }) { Text("OK") } }) }
    if (offerDefaultAppsSettings) AppAlertDialog(
        onDismissRequest = { offerDefaultAppsSettings = false },
        title = { Text("Default browser not changed") },
        text = { Text("You can choose HiOne in Settings > Default apps > Browser app.") },
        confirmButton = { TextButton(onClick = { offerDefaultAppsSettings = false; openDefaultAppsSettings() }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { offerDefaultAppsSettings = false }) { Text("Not now") } })
    return ::request
}
