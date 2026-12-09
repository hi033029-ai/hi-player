package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalHiPalette
import com.example.util.FreeSubtitles
import com.example.util.FreeSubtitles.Problem
import com.example.util.PublicSubtitleSearch
import com.example.util.SubtitleQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

// Colours follow the theme selected in the app, like the rest of the subtitle sheet.
private val SheetText: Color @Composable get() = LocalHiPalette.current.textPrimary
private val SheetTextSecondary: Color @Composable get() = LocalHiPalette.current.textSecondary
private val SheetAccent: Color @Composable get() = LocalHiPalette.current.primary
private val SheetError: Color @Composable get() = if (LocalHiPalette.current.isDark) Color(0xFFFF8A80) else Color(0xFFC62828)

/**
 * Free online subtitles inside the subtitle sheet: no API key
 * and no account. Every step shows its busy state, can be stopped, and ends
 * in a result or a short explanation.
 */
@Composable
internal fun OnlineSubtitles(videoTitle: String, load: (Uri) -> Unit, onLoaded: () -> Unit = {},
    videoUri: Uri? = null, videoSizeBytes: Long = 0L) {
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
    val scope = rememberCoroutineScope()
    val cache = context.cacheDir
    val languages = remember(context) {
        val locales = context.resources.configuration.locales
        ((0 until locales.size()).map { locales[it].toLanguageTag().lowercase() } + "en").distinct()
    }
    val initial = remember(videoTitle) { SubtitleQuery.from(com.example.util.subtitleSearchTitle(videoTitle)) }

    var title by remember { mutableStateOf(initial.title + (initial.year?.let { " $it" } ?: "")) }
    var season by remember { mutableStateOf(initial.season?.toString().orEmpty()) }
    var episode by remember { mutableStateOf(initial.episode?.toString().orEmpty()) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var titles by remember { mutableStateOf<List<FreeSubtitles.Title>>(emptyList()) }
    var chosen by remember { mutableStateOf<FreeSubtitles.Title?>(null) }
    var results by remember { mutableStateOf<List<FreeSubtitles.Subtitle>>(emptyList()) }
    var archiveResults by remember { mutableStateOf<List<PublicSubtitleSearch.Match>>(emptyList()) }
    // Read once: the file name, size and fingerprint pick subtitles made for this release.
    var videoFile by remember { mutableStateOf<FreeSubtitles.VideoFile?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    fun show(text: String?, error: Boolean = false) { message = text; messageIsError = error }
    fun copy(problem: Problem): String = when (problem) {
        Problem.NETWORK -> "Couldn't reach the subtitle service. Check your connection and try again."
        Problem.SERVICE -> "The subtitle service didn't respond properly. Try again in a moment."
        Problem.BAD_FILE -> "That download wasn't a usable subtitle file. Try another one."
    }
    fun step(label: String, block: suspend () -> Unit) {
        if (job?.isActive == true) return // Ignore double taps while working.
        busyLabel = label
        show(null)
        job = scope.launch {
            try { block() }
            catch (cancel: CancellationException) { show("Stopped."); throw cancel }
            catch (e: FreeSubtitles.FreeSubtitlesException) { show(copy(e.problem), error = true) }
            catch (_: Exception) { show("Something went wrong. Try again.", error = true) }
            finally { busyLabel = null }
        }
    }
    fun query(): SubtitleQuery {
        val typed = SubtitleQuery.from(title)
        return typed.copy(season = season.toIntOrNull() ?: typed.season, episode = episode.toIntOrNull() ?: typed.episode)
    }
    suspend fun loadSubtitles(target: FreeSubtitles.Title) {
        chosen = target
        results = emptyList()
        busyLabel = "Finding subtitles for ${target.name}…"
        if (videoFile == null && videoUri != null) videoFile = FreeSubtitles.describe(context, videoUri, videoTitle, videoSizeBytes)
        results = FreeSubtitles.subtitles(target, query(), languages, videoFile)
        show(if (results.isEmpty()) "No subtitles found for ${target.name}" +
            (if (target.series) " season ${query().season ?: 1}, episode ${query().episode ?: 1}." else ".") else null)
    }
    fun search() {
        val q = query()
        if (q.title.isBlank()) { show("Enter the movie or series title.", error = true); return }
        step("Searching…") {
            titles = emptyList(); chosen = null; results = emptyList(); archiveResults = emptyList()
            titles = FreeSubtitles.findTitles(q)
            val best = titles.firstOrNull()
            if (best == null) show("No movie or series matched “${q.title}”. Check the spelling or try a shorter title.")
            else loadSubtitles(best)
        }
    }
    fun searchArchive() {
        val q = title.trim()
        if (q.isBlank()) { show("Enter the movie or series title.", error = true); return }
        step("Searching public-domain captions…") {
            results = emptyList(); archiveResults = emptyList()
            archiveResults = try { PublicSubtitleSearch.search(q) } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { throw FreeSubtitles.FreeSubtitlesException(Problem.NETWORK) }
            show(if (archiveResults.isEmpty()) "No public-domain captions found for this title." else null)
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = SheetText, unfocusedTextColor = SheetText,
        focusedLabelColor = SheetAccent, unfocusedLabelColor = SheetTextSecondary,
        focusedBorderColor = SheetAccent, unfocusedBorderColor = SheetTextSecondary,
        cursorColor = SheetAccent,
    )
    val busy = busyLabel != null
    val showEpisodeFields = chosen?.series == true || season.isNotEmpty() || episode.isNotEmpty()

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(color = SheetTextSecondary.copy(alpha = 0.2f))
        Text("Online subtitles · free, no account", color = SheetText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(title, { title = it }, label = { Text("Movie or series title") }, singleLine = true,
            enabled = !busy, colors = fieldColors, modifier = Modifier.fillMaxWidth())
        if (showEpisodeFields) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(season, { value -> season = value.filter(Char::isDigit).take(2) }, label = { Text("Season") }, singleLine = true,
                enabled = !busy, colors = fieldColors, modifier = Modifier.width(110.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(episode, { value -> episode = value.filter(Char::isDigit).take(3) }, label = { Text("Episode") }, singleLine = true,
                enabled = !busy, colors = fieldColors, modifier = Modifier.width(110.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = ::search, enabled = !busy && title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = SheetAccent, contentColor = LocalHiPalette.current.surface)) { Text("Search") }
            TextButton(onClick = { job?.cancel(); open = false }, colors = ButtonDefaults.textButtonColors(contentColor = SheetTextSecondary)) {
                Text("Close")
            }
        }

        busyLabel?.let { label ->
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = SheetAccent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = SheetTextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { job?.cancel() }, colors = ButtonDefaults.textButtonColors(contentColor = SheetAccent)) { Text("Stop") }
            }
        }
        message?.let { Text(it, color = if (messageIsError) SheetError else SheetTextSecondary, fontSize = 13.sp) }

        // The matched title, with the other matches one tap away if it guessed wrong.
        if (titles.size > 1 || chosen != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            titles.forEach { item ->
                FilterChip(
                    selected = item.imdbId == chosen?.imdbId,
                    enabled = !busy,
                    onClick = { if (item.imdbId != chosen?.imdbId) step("Finding subtitles…") { loadSubtitles(item) } },
                    label = { Text(item.name + " · " + (if (item.series) "Series" else "Movie") +
                        (item.year.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""), maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(labelColor = SheetText, selectedLabelColor = SheetText,
                        selectedContainerColor = SheetAccent.copy(alpha = 0.25f),
                        disabledLabelColor = SheetTextSecondary, disabledSelectedContainerColor = SheetAccent.copy(alpha = 0.15f)),
                )
            }
        }
        if (chosen?.series == true && !busy) TextButton(onClick = { chosen?.let { target -> step("Finding subtitles…") { loadSubtitles(target) } } },
            colors = ButtonDefaults.textButtonColors(contentColor = SheetAccent)) {
            Text("Show subtitles for season ${season.ifBlank { "1" }}, episode ${episode.ifBlank { "1" }}")
        }

        // Say exactly what is being matched, so a wrong guess is easy to spot and change.
        chosen?.let { target ->
            val q = query()
            if (results.isNotEmpty()) Text(
                "Subtitles for " + target.name + (target.year.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                    (if (target.series) " · Season ${q.season ?: 1}, Episode ${q.episode ?: 1}" else " · Movie") +
                    (if (videoFile?.hash != null) " · matched to this file first" else ""),
                color = SheetTextSecondary, fontSize = 12.sp)
        }
        results.take(60).forEach { subtitle ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = !busy) {
                    step("Downloading ${subtitle.languageName} subtitles…") {
                        val file = FreeSubtitles.download(subtitle, cache)
                        kotlin.coroutines.coroutineContext.ensureActive()
                        load(Uri.fromFile(file))
                        show("${subtitle.languageName} subtitles loaded.")
                        onLoaded() // Close the sheet so the subtitles are visible on the video.
                    }
                }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(subtitle.languageName, color = SheetText, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text("Option ${subtitle.number}", color = SheetTextSecondary, fontSize = 12.sp)
            }
        }
        archiveResults.forEach { match ->
            Column(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                step("Downloading captions…") {
                    val file = PublicSubtitleSearch.download(match, cache)
                    kotlin.coroutines.coroutineContext.ensureActive()
                    load(Uri.fromFile(file))
                    show("Captions loaded.")
                    onLoaded()
                }
            }.padding(vertical = 8.dp)) {
                Text(match.title, color = SheetText, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(match.file + " · public domain", color = SheetTextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!busy && message != null && results.isEmpty() && archiveResults.isEmpty()) TextButton(onClick = ::searchArchive,
            colors = ButtonDefaults.textButtonColors(contentColor = SheetAccent)) { Text("Try public-domain captions") }
    }
}
