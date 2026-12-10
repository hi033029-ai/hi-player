package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.PendingDownloadFormat
import com.example.model.AspectRatioMode
import com.example.model.VideoItem
import com.example.ui.theme.HiThemePalette
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.LocalHiUiMetrics
import com.example.ui.components.HdrIcon
import com.example.ui.components.PlayPauseButton
import com.example.ui.components.SkipButton
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ControlsOverlay(
    isVisible: Boolean,
    isLocked: Boolean,
    showLockedUnlockControl: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean = false,
    currentPositionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    video: VideoItem?,
    aspectRatioMode: AspectRatioMode,
    playbackSpeed: Float,
    isBgPlayActive: Boolean,
    videoScale: Float = 1.0f,
    isHdrSwitching: Boolean = false,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onRewind10: () -> Unit,
    onFastForward10: () -> Unit,
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onBack: () -> Unit,
    onToggleLock: () -> Unit,
    onRotateScreen: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onEnterPip: () -> Unit,
    onToggleBgPlay: () -> Unit,
    isMuted: Boolean = false,
    onToggleMute: () -> Unit = {},
    onOpenFile: () -> Unit,
    isHdrEnhanceActive: Boolean = false,
    pictureModeLabel: String = "Original",
    onToggleHdrEnhance: () -> Unit = {},
    onLongPressHdrEnhance: () -> Unit = {},
    onHdrBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    onAspectBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    onEqualizerBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    equalizerPresets: List<String> = emptyList(),
    selectedEqualizerPreset: String = "",
    onEqualizerPresetSelected: (String) -> Unit = {},
    onToggleSubtitles: () -> Unit,
    onOpenAudioSettings: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenVideoSettings: () -> Unit,
    onOpenTelemetry: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onLongPressAspectRatio: () -> Unit = {},
    onAspectRatioSelected: (AspectRatioMode) -> Unit = {},
    onCycleSpeed: () -> Unit,
    onBottomControlsHeight: (Int) -> Unit = {},
    onSeekBarTouch: (Boolean) -> Unit = {},
    chapterStartsMs: List<Long> = emptyList(),
    onOpenChapters: (() -> Unit)? = null,
    onScreenshot: (() -> Unit)? = null,
    isNightAudio: Boolean = false,
    onToggleNightAudio: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val uiMetrics = LocalHiUiMetrics.current
    val chrome = rememberPlayerChromeColors()
    val referenceAspectLabel = aspectRatioMode.displayName
    Box(modifier = modifier.fillMaxSize()) {
        if (isLocked) {
            // The locked player remains clean. A single tap on the video toggles
            // this compact unlock affordance; no regular controls are exposed.
            AnimatedVisibility(
                visible = showLockedUnlockControl,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 24.dp)
            ) {
                IconButton(
                    onClick = onToggleLock,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("unlock_screen_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Unlock Controls",
                        tint = chrome.content,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            return@Box
        }

        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        // Thin shade only behind the top bar and the bottom buttons. A shade over
                        // a third of the picture made the whole video visibly darken on every tap.
                        Brush.verticalGradient(
                            0f to chrome.scrim.copy(alpha = 0.4f),
                            0.16f to Color.Transparent,
                            // Eases in smoothly: a sharp change in how fast it darkens showed
                            // as an edge right at the progress bar.
                            0.5f to Color.Transparent,
                            0.62f to chrome.scrim.copy(alpha = 0.04f),
                            0.72f to chrome.scrim.copy(alpha = 0.11f),
                            0.82f to chrome.scrim.copy(alpha = 0.22f),
                            0.91f to chrome.scrim.copy(alpha = 0.35f),
                            1f to chrome.scrim.copy(alpha = 0.5f),
                        )
                    )
            ) {
                // A phone turned sideways is short: three rows of labelled buttons covered
                // most of the picture. There the same buttons go icon-only into fewer rows.
                val compactLandscape = maxWidth > maxHeight && maxHeight < 480.dp
                // 1. TOP BAR: Back (left), title + filename (center), Audio/CC/actions (right)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .heightIn(min = if (compactLandscape) 48.dp else uiMetrics.headerHeight)
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = if (compactLandscape) 2.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("player_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = chrome.content
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        val displayTitle = video?.let {
                            PendingDownloadFormat.displayName(it.title, it.path)
                        } ?: "HiOne"
                        Text(
                            text = displayTitle,
                            color = chrome.content,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = video?.folderName?.takeIf { it.isNotBlank() } ?: "Video",
                            color = chrome.content.copy(alpha = 0.68f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (onOpenChapters != null && chapterStartsMs.isNotEmpty()) {
                        IconButton(onClick = onOpenChapters, modifier = Modifier.testTag("player_chapters_button")) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Chapters", tint = chrome.content)
                        }
                    }
                    if (onToggleNightAudio != null) {
                        IconButton(
                            onClick = onToggleNightAudio,
                            modifier = Modifier.testTag("player_night_audio_button")
                                .semantics { stateDescription = if (isNightAudio) "On" else "Off" },
                        ) {
                            Icon(
                                Icons.Default.Bedtime,
                                contentDescription = "Night audio",
                                tint = if (isNightAudio) chrome.accent else chrome.content,
                            )
                        }
                    }
                    if (onScreenshot != null) {
                        IconButton(onClick = onScreenshot, modifier = Modifier.testTag("player_screenshot_button")) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = "Save this frame as a picture", tint = chrome.content)
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    PlayerDeviceStatus()

                }

                // The reference keeps the main transport controls in the lower panel.


                // 6. BOTTOM CONTROLS & SEEK BAR
                if (compactLandscape) {
                    CompactLandscapeBottomControls(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        isPlaying = isPlaying, currentPositionMs = currentPositionMs, durationMs = durationMs,
                        bufferedPositionMs = bufferedPositionMs, video = video, aspectLabel = referenceAspectLabel,
                        playbackSpeed = playbackSpeed, isHdrEnhanceActive = isHdrEnhanceActive,
                        isHdrSwitching = isHdrSwitching, pictureModeLabel = pictureModeLabel,
                        equalizerPresets = equalizerPresets, selectedEqualizerPreset = selectedEqualizerPreset,
                        chapterStartsMs = chapterStartsMs,
                        onTogglePlayPause = onTogglePlayPause, onSeekTo = onSeekTo, onRewind10 = onRewind10,
                        onFastForward10 = onFastForward10, onPrevious = onPrevious, onNext = onNext,
                        onToggleLock = onToggleLock, onRotateScreen = onRotateScreen, onEnterPip = onEnterPip,
                        onToggleBgPlay = onToggleBgPlay, onToggleHdrEnhance = onToggleHdrEnhance,
                        onLongPressHdrEnhance = onLongPressHdrEnhance, onHdrBounds = onHdrBounds,
                        onAspectBounds = onAspectBounds, onEqualizerBounds = onEqualizerBounds,
                        onEqualizerPresetSelected = onEqualizerPresetSelected, onToggleSubtitles = onToggleSubtitles,
                        onOpenAudioSettings = onOpenAudioSettings, onOpenEqualizer = onOpenEqualizer,
                        onCycleAspectRatio = onCycleAspectRatio, onLongPressAspectRatio = onLongPressAspectRatio,
                        onCycleSpeed = onCycleSpeed, onBottomControlsHeight = onBottomControlsHeight,
                        onSeekBarTouch = onSeekBarTouch,
                    )
                } else Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { onBottomControlsHeight(it.height) }
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    // Keep both utility groups anchored to the screen edges. This
                    // row used to scroll horizontally, so an ordinary seek-like
                    // swipe could leave the controls shifted and clipped offscreen.
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val utilityCellWidth = (maxWidth / 6).coerceIn(52.dp, 64.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerToolbarTextButton(Icons.Default.ScreenRotation, "Rotate Screen", onRotateScreen, width = utilityCellWidth)
                            PlayerToolbarTextButton(Icons.Default.PictureInPictureAlt, "Floating Window", onEnterPip, width = utilityCellWidth)
                            Column(
                                modifier = Modifier.width(utilityCellWidth),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                HdrIcon(
                                    isActive = isHdrEnhanceActive,
                                    isSwitching = isHdrSwitching,
                                    onClick = onToggleHdrEnhance,
                                    onLongClick = onLongPressHdrEnhance,
                                    modifier = Modifier.size(48.dp)
                                        .semantics { stateDescription = pictureModeLabel }
                                        .onGloballyPositioned { onHdrBounds(it.boundsInWindow()) },
                                )
                                Text(
                                    text = "HDR",
                                    color = chrome.content.copy(alpha = 0.86f),
                                    fontSize = 11.sp,
                                    lineHeight = 12.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            PlayerToolbarTextButton(Icons.Default.Speed, "Speed ${String.format("%.1fX", playbackSpeed)}", onCycleSpeed, width = utilityCellWidth)
                            PlayerToolbarTextButton(Icons.Default.Headphones, "Play as Audio", onToggleBgPlay, if (isBgPlayActive) chrome.content else chrome.content, width = utilityCellWidth)
                            // Tap opens the full equalizer; touch and hold lists its presets.
                            Box {
                                var showEqPresets by remember { mutableStateOf(false) }
                                PlayerToolbarTextButton(Icons.Default.Tune, "Equalizer", onOpenEqualizer, width = utilityCellWidth,
                                    onLongClick = if (equalizerPresets.isEmpty()) null else ({ showEqPresets = true }),
                                    onLongClickLabel = "Choose an equalizer preset",
                                    modifier = Modifier.onGloballyPositioned { onEqualizerBounds(it.boundsInWindow()) })
                                androidx.compose.material3.DropdownMenu(
                                    expanded = showEqPresets,
                                    onDismissRequest = { showEqPresets = false },
                                    modifier = Modifier.heightIn(max = 360.dp),
                                ) {
                                    equalizerPresets.forEach { preset ->
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text(preset) },
                                            leadingIcon = {
                                                if (preset == selectedEqualizerPreset) Icon(Icons.Default.Check, contentDescription = "Selected")
                                                else Spacer(Modifier.size(24.dp))
                                            },
                                            onClick = {
                                                showEqPresets = false
                                                onEqualizerPresetSelected(preset)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // Timebar and Timestamps: no extra spacers. The bar's own touch area already
                    // leaves room above and below; spacers on top made it look like a separate band.
                    PlayerSeekRow(currentPositionMs, durationMs, bufferedPositionMs, onSeekTo, video, onSeekBarTouch, chapterStartsMs)

                    // Keep transport centred and utilities at the edges, as before.
                    // Five transport targets plus four utilities need 480dp. Split
                    // the rows below that width; never overlap or clip hit targets.
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val layoutScale = LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
                        val left: @Composable () -> Unit = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PlayerToolbarButton(Icons.Default.LockOpen, "Lock", onToggleLock, testTag = "bottom_lock_button")
                                PlayerToolbarButton(
                                    Icons.Default.AspectRatio, referenceAspectLabel, onCycleAspectRatio,
                                    onLongClick = onLongPressAspectRatio, testTag = "bottom_aspect_button",
                                    modifier = Modifier.onGloballyPositioned { onAspectBounds(it.boundsInWindow()) },
                                )
                            }
                        }
                        val right: @Composable () -> Unit = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PlayerToolbarButton(Icons.Default.ClosedCaption, "CC", onToggleSubtitles, testTag = "bottom_subtitles_cc_button")
                                PlayerToolbarButton(Icons.Default.Audiotrack, "Language", onOpenAudioSettings, testTag = "bottom_audio_tracks_button")
                            }
                        }
                        val transport: @Composable () -> Unit = {
                            PlayerTransportControls(isPlaying, onTogglePlayPause, onPrevious, onNext, onRewind10, onFastForward10)
                        }
                        if (maxWidth >= 480.dp * layoutScale) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                left(); transport(); right()
                            }
                        } else {
                            Column {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    left(); right()
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { transport() }
                            }
                        }
                    }
                }

            }
        }
    }
}

