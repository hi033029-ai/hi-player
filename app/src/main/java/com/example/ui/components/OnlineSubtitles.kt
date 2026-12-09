package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PlayerPreferencesRepository
import com.example.util.OpenSubtitlesHelper
import com.example.util.OpenSubtitlesHelper.Problem
import com.example.util.PublicSubtitleSearch
import com.example.util.SubtitleQuery
import com.example.util.SubtitleSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private val SheetText = Color.White
private val SheetTextSecondary = Color(0xFFBDBDBD)
private val SheetAccent = Color(0xFF66B6FF)
private val SheetError = Color(0xFFFF8A80)

/**
 * Online subtitle search inside the (always dark) subtitle sheet.
 * OpenSubtitles when an API key is configured; public-domain Internet Archive
 * captions otherwise or on request. Every step shows its busy state, can be
 * stopped, and ends in a result or a short explanation.
 */
@Composable
internal fun OnlineSubtitles(videoTitle: String, load: (Uri) -> Unit) {
    var open by remember(videoTitle) { mutableStateOf(false) }
    if (!open) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = SheetText),
        ) { Text("Find subtitles online") }
        return
    }

    val context = LocalContext.current
    val preferences = remember { PlayerPreferencesRepository(context.applicationContext) }
    val settings by preferences.settingsFlow.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val cache = context.cacheDir
    val savedKey = settings?.openSubtitlesApiKey.orEmpty()
    val apiKey = OpenSubtitlesHelper.apiKey(savedKey)
    val languages = remember(context) {
        val locales = context.resources.configuration.locales
        (0 until locales.size()).flatMap { i ->
            val locale = locales[i]
            listOf(locale.toLanguageTag().lowercase(), locale.language.lowercase())
        }.distinct() + "en"
    }

    var title by remember { mutableStateOf(com.example.util.subtitleSearchTitle(videoTitle)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<SubtitleSearchResult>>(emptyList()) }
    var archiveResults by remember { mutableStateOf<List<PublicSubtitleSearch.Match>>(emptyList()) }
    var pendingDownload by remember { mutableStateOf<SubtitleSearchResult?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var username by remember(settings?.openSubtitlesUsername) { mutableStateOf(settings?.openSubtitlesUsername.orEmpty()) }
    var password by remember { mutableStateOf("") } // Memory only; cleared after each attempt.
    var signedInUser by remember { mutableStateOf(OpenSubtitlesHelper.signedInUser) }
    DisposableEffect(Unit) { onDispose { job?.cancel(); password = "" } }

    fun show(text: String?, error: Boolean = false) { message = text; messageIsError = error }
    fun copy(problem: Problem): String = when (problem) {
        Problem.NO_KEY -> "Online search needs an OpenSubtitles API key."
        Problem.BAD_KEY -> "OpenSubtitles didn't accept this app's API key. Check the key and try again."
        Problem.SIGN_IN_REQUIRED -> "Sign in with a free OpenSubtitles account to download."
        Problem.SIGN_IN_FAILED -> "Couldn't sign in. Check your OpenSubtitles username and password."
        Problem.QUOTA -> "Today's OpenSubtitles download limit for this account is used up. Try again tomorrow."
        Problem.BUSY -> "OpenSubtitles is busy right now. Wait a moment and try again."
        Problem.NETWORK -> "Couldn't reach the subtitle service. Check your connection and try again."
        Problem.BAD_FILE -> "That download wasn't a usable subtitle file. Try another result."
        Problem.SERVICE -> "The subtitle service didn't respond properly. Try again."
    }
    fun step(label: String, block: suspend () -> Unit) {
        if (job?.isActive == true) return // Ignore double taps while working.
        busyLabel = label
        show(null)
        job = scope.launch {
            try { block() }
            catch (cancel: CancellationException) { show("Stopped."); throw cancel }
            catch (e: OpenSubtitlesHelper.OpenSubtitlesException) {
                if (e.problem == Problem.SIGN_IN_REQUIRED) signedInUser = null
                show(copy(e.problem), error = true)
            }
            catch (_: Exception) { show("Something went wrong. Try again.", error = true) }
            finally { busyLabel = null }
        }
    }
    fun search() {
        val query = SubtitleQuery.from(title)
        if (query.title.isBlank()) { show("Enter the movie or series title.", error = true); return }
        pendingDownload = null
        step("Searching OpenSubtitles…") {
            results = emptyList(); archiveResults = emptyList()
            results = OpenSubtitlesHelper.search(apiKey, query, languages)
            show(if (results.isEmpty()) "No subtitles found. Try a shorter title or remove the year." else null)
        }
    }
    fun searchArchive() {
        val query = title.trim()
        if (query.isBlank()) { show("Enter the movie or series title.", error = true); return }
        pendingDownload = null
        step("Searching Internet Archive…") {
            results = emptyList(); archiveResults = emptyList()
            archiveResults = try { PublicSubtitleSearch.search(query) } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { throw OpenSubtitlesHelper.OpenSubtitlesException(Problem.NETWORK) }
            show(if (archiveResults.isEmpty()) "No public-domain captions found for this title." else null)
        }
    }
    fun download(result: SubtitleSearchResult) {
        step("Downloading ${result.languageName} subtitles…") {
            try {
                val file = OpenSubtitlesHelper.download(apiKey, result, cache)
                kotlin.coroutines.coroutineContext.ensureActive()
                load(Uri.fromFile(file))
                pendingDownload = null
                show("${result.languageName} subtitles loaded.")
            } catch (e: OpenSubtitlesHelper.OpenSubtitlesException) {
                if (e.problem == Problem.SIGN_IN_REQUIRED) pendingDownload = result
                throw e
            }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = SheetText, unfocusedTextColor = SheetText,
        focusedLabelColor = SheetAccent, unfocusedLabelColor = SheetTextSecondary,
        focusedBorderColor = SheetAccent, unfocusedBorderColor = SheetTextSecondary,
        cursorColor = SheetAccent,
    )
    val busy = busyLabel != null

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        Text("Online subtitles", color = SheetText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(title, { title = it }, label = { Text("Movie or episode title") }, singleLine = true,
            enabled = !busy, colors = fieldColors, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (apiKey.isNotBlank()) Button(onClick = ::search, enabled = !busy && title.isNotBlank()) { Text("Search") }
            else Button(onClick = ::searchArchive, enabled = !busy && title.isNotBlank()) { Text("Search public captions") }
            TextButton(onClick = { job?.cancel(); open = false }, colors = ButtonDefaults.textButtonColors(contentColor = SheetTextSecondary)) {
                Text("Close")
            }
        }

        if (apiKey.isBlank() && settings != null) {
            Text("OpenSubtitles search isn't set up in this build. Public captions cover only a few public-domain titles. " +
                "To search OpenSubtitles, paste a free API key from opensubtitles.com (Profile › API consumers).",
                color = SheetTextSecondary, fontSize = 12.sp)
            OutlinedTextField(keyInput, { keyInput = it }, label = { Text("OpenSubtitles API key") }, singleLine = true,
                enabled = !busy, colors = fieldColors, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation())
            TextButton(enabled = keyInput.isNotBlank() && !busy, onClick = {
                val key = keyInput.trim()
                step("Saving key…") { preferences.setOpenSubtitlesAccount(key, username); keyInput = ""; show("Key saved. Tap Search.") }
            }) { Text("Save key") }
        }

        busyLabel?.let { label ->
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = SheetAccent)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(label, color = SheetTextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { job?.cancel() }) { Text("Stop") }
            }
        }
        message?.let { Text(it, color = if (messageIsError) SheetError else SheetTextSecondary, fontSize = 13.sp) }

        val needsSignIn = pendingDownload
        if (needsSignIn != null && !busy) {
            Text("Downloads need a free OpenSubtitles account. Your password isn't saved.", color = SheetTextSecondary, fontSize = 12.sp)
            OutlinedTextField(username, { username = it }, label = { Text("OpenSubtitles username") }, singleLine = true,
                colors = fieldColors, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                colors = fieldColors, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = username.isNotBlank() && password.isNotEmpty(), onClick = {
                    val user = username.trim(); val secret = password
                    password = ""
                    step("Signing in…") {
                        OpenSubtitlesHelper.signIn(apiKey, user, secret)
                        signedInUser = OpenSubtitlesHelper.signedInUser
                        preferences.setOpenSubtitlesAccount(savedKey, user)
                        // Continue the download the user chose.
                        val file = OpenSubtitlesHelper.download(apiKey, needsSignIn, cache)
                        kotlin.coroutines.coroutineContext.ensureActive()
                        load(Uri.fromFile(file))
                        pendingDownload = null
                        show("${needsSignIn.languageName} subtitles loaded.")
                    }
                }) { Text("Sign in and download") }
                TextButton(onClick = { pendingDownload = null; password = ""; show(null) },
                    colors = ButtonDefaults.textButtonColors(contentColor = SheetTextSecondary)) { Text("Cancel") }
            }
        }
        signedInUser?.let { user ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("OpenSubtitles: $user", color = SheetTextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { OpenSubtitlesHelper.signOut(); signedInUser = null }) { Text("Sign out") }
            }
        }

        results.take(40).forEach { result ->
            Column(Modifier.fillMaxWidth().clickable(enabled = !busy) { download(result) }.padding(vertical = 8.dp)) {
                Text(buildString {
                    append(result.languageName)
                    if (result.hearingImpaired) append(" · SDH")
                    if (result.downloadCount > 0) append(" · ").append("%,d".format(result.downloadCount)).append(" downloads")
                }, color = SheetText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(result.release, color = SheetTextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        archiveResults.forEach { match ->
            Column(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                step("Downloading captions…") {
                    val file = PublicSubtitleSearch.download(match, cache)
                    kotlin.coroutines.coroutineContext.ensureActive()
                    load(Uri.fromFile(file))
                    show("Captions loaded.")
                }
            }.padding(vertical = 8.dp)) {
                Text(match.title, color = SheetText, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(match.file + " · public domain", color = SheetTextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (apiKey.isNotBlank() && !busy) TextButton(onClick = ::searchArchive,
            colors = ButtonDefaults.textButtonColors(contentColor = SheetTextSecondary)) { Text("Search public-domain captions instead") }
    }
}
