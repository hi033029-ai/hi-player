package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.model.AudioItem
import com.example.ui.components.FocusedLyricsView
import com.example.ui.components.NeonSeekBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.ui.components.AudioTrackThumbnail
import com.example.player.findActivity
import com.example.ui.theme.HiPaletteScope
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.animatedThemePalette
import com.example.ui.theme.contrastContentColor
import com.example.ui.theme.HiThemePalette
import com.example.util.AudioArtworkCache
import com.example.util.AudioArtworkColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Metadata stays above the flexible lyrics pane; transport controls never scroll away. */
@Composable
fun FullScreenAudioPlayerScreen(
    track: AudioItem, isPlaying: Boolean, currentPos: Long, duration: Long, eqPreset: String,
    activeSubtitle: String?, lyricsEnabled: Boolean = false, lyricsText: String? = null,
    activeLyricLineIndex: Int = -1, onTogglePlay: () -> Unit, onNext: () -> Unit, onPrevious: () -> Unit,
    onSeek: (Long) -> Unit, onOpenEq: () -> Unit, onOpenSubtitleSearch: () -> Unit,
    onLyricsTap: () -> Unit = {}, onBack: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier,
    lyricsMessage: String? = null, lyricsLoading: Boolean = false, lyricsRetryable: Boolean = false,
    onRetryLyrics: () -> Unit = {},
    lyricsOffsetMs: Long = 0L, onLyricsOffsetChange: ((Long) -> Unit)? = null,
    shuffleEnabled: Boolean = false, repeatMode: Int = 0,
    onToggleShuffle: () -> Unit = {}, onCycleRepeat: () -> Unit = {},
) {
    val basePalette = LocalHiPalette.current
    val appContext = LocalContext.current.applicationContext
    val artworkKey = remember(track) { "${AudioArtworkCache.key(track)}:${track.artworkUrl.orEmpty()}" }
    // The last song's colours stay until the next song's are ready, then fade into them.
    var artworkPalette by remember(basePalette) { mutableStateOf<HiThemePalette?>(null) }
    LaunchedEffect(artworkKey, basePalette) {
        val bitmap = AudioArtworkCache.load(appContext, track)
        artworkPalette = bitmap?.let { sampled ->
            withContext(Dispatchers.Default) { AudioArtworkColor.palette(basePalette, sampled) }
        }
    }
    val target = artworkPalette ?: basePalette
    val palette = animatedThemePalette(target)
    PlayerSystemBars(dark = target.isDark)
    val total = duration.takeIf { it > 0 } ?: track.durationMs.coerceAtLeast(0)
    val position = currentPos.coerceIn(0, total.coerceAtLeast(0))
    val progress = if (total > 0) (position.toFloat() / total).coerceIn(0f, 1f) else 0f
    fun clock(ms: Long): String = "%02d:%02d".format(java.util.Locale.US, ms / 60000, ms / 1000 % 60)
    BackHandler(onBack = onBack)
    // One background for the whole window, behind the clock and the phone's buttons too.
    val shades = palette.backgroundGradient ?: listOf(palette.background, palette.background)
    val chipFill = palette.textPrimary.copy(alpha = 0.08f)
    HiPaletteScope(palette) {
    Surface(modifier.fillMaxSize().testTag("full_screen_audio_player"), color = palette.background) {
        val sideways = com.example.ui.components.isSidewaysPhone()
        PlayerPanes(sideways, Modifier.fillMaxSize().background(Brush.verticalGradient(shades))
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
            Row(Modifier.fillMaxWidth().testTag("audio_song_header"), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.KeyboardArrowDown, "Minimize player", tint = palette.textPrimary)
                }
                // The words take the middle of the window, so the picture moves up here.
                if (lyricsEnabled) {
                    AudioTrackThumbnail(track, Modifier.size(44.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(track.title, maxLines = if (sideways) 1 else 2, overflow = TextOverflow.Ellipsis, color = palette.textPrimary,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = palette.textSecondary, fontSize = 12.sp)
                }
                IconButton(onClick = onCancel, modifier = Modifier.testTag("cancel_audio_player")) {
                    Icon(Icons.Default.Close, "Stop music", tint = palette.textSecondary)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = lyricsEnabled, onClick = onOpenSubtitleSearch,
                    label = { Text(if (lyricsEnabled) "Lyrics on" else "Lyrics") },
                    leadingIcon = { Icon(Icons.Default.Subtitles, null, Modifier.size(16.dp)) },
                    border = null,
                    colors = FilterChipDefaults.filterChipColors(containerColor = chipFill, labelColor = palette.textPrimary,
                        iconColor = palette.textSecondary,
                        selectedContainerColor = palette.primary.copy(alpha = 0.22f),
                        selectedLabelColor = palette.textPrimary,
                        selectedLeadingIconColor = palette.primary))
                AssistChip(onClick = onOpenEq, label = { Text("Equalizer · $eqPreset", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Default.Equalizer, null, Modifier.size(16.dp)) },
                    trailingIcon = if (com.example.ui.components.premiumMarksShown()) ({ com.example.ui.components.PremiumMark() }) else null,
                    modifier = Modifier.weight(1f), border = null,
                    colors = AssistChipDefaults.assistChipColors(containerColor = chipFill, labelColor = palette.textPrimary,
                        leadingIconContentColor = palette.textSecondary))
            }
            }
            BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = 6.dp).testTag("audio_lyrics_area"),
                contentAlignment = Alignment.Center) {
                val artSize = minOf(maxWidth, maxHeight, 320.dp)
                androidx.compose.animation.Crossfade(lyricsEnabled, label = "lyricsMode") { showLyrics ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (showLyrics) {
                            FocusedLyricsView(lyricsText, activeLyricLineIndex, lyricsMessage, lyricsLoading,
                                lyricsRetryable, onRetryLyrics, isPlaying = isPlaying,
                                offsetMs = lyricsOffsetMs, onOffsetChange = onLyricsOffsetChange)
                        } else {
                            AudioTrackThumbnail(track, modifier = Modifier.size(artSize),
                                shape = RoundedCornerShape(20.dp), large = true)
                        }
                    }
                }
            }
            Column {
            Column(Modifier.fillMaxWidth()) {
                var scrub by remember { mutableStateOf<Float?>(null) }
                NeonSeekBar(
                    progress = progress,
                    enabled = total > 0,
                    startColor = palette.primary,
                    endColor = palette.primary,
                    trackColor = palette.primary.copy(alpha = 0.24f),
                    onScrub = { scrub = it },
                    onSeekFraction = { fraction -> onSeek((fraction * total).toLong()) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(clock(scrub?.let { (it * total).toLong() } ?: position), color = palette.textSecondary, fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onToggleShuffle, modifier = Modifier.testTag("audio_shuffle")) {
                            Icon(Icons.Default.Shuffle, if (shuffleEnabled) "Shuffle on" else "Shuffle off",
                                tint = if (shuffleEnabled) palette.primary else palette.textSecondary)
                        }
                        IconButton(onClick = onCycleRepeat, modifier = Modifier.testTag("audio_repeat")) {
                            Icon(if (repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                when (repeatMode) {
                                    androidx.media3.common.Player.REPEAT_MODE_ONE -> "Repeat this track"
                                    androidx.media3.common.Player.REPEAT_MODE_ALL -> "Repeat all"
                                    else -> "Repeat off"
                                },
                                tint = if (repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) palette.primary else palette.textSecondary)
                        }
                    }
                    Text(clock(total), color = palette.textSecondary, fontSize = 11.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onSeek((position - 10000).coerceAtLeast(0)) }) {
                    Icon(Icons.Default.Replay10, "Seek Back 10s", tint = palette.textPrimary)
                }
                IconButton(onClick = onPrevious) { Icon(Icons.Default.SkipPrevious, "Previous Track", tint = palette.textPrimary) }
                Box(Modifier.size(56.dp).clip(CircleShape).background(palette.primary).clickable(onClick = onTogglePlay),
                    contentAlignment = Alignment.Center) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (isPlaying) "Pause" else "Play", Modifier.size(32.dp),
                        tint = contrastContentColor(palette.primary, palette.background))
                }
                IconButton(onClick = onNext) { Icon(Icons.Default.SkipNext, "Next Track", tint = palette.textPrimary) }
                IconButton(onClick = { onSeek((position + 10000).coerceAtMost(total)) }) {
                    Icon(Icons.Default.Forward10, "Seek Forward 10s", tint = palette.textPrimary)
                }
            }
            }
        }
    }
    }
}