@Composable
private fun PlayerSeekRow(
    currentPositionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    onSeekTo: (Long) -> Unit,
    video: VideoItem?,
    onSeekBarTouch: (Boolean) -> Unit,
    chapterStartsMs: List<Long>,
) {
    val chrome = rememberPlayerChromeColors()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatDuration(currentPositionMs),
            color = chrome.content,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.width(8.dp))

        HiVideoSeekBar(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs,
            onSeekTo = onSeekTo,
            mediaUri = video?.uri,
            onTouchChanged = onSeekBarTouch,
            chapterStartsMs = chapterStartsMs,
            modifier = Modifier
                .weight(1f)
                .testTag("player_seekbar")
        )

        Spacer(modifier = Modifier.width(8.dp))

        // Tap the end time to switch between the total length and the time left.
        // The choice is kept for every video.
        val timePrefs = androidx.compose.ui.platform.LocalContext.current
            .getSharedPreferences("player_controls", android.content.Context.MODE_PRIVATE)
        var showRemaining by remember { mutableStateOf(timePrefs.getBoolean("show_time_left", false)) }
        Text(
            text = if (showRemaining && durationMs > 0)
                "\u2212" + formatDuration((durationMs - currentPositionMs).coerceAtLeast(0))
            else formatDuration(durationMs),
            color = chrome.content.copy(alpha = 0.7f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable(
                    onClickLabel = if (showRemaining) "Show total length" else "Show time left",
                ) {
                    showRemaining = !showRemaining
                    timePrefs.edit().putBoolean("show_time_left", showRemaining).apply()
                }
                .padding(horizontal = 4.dp, vertical = 12.dp)
        )
    }
}

