package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.backup.DriveBackup
import com.example.billing.PremiumStore
import com.example.drive.GoogleDriveSession
import com.example.ui.theme.LocalHiPalette
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.DateFormat
import java.util.Date

/** Settings panel: back up or restore watch progress, favorites and playlists (Premium). */
@Composable
fun DriveBackupPanel() {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    val scope = rememberCoroutineScope()
    val isPremium by PremiumStore.isPremium.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var lastBackup by remember { mutableLongStateOf(DriveBackup.lastBackupAt(context)) }
    var pending by remember { mutableStateOf<Pair<Boolean, GoogleDriveSession.Owner>?>(null) }

    fun execute(restore: Boolean, token: String) {
        scope.launch {
            try {
                val summary = if (restore) DriveBackup.restore(context, token) else DriveBackup.backUp(context, token)
                status = if (restore) "Restored ${summary.videos} video records and ${summary.playlists} new playlists."
                else "Backed up ${summary.videos} video records and ${summary.playlists} playlists."
                if (!restore) lastBackup = DriveBackup.lastBackupAt(context)
            } catch (c: CancellationException) { throw c
            } catch (e: DriveBackup.BackupException) { status = e.message
            } catch (_: Exception) { status = "Something went wrong. Nothing on this phone was changed."
            } finally { busy = false }
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val (restore, owner) = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            busy = false; status = "Drive permission wasn't given, so nothing changed."
            return@rememberLauncherForActivityResult
        }
        try {
            val auth = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data)
            execute(restore, DriveBackup.tokenFrom(auth, owner))
        } catch (e: DriveBackup.BackupException) { busy = false; status = e.message
        } catch (_: Exception) { busy = false; status = "Drive permission wasn't completed. Please try again." }
    }

    fun start(restore: Boolean) {
        if (busy) return
        val owner = GoogleDriveSession.owner() ?: run {
            status = "Sign in with Google first, in Google account above."
            return
        }
        val activity = context.findActivity() ?: return
        busy = true
        status = if (restore) "Restoring…" else "Backing up…"
        scope.launch {
            try {
                val result = Identity.getAuthorizationClient(activity).authorize(DriveBackup.request(owner)).await()
                if (result.hasResolution()) {
                    pending = restore to owner
                    consent.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent).intentSender).build())
                } else {
                    execute(restore, DriveBackup.tokenFrom(result, owner))
                }
            } catch (c: CancellationException) { throw c
            } catch (e: DriveBackup.BackupException) { busy = false; status = e.message
            } catch (_: Exception) { busy = false; status = "Drive backup isn't set up for HiOne yet, or Google Play services couldn't connect." }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Saves your watch progress, favorites and playlists to your own Google Drive, in a hidden HiOne folder. Videos themselves aren't uploaded.",
            color = palette.textSecondary, fontSize = 13.sp
        )
        if (!isPremium && !PremiumStore.featuresUnlocked()) {
            Text("Drive backup is part of HiOne Premium.", color = palette.textPrimary, fontSize = 13.sp)
            Button(onClick = { PremiumStore.showPremium() }) { Text("See Premium") }
            return@Column
        }
        Text(
            if (lastBackup > 0) "Last backup: " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastBackup))
            else "No backup yet.",
            color = palette.textPrimary, fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { start(restore = false) }, enabled = !busy) { Text("Back up now") }
            OutlinedButton(onClick = { start(restore = true) }, enabled = !busy) { Text("Restore") }
        }
        status?.let { Text(it, color = palette.textSecondary, fontSize = 13.sp) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