/**
 * The song, the picture or lyrics, and the buttons from top to bottom. When [sideways] the picture
 * or lyrics stand beside the other two instead, with the window's whole height to themselves.
 *
 * It is one layout for both, so turning the phone keeps the lyrics where they were.
 */
@Composable
private fun PlayerPanes(sideways: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (songMeasurable, pictureMeasurable, buttonsMeasurable), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val gap = if (sideways) 16.dp.roundToPx() else 0
        val pictureWidth = if (sideways) (width - gap) * 9 / 20 else width
        val sideWidth = if (sideways) width - gap - pictureWidth else width
        val side = Constraints(minWidth = sideWidth, maxWidth = sideWidth, maxHeight = height)
        val song = songMeasurable.measure(side)
        val buttons = buttonsMeasurable.measure(side)
        val pictureHeight = if (sideways) height else (height - song.height - buttons.height).coerceAtLeast(0)
        val picture = pictureMeasurable.measure(Constraints.fixed(pictureWidth, pictureHeight))
        layout(width, height) {
            val sideStart = if (sideways) pictureWidth + gap else 0
            song.placeRelative(sideStart, 0)
            picture.placeRelative(0, if (sideways) 0 else song.height)
            buttons.placeRelative(sideStart, (height - buttons.height).coerceAtLeast(song.height))
        }
    }
}

/** The clock and the phone's buttons sit on the player's own background while it is open, then go back as they were. */
@Suppress("DEPRECATION") // Android 15 ignores the button strip's colour and is see-through already.
@Composable
private fun PlayerSystemBars(dark: Boolean) {
    val view = LocalView.current
    val window = remember(view) { runCatching { view.context.findActivity().window }.getOrNull() } ?: return
    DisposableEffect(window, dark) {
        val bars = WindowCompat.getInsetsController(window, view)
        val lightClock = bars.isAppearanceLightStatusBars
        val lightButtons = bars.isAppearanceLightNavigationBars
        val strip = window.navigationBarColor
        val veil = Build.VERSION.SDK_INT >= 29 && window.isNavigationBarContrastEnforced
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
        // Before Android 8 the buttons are always white, so a light player keeps the dark strip behind them.
        if (dark || Build.VERSION.SDK_INT >= 26) window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        onDispose {
            bars.isAppearanceLightStatusBars = lightClock
            bars.isAppearanceLightNavigationBars = lightButtons
            window.navigationBarColor = strip
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = veil
        }
    }
}