/** Phone turned sideways: seek bar, then every button icon-only in one row (two when narrow). */
@Composable
private fun CompactLandscapeBottomControls(
    modifier: Modifier,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    video: VideoItem?,
    aspectLabel: String,
    playbackSpeed: Float,
    isHdrEnhanceActive: Boolean,
    isHdrSwitching: Boolean,
    pictureModeLabel: String,
    equalizerPresets: List<String>,
    selectedEqualizerPreset: String,
    chapterStartsMs: List<Long>,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onRewind10: () -> Unit,
    onFastForward10: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleLock: () -> Unit,
    onRotateScreen: () -> Unit,
    onEnterPip: () -> Unit,
    onToggleBgPlay: () -> Unit,
    onToggleHdrEnhance: () -> Unit,
    onLongPressHdrEnhance: () -> Unit,
    onHdrBounds: (androidx.compose.ui.geometry.Rect) -> Unit,
    onAspectBounds: (androidx.compose.ui.geometry.Rect) -> Unit,
    onEqualizerBounds: (androidx.compose.ui.geometry.Rect) -> Unit,
    onEqualizerPresetSelected: (String) -> Unit,
    onToggleSubtitles: () -> Unit,
    onOpenAudioSettings: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onLongPressAspectRatio: () -> Unit,
    onCycleSpeed: () -> Unit,
    onBottomControlsHeight: (Int) -> Unit,
    onSeekBarTouch: (Boolean) -> Unit,
) {
    val chrome = rememberPlayerChromeColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { onBottomControlsHeight(it.height) }
            .navigationBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 12.dp, vertical = 2.dp)
    ) {
        PlayerSeekRow(currentPositionMs, durationMs, bufferedPositionMs, onSeekTo, video, onSeekBarTouch, chapterStartsMs)
        val leftTools: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompactToolButton(Icons.Default.LockOpen, "Lock", onToggleLock, testTag = "bottom_lock_button")
                CompactToolButton(
                    Icons.Default.AspectRatio, aspectLabel, onCycleAspectRatio,
                    onLongClick = onLongPressAspectRatio, testTag = "bottom_aspect_button",
                    modifier = Modifier.onGloballyPositioned { onAspectBounds(it.boundsInWindow()) },
                )
                CompactToolButton(Icons.Default.ScreenRotation, "Rotate Screen", onRotateScreen)
                CompactToolButton(Icons.Default.PictureInPictureAlt, "Floating Window", onEnterPip)
                HdrIcon(
                    isActive = isHdrEnhanceActive,
                    isSwitching = isHdrSwitching,
                    onClick = onToggleHdrEnhance,
                    onLongClick = onLongPressHdrEnhance,
                    modifier = Modifier.size(44.dp)
                        .semantics { stateDescription = pictureModeLabel }
                        .onGloballyPositioned { onHdrBounds(it.boundsInWindow()) },
                )
            }
        }
        val rightTools: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 52.dp, height = 44.dp).clickable(onClickLabel = "Change speed", onClick = onCycleSpeed),
                    contentAlignment = Alignment.Center) {
                    Text(String.format("%.1fX", playbackSpeed), color = chrome.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                CompactToolButton(Icons.Default.Headphones, "Play as Audio", onToggleBgPlay)
                Box {
                    var showEqPresets by remember { mutableStateOf(false) }
                    CompactToolButton(Icons.Default.Tune, "Equalizer", onOpenEqualizer,
                        onLongClick = if (equalizerPresets.isEmpty()) null else ({ showEqPresets = true }),
                        modifier = Modifier.onGloballyPositioned { onEqualizerBounds(it.boundsInWindow()) })
                    androidx.compose.material3.DropdownMenu(
                        expanded = showEqPresets,
                        onDismissRequest = { showEqPresets = false },
                        modifier = Modifier.heightIn(max = 280.dp),
                    ) {
                        equalizerPresets.forEach { preset ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(preset) },
                                leadingIcon = {
                                    if (preset == selectedEqualizerPreset) Icon(Icons.Default.Check, contentDescription = "Selected")
                                    else Spacer(Modifier.size(24.dp))
                                },
                                onClick = {
                                    showEqPresets = false
                                    onEqualizerPresetSelected(preset)
                                },
                            )
                        }
                    }
                }
                CompactToolButton(Icons.Default.ClosedCaption, "CC", onToggleSubtitles, testTag = "bottom_subtitles_cc_button")
                CompactToolButton(Icons.Default.Audiotrack, "Language", onOpenAudioSettings, testTag = "bottom_audio_tracks_button")
            }
        }
        val transport: @Composable () -> Unit = {
            PlayerTransportControls(isPlaying, onTogglePlayPause, onPrevious, onNext, onRewind10, onFastForward10)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val layoutScale = LocalDensity.current.fontScale.coerceIn(1f, 1.25f)
            if (maxWidth >= 720.dp * layoutScale) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    leftTools(); transport(); rightTools()
                }
            } else {
                // Too narrow for one row: play controls centred, the other buttons below.
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { transport() }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        leftTools(); rightTools()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String = "",
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onClickLabel = label),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = rememberPlayerChromeColors().content, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun HiVideoSeekBar(
    currentPositionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    mediaUri: android.net.Uri? = null,
    onTouchChanged: (Boolean) -> Unit = {},
    chapterStartsMs: List<Long> = emptyList(),
) {
    val chrome = rememberPlayerChromeColors()
    val density = LocalDensity.current
    val currentOnSeekTo by rememberUpdatedState(onSeekTo)
    val currentOnTouchChanged by rememberUpdatedState(onTouchChanged)
    val latestDuration by rememberUpdatedState(durationMs)
    var gestureDuration by remember { mutableLongStateOf(0L) }
    // While the user is actively dragging, track the scrub fraction locally
    // so the thumb tracks the finger smoothly instead of jumping on every
    // upstream position update, and show a live time preview above it.
    var dragFraction by remember { mutableFloatStateOf(-1f) }
    var trackWidthPx by remember { mutableFloatStateOf(0f) }

    val playedFraction = if (durationMs > 0) (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0) (bufferedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val displayFraction = if (dragFraction >= 0f) dragFraction else playedFraction

    Box(modifier = modifier.semantics {
        if (durationMs > 0) {
            progressBarRangeInfo = ProgressBarRangeInfo(displayFraction, 0f..1f)
            setProgress { value ->
                if (!value.isFinite()) return@setProgress false
                currentOnSeekTo((value.coerceIn(0f, 1f) * durationMs).toLong())
                true
            }
        }
    }) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // Touch area: easy to grab, without a tall empty gap around the 6dp line.
                .height(40.dp)
                .pointerInput(mediaUri) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val durationAtDown = latestDuration
                        if (durationAtDown <= 0 || size.width == 0) return@awaitEachGesture
                        gestureDuration = durationAtDown
                        currentOnTouchChanged(true)
                        val startX = down.position.x
                        var lastX = startX
                        var isHorizontalDrag = false
                        var movedPastSlop = false
                        var finishedNormally = false
                        down.consume()

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: break
                                if (event.changes.any { it.id != down.id && it.pressed }) {
                                    movedPastSlop = true
                                }
                                lastX = change.position.x
                                if (!change.pressed) {
                                    // ACTION_CANCEL is delivered as a consumed up.
                                    finishedNormally = change.changedToUpIgnoreConsumed() && !change.isConsumed
                                    break
                                }
                                val dx = lastX - startX
                                val dy = change.position.y - down.position.y
                                if (!movedPastSlop && !isHorizontalDrag &&
                                    (kotlin.math.abs(dx) > viewConfiguration.touchSlop ||
                                        kotlin.math.abs(dy) > viewConfiguration.touchSlop)
                                ) {
                                    if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                                        isHorizontalDrag = true
                                    } else {
                                        movedPastSlop = true
                                    }
                                }
                                if (isHorizontalDrag) {
                                    dragFraction = (lastX / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                                change.consume()
                            }
                            if (finishedNormally && !movedPastSlop && size.width > 0) {
                                val seekX = if (isHorizontalDrag) lastX else startX
                                val fraction = (seekX / size.width.toFloat()).coerceIn(0f, 1f)
                                currentOnSeekTo((fraction * durationAtDown).toLong())
                            }
                        } finally {
                            dragFraction = -1f
                            currentOnTouchChanged(false)
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            if (dragFraction >= 0f) {
                Text(
                    text = formatDuration((dragFraction * gestureDuration).toLong()),
                    color = chrome.content,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .align(Alignment.Center)
            ) {
                trackWidthPx = size.width
                val trackY = size.height / 2f
                val strokeWidth = size.height

                // Base track (untouched portion)
                drawLine(
                    color = chrome.content.copy(alpha = 0.2f),
                    start = Offset(0f, trackY),
                    end = Offset(size.width, trackY),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round
                )

                // Buffered range - previously bufferedPositionMs was passed in
                // but never actually drawn anywhere.
                if (bufferedFraction > 0f) {
                    drawLine(
                        color = chrome.content.copy(alpha = 0.35f),
                        start = Offset(0f, trackY),
                        end = Offset(size.width * bufferedFraction, trackY),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }

                // Played / scrub range
                if (displayFraction > 0f) {
                    drawLine(
                        color = chrome.accent,
                        start = Offset(0f, trackY),
                        end = Offset(size.width * displayFraction, trackY),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }

                // Chapter marks: a small gap in the line where each chapter starts.
                if (durationMs > 0) {
                    val gap = 2.dp.toPx()
                    chapterStartsMs.forEach { start ->
                        if (start <= 0L || start >= durationMs) return@forEach
                        val x = size.width * (start.toFloat() / durationMs.toFloat())
                        drawRect(
                            color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.75f),
                            topLeft = Offset(x - gap / 2f, 0f),
                            size = androidx.compose.ui.geometry.Size(gap, size.height),
                        )
                    }
                }
            }

            // Thumb
            val thumbSize = if (dragFraction >= 0f) 16.dp else 12.dp
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset {
                        val trackWidthDp = with(density) { trackWidthPx.toDp() }
                        androidx.compose.ui.unit.IntOffset(
                            x = with(density) { ((trackWidthDp * displayFraction) - (thumbSize / 2)).toPx().roundToInt() },
                            y = 0
                        )
                    }
                    .size(thumbSize)
                    .background(chrome.accent, CircleShape)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerToolbarTextButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = rememberPlayerChromeColors().content,
    width: Dp = 58.dp,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.width(width).heightIn(min = 64.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        }
        Text(
            text = label,
            color = rememberPlayerChromeColors().content.copy(alpha = 0.86f),
            fontSize = 11.sp,
            lineHeight = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerToolbarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = rememberPlayerChromeColors().content,
    testTag: String = "",
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(58.dp)
            .heightIn(min = 64.dp)
            .testTag(testTag)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(21.dp)
            )
        }
        Text(
            text = label,
            color = rememberPlayerChromeColors().content.copy(alpha = 0.86f),
            fontSize = 11.sp,
            lineHeight = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PlayerTransportControls(
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRewind10: () -> Unit,
    onFastForward10: () -> Unit,
) {
    val chrome = rememberPlayerChromeColors()
    Row(verticalAlignment = Alignment.CenterVertically) {
        SkipButton(Icons.Default.SkipPrevious, onPrevious, Modifier.testTag("previous_file_button"), tint = chrome.content,
            contentDescription = "Previous video")
        SkipButton(Icons.Default.Replay10, onRewind10, Modifier.testTag("rewind_10_button"), tint = chrome.content,
            contentDescription = "Rewind 10 seconds")
        PlayPauseButton(
            isPlaying,
            onTogglePlayPause,
            tint = chrome.content,
            size = 52.dp,
            iconSize = 30.dp,
            containerColor = Color.Transparent,
            modifier = Modifier.testTag("bottom_play_pause_button"),
        )
        SkipButton(Icons.Default.Forward10, onFastForward10, Modifier.testTag("forward_10_button"), tint = chrome.content,
            contentDescription = "Forward 10 seconds")
        SkipButton(Icons.Default.SkipNext, onNext, Modifier.testTag("next_file_button"), tint = chrome.content,
            contentDescription = "Next video")
    }
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

/** Player control colours taken from the app theme, kept readable over any video. */
internal data class PlayerChromeColors(val scrim: Color, val content: Color, val accent: Color)

@Composable
internal fun rememberPlayerChromeColors(): PlayerChromeColors {
    val palette = LocalHiPalette.current
    return remember(palette) { playerChromeColors(palette) }
}

internal fun playerChromeColors(palette: HiThemePalette): PlayerChromeColors {
    fun lightness(color: Color) = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
    val primary = palette.primary.copy(alpha = 1f)
    // The shade behind the controls takes the theme's colour but stays dark, so light
    // text stays readable over bright video: dark themes use their background, light
    // themes a deep shade of their accent.
    val tone = if (palette.isDark) palette.background.copy(alpha = 1f) else lerp(primary, Color.Black, 0.78f)
    val scrim = lerp(tone, Color.Black, 0.35f)
    val text = palette.textPrimary.copy(alpha = 1f)
    val content = if (palette.isDark && lightness(text) > 0.6f) text else Color.White
    // The accent marks progress; a dark accent is lifted so it shows on the dark shade.
    val accent = if (lightness(primary) < 0.4f) lerp(primary, Color.White, 0.45f) else primary
    return PlayerChromeColors(scrim, content, accent)
}
