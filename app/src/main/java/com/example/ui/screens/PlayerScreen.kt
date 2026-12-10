package com.example.ui.screens

import android.view.SurfaceView
import androidx.compose.foundation.Image
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.ContentScale
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.SeekParameters
import com.example.model.AspectRatioMode
import com.example.model.VideoItem
import com.example.player.findActivity
import com.example.ui.components.AudioSettingsBottomSheet
import com.example.ui.components.ControlsOverlay
import com.example.ui.components.FetchSubtitleUrlDialog

import com.example.ui.components.SubtitleCustomizationBottomSheet
import com.example.ui.components.SubtitleSettingsBottomSheet
import com.example.ui.components.VideoInfoDialog
import com.example.ui.components.EqualizerBottomSheet
import com.example.ui.components.VideoSettingsBottomSheet
import com.example.ui.components.AspectRatioPickerOverlay
import com.example.ui.components.SpeedOverlayIndicator
import com.example.ui.ZoomOverlayIndicator
import com.example.ui.AspectRatioOverlayIndicator
import com.example.ui.HoldSeekOverlayIndicator
import com.example.ui.HoldSeekSide
import com.example.ui.HdrPresetMenu
import com.example.ui.HdrColor
import com.example.ui.SeekPreviewHud
import com.example.ui.GlVideoSurface
import com.example.ui.VlcHdrVideoSurface
import com.example.ui.NativeHdrPlayerSurface
import com.example.player.HdrColorModeManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.example.player.FirstFrameRevealPolicy
import com.example.player.ColorPresets
import com.example.player.ColorTargetAdjustment
import com.example.player.shouldApplyColorPreset
import com.example.player.shouldUseNativeHdrOutput
import com.example.player.formatSpeedLabel
import com.example.player.nextPlaybackSpeed
import com.example.player.SmoothSeekController
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import com.example.viewmodel.ActiveSheet
import com.example.viewmodel.PlayerViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    playerViewModel: PlayerViewModel,
    videoQueue: List<VideoItem> = emptyList(),
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
    onPlayAsAudio: () -> Unit = {},
    currentThemeMode: com.example.data.AppThemeMode = com.example.data.AppThemeMode.SYSTEM,
    onThemeSelected: (com.example.data.AppThemeMode) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { runCatching { context.findActivity() }.getOrNull() }
    // Observe the engine's current ExoPlayer so the video surface, HDR manager and
    // seek controller re-bind when the engine rebuilds the player (decoder fallback,
    // HDR/codec switches). Holding a released player was a source of playback crashes.
    val observedPlayer by playerViewModel.engine.playerInstance.collectAsState()
    val activePlayer = observedPlayer ?: playerViewModel.engine.getPlayer()
    val usingVlc by playerViewModel.engine.usesVlc.collectAsState()
    val vlcVideoSize by playerViewModel.engine.vlcVideoSize.collectAsState()
    val vlcFirstFrame by playerViewModel.engine.vlcFirstFrame.collectAsState()
    val hdrColorModeManager = remember(activity) {
        activity?.let { HdrColorModeManager(it) }
    }

    // Immersive playback: hide the status bar (battery/network/notification
    // icons) and nav bar while the player is on screen so nothing but the
    // video and its own controls are visible, restoring system bars when the
    // user leaves this screen. Swiping from an edge still reveals them
    // briefly (BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE) so back gestures work.
    DisposableEffect(activity) {
        val window = activity?.window
        val insetsController = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        insetsController?.let { controller ->
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            insetsController?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }

    val currentVideo by playerViewModel.currentVideo.collectAsState()
    val seekScope = rememberCoroutineScope()
    val smoothSeekController = remember(activePlayer, usingVlc, currentVideo?.uri) {
        SmoothSeekController(seekScope, { playerViewModel.engine.currentPositionMs.value },
            playerViewModel.engine::clampSeekTarget, playerViewModel::seekTo)
    }
    var showButtonSeekPreview by remember(smoothSeekController) { mutableStateOf(false) }
    fun skipBy(delta: Long, fromButton: Boolean = false) {
        showButtonSeekPreview = fromButton
        smoothSeekController.seekBy(delta)
    }
    val isPlaying by playerViewModel.engine.isPlaying.collectAsState()
    val isBuffering by playerViewModel.engine.isBuffering.collectAsState()
    val currentPositionMs by playerViewModel.engine.currentPositionMs.collectAsState()
    val durationMs by playerViewModel.engine.durationMs.collectAsState()
    val bufferedPositionMs by playerViewModel.engine.bufferedPositionMs.collectAsState()
    val aspectRatioMode by playerViewModel.engine.aspectRatioMode.collectAsState()
    val playbackSpeed by playerViewModel.engine.playbackSpeed.collectAsState()
    val isScreenLocked by playerViewModel.engine.isScreenLocked.collectAsState()
    val isBgPlayActive by playerViewModel.engine.isBackgroundPlayActive.collectAsState()
    val availableAudioTracks by playerViewModel.engine.availableAudioTracks.collectAsState()
    val availableSubtitleTracks by playerViewModel.engine.availableSubtitleTracks.collectAsState()
    val telemetry by playerViewModel.engine.telemetry.collectAsState()
    val volumeBoostPercent by playerViewModel.engine.volumeBoostPercent.collectAsState()
    val equalizerPreset by playerViewModel.engine.equalizerPreset.collectAsState()
    val equalizerBandsDb by playerViewModel.engine.equalizerBandsDb.collectAsState()
    val audioDelayMs by playerViewModel.engine.audioDelayMs.collectAsState()
    val subtitleOffsetMs by playerViewModel.engine.subtitleOffsetMs.collectAsState()
    val activeSheet by playerViewModel.activeSheet.collectAsState()
    val chapters by playerViewModel.chapters.collectAsState()
    val nightAudio by playerViewModel.nightAudio.collectAsState()
    var showChapters by remember { mutableStateOf(false) }
    var savingFrame by remember { mutableStateOf(false) }
    val showStartOverPrompt by playerViewModel.showStartOverPrompt.collectAsState()
    val sleepTimerMinutes by playerViewModel.sleepTimerMinutesLeft.collectAsState()
    val playerError by playerViewModel.engine.playerError.collectAsState()
    val isNetworkStream = currentVideo?.uri?.scheme?.lowercase() in setOf("http", "https")
    // New features state
    val videoScale by playerViewModel.videoScale.collectAsState()
    // Pinch/drag follow the fingers directly; size-mode changes animate.
    var pinchActive by remember { mutableStateOf(false) }
    var pinchToken by remember { mutableStateOf(0) }
    LaunchedEffect(pinchToken) {
        if (pinchToken > 0) { delay(250); pinchActive = false }
    }
    // Two-finger drag moves a zoomed or cropped picture; limits follow the geometry.
    var videoPan by remember(currentVideo?.uri) { mutableStateOf(Offset.Zero) }
    var panLimit by remember { mutableStateOf(Offset.Zero) }
    fun clampPan(value: Offset, limit: Offset = panLimit) =
        Offset(value.x.coerceIn(-limit.x, limit.x), value.y.coerceIn(-limit.y, limit.y))
    val subtitleStyle by playerViewModel.subtitleStyle.collectAsState()
    val hdrEnhanceActive by playerViewModel.hdrEnhanceActive.collectAsState()
    val hdrColorPreset by playerViewModel.engine.hdrColorPreset.collectAsState()
    val isHdrContent by playerViewModel.engine.isHdrContent.collectAsState()
    val colorMetadataKnown by playerViewModel.engine.isVideoColorMetadataKnown.collectAsState()
    val isGrowingDownload = currentVideo?.let { video ->
        video.isPartialDownload || playerViewModel.engine.isActivelyGrowingDownload(video.uri)
    } == true
    val useNativeHdrSurface = shouldUseNativeHdrOutput(hdrColorPreset, hdrEnhanceActive)
    val hdrGradeSupported = !isHdrContent || com.example.player.HdrOutputSupport.canOutputHdr(activity)
    val applyColorPresetToVideo = shouldApplyColorPreset(hdrColorPreset, hdrEnhanceActive) && hdrGradeSupported
    val wideColorGamutEnabled by playerViewModel.wideColorGamutEnabled.collectAsState()
    val screenOrientation by playerViewModel.screenOrientation.collectAsState()
    // The indicator reflects native HDR passthrough or a non-identity grade
    // explicitly routed through the GLES surface.
    val managedHdrActive = isHdrContent || applyColorPresetToVideo
    val managedHdrSwitching = hdrColorModeManager?.isSwitching ?: false

    // Attach before the first selected HDR track reaches the surface so the
    // window is already in HDR output mode when MediaCodec renders frame one.
    DisposableEffect(hdrColorModeManager) {
        onDispose { hdrColorModeManager?.release() }
    }
    // Picture modes and brightness boost run on HiOne's own GL pipeline.
    val pictureGrade by playerViewModel.engine.pictureGrade.collectAsState()
    val videoColor by playerViewModel.engine.videoColor.collectAsState()
    val gradedPipeline = !usingVlc && pictureGrade != null && videoColor != null
    // When the decoder hands the pipeline an SDR copy of the HDR frames, the picture leaves as
    // SDR. Sending that copy out as PQ kept the screen in HDR mode for an SDR picture, and the
    // phone re-balanced HDR brightness each time controls or gesture overlays changed: flicker.
    val hdrFramesConverted by com.example.player.HdrOutputSupport.hdrFramesConvertedState.collectAsState()
    val pipelineWantsHdr = remember(activity, videoColor?.isHdr, hdrFramesConverted) {
        videoColor?.isHdr == true && !hdrFramesConverted && com.example.player.HdrOutputSupport.canOutputHdr(activity)
    }
    var pipelineOutputHdr by remember(currentVideo?.uri) { mutableStateOf(false) }
    var pipelineOutputKnown by remember(currentVideo?.uri) { mutableStateOf(false) }
    LaunchedEffect(currentVideo?.uri, pictureGrade != null, videoColor == null, colorMetadataKnown, usingVlc) {
        // Dolby Vision without an HDR10/HLG base needs the phone's own processing.
        if (!usingVlc && pictureGrade != null && colorMetadataKnown && videoColor == null && isHdrContent) {
            android.widget.Toast.makeText(context, "This Dolby Vision video keeps its original picture",
                android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // A new pipeline surface reports its output again.
    LaunchedEffect(gradedPipeline, pipelineWantsHdr, activePlayer) { pipelineOutputKnown = false }
    LaunchedEffect(hdrColorModeManager, usingVlc, isHdrContent, colorMetadataKnown, wideColorGamutEnabled,
        gradedPipeline, pipelineOutputHdr, pipelineOutputKnown, pipelineWantsHdr) {
        hdrColorModeManager?.update(
            // The pipeline's SDR output must not sit in an HDR window: the screen
            // would dim it. Its PQ output keeps the HDR window like direct output.
            // Until the pipeline reports, use what it was asked for: it either
            // delivers PQ or fails back to direct HDR. Waiting for the report
            // dropped the screen out of HDR for a few frames (flicker, darker).
            hdr = !usingVlc && isHdrContent && (!gradedPipeline ||
                (if (pipelineOutputKnown) pipelineOutputHdr else pipelineWantsHdr)),
            wideGamut = !usingVlc && colorMetadataKnown && wideColorGamutEnabled,
        )
    }

    // HUD States
    val brightnessLevel by playerViewModel.brightnessLevel.collectAsState()
    val rememberedPlayerBrightness by playerViewModel.playerBrightness.collectAsState()
    val volumeLevel by playerViewModel.volumeLevel.collectAsState()
    val scrubTimeMs by playerViewModel.scrubTimeMs.collectAsState()
    val scrubDeltaMs by playerViewModel.scrubDeltaMs.collectAsState()

    var areControlsVisible by remember { mutableStateOf(true) }
    var touchingSeekBar by remember { mutableStateOf(false) }
    val controlsDensity = androidx.compose.ui.platform.LocalDensity.current
    var bottomControlsHeight by remember { mutableStateOf(174.dp) }
    var guideHdrBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var guideAspectBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var guideEqualizerBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var guideRootOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val playerTip = com.example.ui.components.rememberFirstUseTip("video_player_hand_guide_v3")
    val isMuted by playerViewModel.isMuted.collectAsState()
    var showLockedUnlockControl by remember { mutableStateOf(false) }
    var firstFrameRendered by remember(currentVideo?.uri, usingVlc) { mutableStateOf(false) }
    var pendingGrade by remember(currentVideo?.uri) { mutableStateOf<(() -> Unit)?>(null) }
    // A copy of the picture shown while brightness above 100% moves the video between surfaces.
    var handoverFrame by remember(currentVideo?.uri) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var handoverRect by remember(currentVideo?.uri) { mutableStateOf<android.graphics.Rect?>(null) }
    // Counts first frames drawn by new picture-pipeline surfaces. A copy held over a move onto
    // the pipeline stays until the pipeline has drawn, not for a guessed time: the decoder can
    // take most of a second to deliver its first frame to the new surface.
    var pipelineFirstFrames by remember { mutableStateOf(0) }
    var handoverWaitsFrom by remember(currentVideo?.uri) { mutableStateOf<Int?>(null) }
    var liveBoostTried by remember(currentVideo?.uri) { mutableStateOf(false) }

    var hdrWindow by remember(currentVideo?.uri) { mutableStateOf<Boolean?>(null) }

    fun changePicture(willGrade: Boolean, apply: () -> Unit) {
        // Coalesce slider moves while the old frame is being copied.
        val engine = playerViewModel.engine
        if (willGrade && isHdrContent && !com.example.player.HdrOutputSupport.canOutputHdr(activity)) {
            android.widget.Toast.makeText(
                context,
                "Keeping original HDR: this device cannot apply picture modes without losing HDR output.",
                android.widget.Toast.LENGTH_LONG,
            ).show()
            return
        }
        val currentlyGraded = shouldApplyColorPreset(engine.hdrColorPreset.value, engine.hdrEnhanceActive.value)
        if (willGrade != currentlyGraded) hdrWindow = willGrade
        if (pendingGrade != null || willGrade != currentlyGraded) {
            pendingGrade = apply
        } else {
            apply()
        }
    }

    LaunchedEffect(currentVideo?.uri, pendingGrade != null) {
        if (pendingGrade == null) return@LaunchedEffect
        // The transition window covers the surface while ownership changes.
        // Draw it before releasing the decoder; no HDR bitmap or PixelCopy is needed.
        withFrameNanos { }
        withFrameNanos { }
        pendingGrade?.invoke()
        pendingGrade = null
    }

    var videoWidth by remember(currentVideo?.uri) { mutableStateOf(0) }
    var videoHeight by remember(currentVideo?.uri) { mutableStateOf(0) }
    var videoPixelWidthHeightRatio by remember(currentVideo?.uri) { mutableStateOf(1f) }
    var videoRotationDegrees by remember(currentVideo?.uri) { mutableStateOf(0) }
    var subtitleCueText by remember { mutableStateOf(emptyList<String>()) }
    var glSurfaceRef by remember { mutableStateOf<GlVideoSurface?>(null) }
    var containerSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var showAspectPicker by remember { mutableStateOf(false) }
    var showAspectRatioIndicator by remember { mutableStateOf(false) }
    var isRatioTransitioning by remember { mutableStateOf(false) }
    var showSpeedOverlay by remember { mutableStateOf(false) }
    var showZoomOverlay by remember { mutableStateOf(false) }
    var holdSeekSide by remember { mutableStateOf<HoldSeekSide?>(null) }
    var nativeHoldSeekDirection by remember(activePlayer) { mutableStateOf(0) }
    var showHdrPresetMenu by remember { mutableStateOf(false) }
    var showHdrCustomizer by remember { mutableStateOf(false) }
    var hdrMenuInteractionNonce by remember { mutableStateOf(0) }
    var isHdrMenuInteracting by remember { mutableStateOf(false) }
    LaunchedEffect(showHdrPresetMenu, showHdrCustomizer, hdrMenuInteractionNonce, isHdrMenuInteracting,
        isPlaying, hdrWindow, pendingGrade, managedHdrSwitching) {
        if (!showHdrPresetMenu && !showHdrCustomizer) return@LaunchedEffect
        if (!isPlaying || isHdrMenuInteracting || hdrWindow != null || pendingGrade != null || managedHdrSwitching) return@LaunchedEffect
        delay(3000L)
        showHdrPresetMenu = false
        showHdrCustomizer = false
    }
    LaunchedEffect(hdrWindow, pendingGrade, applyColorPresetToVideo, playerError) {
        if (playerError != null || (pendingGrade == null && hdrWindow == true && !playerViewModel.engine.hdrEnhanceActive.value))
            hdrWindow = null
    }
    var showHdrStatusOverlay by remember { mutableStateOf(false) }
    var hasInitializedHdrOverlay by remember { mutableStateOf(false) }
    LaunchedEffect(hdrColorPreset.name, applyColorPresetToVideo) {
        if (!hasInitializedHdrOverlay) {
            hasInitializedHdrOverlay = true
            return@LaunchedEffect
        }
        showHdrStatusOverlay = true
        kotlinx.coroutines.delay(1800L)
        showHdrStatusOverlay = false
    }
    androidx.activity.compose.BackHandler(enabled = showHdrPresetMenu || showHdrCustomizer) {
        showHdrPresetMenu = false
        showHdrCustomizer = false
    }
    val customHdrPreset by playerViewModel.customPicturePreset.collectAsState()
    var selectedHdrColor by remember { mutableStateOf(HdrColor.RED) }
    var draftCustomHdrPreset by remember(showHdrCustomizer, currentVideo?.uri) {
        mutableStateOf(customHdrPreset)
    }
    val colourBands = remember(draftCustomHdrPreset.targetAdjustments) {
        HdrColor.entries.associateWith { color ->
            val hue = hdrColorHue(color.color)
            draftCustomHdrPreset.targetAdjustments.firstOrNull { kotlin.math.abs(it.hue - hue) < .001f }
        }
    }

    LaunchedEffect(usingVlc, vlcFirstFrame) {
        if (usingVlc) firstFrameRendered = vlcFirstFrame
    }

    DisposableEffect(activePlayer, usingVlc, applyColorPresetToVideo, currentVideo?.uri) {
        val player = activePlayer
        fun updatePictureSize(size: VideoSize) {
            if (usingVlc) return
            // Graded output can report the surface dimensions. Size the surface
            // from the input track to avoid feeding its own dimensions back into layout.
            val format = player.videoFormat?.takeIf { it.width > 0 && it.height > 0 }
                ?: player.currentTracks.groups.firstNotNullOfOrNull { group ->
                    (0 until group.length).firstNotNullOfOrNull { index ->
                        group.getTrackFormat(index).takeIf {
                            group.isTrackSelected(index) && it.width > 0 && it.height > 0
                        }
                    }
                }
            if (format != null) {
                videoWidth = format.width
                videoHeight = format.height
                videoPixelWidthHeightRatio = format.pixelWidthHeightRatio
                videoRotationDegrees = format.rotationDegrees
            } else if (size.width > 0 && size.height > 0 &&
                (!applyColorPresetToVideo || videoWidth == 0 || videoHeight == 0)) {
                videoWidth = size.width
                videoHeight = size.height
                videoPixelWidthHeightRatio = size.pixelWidthHeightRatio
                videoRotationDegrees = size.unappliedRotationDegrees
            }
        }
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) = updatePictureSize(videoSize)
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = updatePictureSize(player.videoSize)

            override fun onCues(cueGroup: CueGroup) {
                subtitleCueText = cueGroup.cues
                    .mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            }
        }
        player.addListener(listener)
        updatePictureSize(player.videoSize)
        onDispose { player.removeListener(listener) }
    }

    // Keep the cover for a new item/backend until its first frame, but do not
    // reset it for a same-video picture-mode pipeline replacement.
    DisposableEffect(activePlayer, usingVlc, currentVideo?.uri) {
        if (usingVlc) {
            onDispose { }
        } else {
        val player = activePlayer
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                firstFrameRendered = true
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) firstFrameRendered = true
            }
        }
        player.addListener(listener)
        // The listener can be registered after Media3 has already rendered the
        // first frame when the screen is restored. Do not leave the video hidden
        // in that case.
        if (!firstFrameRendered && player.videoSize.width > 0 &&
            (player.playbackState == Player.STATE_READY || player.currentPosition > 0)
        ) {
            firstFrameRendered = true
        }
        onDispose { player.removeListener(listener) }
        }
    }

    // Keep the black cover until the first decoded frame in normal playback. For
    // a growing download, also use a bounded fallback after Media3 reaches READY:
    // a missed callback during surface negotiation must not hide the video forever.
    LaunchedEffect(
        currentVideo?.uri,
        isGrowingDownload,
        activePlayer,
        usingVlc,
    ) {
        if (usingVlc) return@LaunchedEffect
        val player = activePlayer
        if (isGrowingDownload) {
            while (!firstFrameRendered && player.playbackState != Player.STATE_READY) {
                delay(100)
            }
            if (!firstFrameRendered) {
                delay(FirstFrameRevealPolicy.GROWING_READY_GRACE_MS)
                if (!firstFrameRendered && FirstFrameRevealPolicy.canFallbackReveal(
                        isGrowingDownload = true,
                        playerReady = player.playbackState == Player.STATE_READY,
                    )
                ) {
                    firstFrameRendered = true
                }
            }
        } else {
            delay(850)
            if (!firstFrameRendered) firstFrameRendered = true
        }
    }

    fun playAdjacentVideo(step: Int) = playerViewModel.playAdjacentVideo(step)

    // File picker for opening a local video.
    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let {
            val videoItem = VideoItem(
                uri = it,
                title = it.lastPathSegment ?: "Loaded Video",
                mimeType = "video/*"
            )
            playerViewModel.playVideo(videoItem)
        }
    }

    // Handle orientation changes
    LaunchedEffect(activity, screenOrientation) {
        activity?.requestedOrientation = screenOrientation
    }

    LaunchedEffect(showAspectPicker) {
        if (showAspectPicker) {
            delay(4000)
            showAspectPicker = false
        }
    }

    LaunchedEffect(showStartOverPrompt) {
        if (showStartOverPrompt) {
            delay(5_000)
            playerViewModel.dismissStartOverPrompt()
        }
    }

    LaunchedEffect(activeSheet) {
        if (activeSheet != ActiveSheet.NONE) glSurfaceRef?.dismissHud()
    }

    // TV remote: with the controls hidden, OK plays or pauses, left/right skip
    // 10 seconds, and up/down bring the controls back for normal focus moves.
    val tvContext = androidx.compose.ui.platform.LocalContext.current
    val isTv = remember { com.example.player.TvRemote.isTelevision(tvContext) }
    val currentControlsVisible by androidx.compose.runtime.rememberUpdatedState(areControlsVisible)
    val currentScreenLocked by androidx.compose.runtime.rememberUpdatedState(isScreenLocked)
    androidx.compose.runtime.DisposableEffect(isTv) {
        if (isTv) {
            com.example.player.TvRemote.playerKeys = handler@{ event ->
                if (currentControlsVisible || currentScreenLocked) return@handler false
                if (event.action == android.view.KeyEvent.ACTION_UP) return@handler true
                when (event.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> playerViewModel.seekRelative(-10_000L)
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> playerViewModel.seekRelative(10_000L)
                    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (event.repeatCount == 0) areControlsVisible = true
                    }
                    else -> if (event.repeatCount == 0) {
                        playerViewModel.togglePlayPause()
                        areControlsVisible = true
                    }
                }
                true
            }
        }
        onDispose { com.example.player.TvRemote.playerKeys = null }
    }

    LaunchedEffect(isScreenLocked) {
        if (isScreenLocked) {
            // Locking hides all player controls. The compact transparent unlock
            // icon is initially available, then screen taps toggle it.
            areControlsVisible = false
            showLockedUnlockControl = true
        } else {
            showLockedUnlockControl = false
        }
    }

    LaunchedEffect(aspectRatioMode) {
        // Ratio changes are user interactions; never leave the controls hidden
        // because the playback auto-hide timer fired at the same time.
        areControlsVisible = true
        isRatioTransitioning = true
        videoPan = Offset.Zero
        delay(360)
        isRatioTransitioning = false
    }

    LaunchedEffect(activeSheet) {
        if (activeSheet == ActiveSheet.AUDIO_SETTINGS) {
            delay(5_000)
            if (activeSheet == ActiveSheet.AUDIO_SETTINGS) {
                playerViewModel.closeSheet()
            }
        }
    }

    LaunchedEffect(showSpeedOverlay, playbackSpeed) {
        if (showSpeedOverlay) {
            delay(900)
            showSpeedOverlay = false
        }
    }

    LaunchedEffect(showZoomOverlay, videoScale) {
        if (showZoomOverlay) {
            delay(900)
            showZoomOverlay = false
        }
    }

    fun applyWindowBrightness(window: android.view.Window, level: Float) {
        val target = level.coerceIn(0.01f, 1f)
        val attributes = window.attributes
        if (attributes.screenBrightness != target) {
            attributes.screenBrightness = target
            window.attributes = attributes
        }
    }

    // Swiping past 100% moves the video onto the picture pipeline as soon as it is crossed,
    // with the current frame held on screen over the move, so the rest of the swipe brightens
    // the picture live, as it does when HDR is on. Waiting for release left the picture
    // unchanged while swiping and then showed the move as a black gap.
    fun startLiveBrightnessBoost(act: android.app.Activity) {
        val level = playerViewModel.brightnessLevel.value ?: return
        if (level <= 1f) { liveBoostTried = false; return }
        if (liveBoostTried || usingVlc || isHdrContent || playerViewModel.engine.pictureGrade.value != null ||
            playerViewModel.engine.videoColor.value == null) return
        liveBoostTried = true
        val framesBefore = pipelineFirstFrames
        com.example.ui.VideoFrameHandover.capture(act.window.decorView) { bitmap, rect ->
            if (bitmap != null && rect != null) {
                handoverWaitsFrom = framesBefore
                handoverFrame = bitmap.asImageBitmap()
                handoverRect = rect
            }
            playerViewModel.applyBrightnessBoostNow()
        }
    }

    fun configureGlSurface(surface: GlVideoSurface) {
        surface.onBrightnessDelta = { delta ->
            activity?.let { act ->
                applyWindowBrightness(act.window, playerViewModel.onBrightnessGesture(delta, act.window.attributes.screenBrightness))
                startLiveBrightnessBoost(act)
            }
        }
        surface.currentBrightnessLevel = {
            playerViewModel.brightnessLevel.value
                ?: playerViewModel.playerBrightness.value
                ?: activity?.window?.attributes?.screenBrightness
                ?: 0.5f
        }
        surface.currentVolumeLevel = {
            val audio = activity?.getSystemService(android.content.Context.AUDIO_SERVICE)
                as? android.media.AudioManager
            val max = audio?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 15
            val current = audio?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0
            val systemLevel = if (max > 0) current.toFloat() / max else 0f
            val boostLevel = playerViewModel.engine.volumeBoostPercent.value / 100f
            playerViewModel.volumeLevel.value
                ?: (systemLevel + boostLevel).coerceIn(0f, 2f)
        }
        surface.onBrightnessLevel = { level ->
            activity?.let { act ->
                applyWindowBrightness(act.window, playerViewModel.onBrightnessGestureLevel(level))
                startLiveBrightnessBoost(act)
            }
        }
        surface.onVolumeLevel = { level -> playerViewModel.onVolumeGestureLevel(level) }
        surface.onVolumeDelta = { delta -> playerViewModel.onVolumeGesture(delta) }
        surface.onScrubStart = { playerViewModel.onScrubStart() }
        surface.onScrubMove = { delta -> playerViewModel.onScrubMove(delta) }
        surface.onScrubEnd = { playerViewModel.onScrubEnd() }
        surface.onScrubCancel = { playerViewModel.onScrubCancel() }
        surface.onSingleTap = { areControlsVisible = !areControlsVisible }
        surface.onDoubleTapLeft = { skipBy(-10_000L) }
        surface.onDoubleTapCenter = { playerViewModel.togglePlayPause() }
        surface.onDoubleTapRight = { skipBy(10_000L) }
        surface.onHoldSeekStart = { isForward ->
            holdSeekSide = if (isForward) HoldSeekSide.FORWARD else HoldSeekSide.REWIND
        }
        surface.onHoldSeekEnd = { holdSeekSide = null }
        surface.onLongPressVideo = { showAspectPicker = true }
        surface.onPinchZoom = { zoomFactor ->
            pinchActive = true; pinchToken++
            playerViewModel.setVideoScale(videoScale * zoomFactor)
            showZoomOverlay = true
        }
        surface.isInteractionLocked = { isScreenLocked }
        surface.onLockedScreenTap = {
            if (isScreenLocked) {
                showLockedUnlockControl = !showLockedUnlockControl
            }
        }
        surface.onPresetSelected = { preset ->
            playerViewModel.selectPictureMode(preset)
        }
    }

    // Restore the pre-playback screen brightness when the player closes.
    DisposableEffect(activity) {
        val window = activity?.window
        val originalBrightness = window?.attributes?.screenBrightness
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.let { w ->
                val lp = w.attributes
                lp.screenBrightness = originalBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = lp
            }
        }
    }

    // A remembered player brightness is applied only to the active player
    // window. The DisposableEffect above restores the activity's original
    // value as soon as playback closes.
    // An HDR movie shown through the picture pipeline as tone-mapped SDR loses the
    // screen's HDR brightness. Run the panel at full brightness then, as the phone's
    // HDR mode does, until the person sets a brightness themselves.
    val toneMappingHdr = gradedPipeline && pipelineOutputKnown && videoColor?.isHdr == true && !pipelineOutputHdr
    var brightnessAtToneMap by remember { mutableStateOf<Float?>(null) }
    var toneMapLift by remember { mutableStateOf(false) }
    LaunchedEffect(toneMappingHdr) {
        brightnessAtToneMap = rememberedPlayerBrightness
        toneMapLift = toneMappingHdr
    }
    LaunchedEffect(activity, rememberedPlayerBrightness, toneMapLift) {
        val window = activity?.window ?: return@LaunchedEffect
        if (toneMapLift && rememberedPlayerBrightness == brightnessAtToneMap) {
            applyWindowBrightness(window, 1f)
            return@LaunchedEffect
        }
        val brightness = rememberedPlayerBrightness
        if (brightness != null) {
            applyWindowBrightness(window, brightness)
        } else if (window.attributes.screenBrightness == 1f && !toneMapLift) {
            // Hand control back to the system brightness after a full-brightness lift.
            val attributes = window.attributes
            attributes.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attributes
        }
    }

    // Auto-hide controls after 3 seconds of inactivity during playback
    LaunchedEffect(areControlsVisible, isPlaying, touchingSeekBar, aspectRatioMode, isRatioTransitioning, playerTip.visible, showHdrPresetMenu, showHdrCustomizer) {
        if (areControlsVisible && isPlaying && !touchingSeekBar && !isScreenLocked && !isRatioTransitioning && !playerTip.visible && !showHdrPresetMenu && !showHdrCustomizer) {
            delay(3000)
            if (!isRatioTransitioning) areControlsVisible = false
        }
    }

    // Keep press-and-hold seek available when native HDR bypasses GlVideoSurface.
    LaunchedEffect(activePlayer, nativeHoldSeekDirection, usingVlc) {
        val direction = nativeHoldSeekDirection
        if (direction == 0) return@LaunchedEffect
        if (usingVlc) {
            val wasPlaying = playerViewModel.engine.isPlaying.value
            val previousSpeed = playerViewModel.engine.playbackSpeed.value
            try {
                if (direction > 0) {
                    playerViewModel.engine.setPlaybackSpeed(4f)
                    playerViewModel.engine.play()
                } else playerViewModel.engine.pause()
                while (direction < 0) {
                    delay(500L)
                    playerViewModel.engine.seekRelative(-1_000L)
                }
                awaitCancellation()
            } finally {
                playerViewModel.engine.setPlaybackSpeed(previousSpeed)
                if (wasPlaying) playerViewModel.engine.play()
                else playerViewModel.engine.pause()
            }
        } else {
        val wasPlaying = activePlayer.isPlaying
        val previousParameters = activePlayer.playbackParameters
        val previousSeekParameters = activePlayer.seekParameters
        activePlayer.setSeekParameters(SeekParameters.EXACT)
        if (direction > 0) {
            activePlayer.playbackParameters = PlaybackParameters(4f)
            activePlayer.play()
        } else {
            activePlayer.pause()
        }
        try {
            while (direction < 0) {
                delay(500L)
                playerViewModel.engine.seekRelative(-1_000L)
            }
            awaitCancellation()
        } finally {
            runCatching { activePlayer.playbackParameters = previousParameters }
            runCatching { activePlayer.setSeekParameters(previousSeekParameters) }
            if (wasPlaying) runCatching { activePlayer.play() }
            else runCatching { activePlayer.pause() }
        }
        }
    }

    LaunchedEffect(showAspectRatioIndicator, aspectRatioMode) {
        if (showAspectRatioIndicator) {
            delay(1400)
            showAspectRatioIndicator = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .onGloballyPositioned { guideRootOrigin = it.positionInWindow() },
        contentAlignment = Alignment.Center,
    ) {
        // This exclusive branch keeps only one SurfaceView in the window. Growing
        // files stay native even while Matroska track metadata arrives incrementally.
        val sourceWidth = if (usingVlc) vlcVideoSize.first else videoWidth
        val sourceHeight = if (usingVlc) vlcVideoSize.second else videoHeight
        // One geometry for every backend: the picture keeps the video's shape (except
        // Stretch); frame-shape modes crop to that frame and cover the rest black.
        val videoGeometry = com.example.player.VideoGeometryCalculator.compute(
            screenWidth = containerSize.width,
            screenHeight = containerSize.height,
            videoWidth = sourceWidth,
            videoHeight = sourceHeight,
            mode = aspectRatioMode,
            pixelWidthHeightRatio = if (usingVlc) 1f else videoPixelWidthHeightRatio,
            rotationDegrees = if (usingVlc) 0 else videoRotationDegrees,
            zoom = videoScale,
        )
        val targetPicture = videoGeometry?.let { IntSize(it.pictureWidth, it.pictureHeight) }
        val targetWindow = videoGeometry?.let { IntSize(it.windowWidth, it.windowHeight) }
        // Size-mode changes and rotation glide; pinch follows the fingers.
        val pictureAnim = remember { Animatable(IntSize.Zero, IntSize.VectorConverter) }
        val windowAnim = remember { Animatable(IntSize.Zero, IntSize.VectorConverter) }
        LaunchedEffect(targetPicture, targetWindow, pinchActive) {
            val picture = targetPicture ?: return@LaunchedEffect
            val frame = targetWindow ?: return@LaunchedEffect
            if (pictureAnim.value == IntSize.Zero || pinchActive) {
                pictureAnim.snapTo(picture)
                windowAnim.snapTo(frame)
            } else {
                val spec = tween<IntSize>(durationMillis = 280, easing = FastOutSlowInEasing)
                launch { windowAnim.animateTo(frame, spec) }
                pictureAnim.animateTo(picture, spec)
            }
        }
        val displaySize = targetPicture?.let { pictureAnim.value.takeIf { v -> v != IntSize.Zero } ?: it }
        val shownWindow = targetWindow?.let { windowAnim.value.takeIf { v -> v != IntSize.Zero } ?: it }
        // How far the picture can move: only where it overflows the visible area.
        val limit = videoGeometry?.let { frame ->
            Offset(
                ((frame.pictureWidth - minOf(frame.windowWidth, containerSize.width)).coerceAtLeast(0) / 2f),
                ((frame.pictureHeight - minOf(frame.windowHeight, containerSize.height)).coerceAtLeast(0) / 2f),
            )
        } ?: Offset.Zero
        SideEffect { panLimit = limit }
        val pan = clampPan(videoPan, limit)
        val grade = pictureGrade
        val color = videoColor
        Box(Modifier.fillMaxSize().offset { IntOffset(pan.x.roundToInt(), pan.y.roundToInt()) }) {
        if (usingVlc) {
            if (displaySize != null) {
                val sourceSize = if (sourceWidth > 0 && sourceHeight > 0) IntSize(sourceWidth, sourceHeight) else null
                VlcHdrVideoSurface(playerViewModel.engine.vlcSurfaceEngine, Modifier.fillMaxSize(),
                    displaySize, sourceSize)
            }
        } else if (gradedPipeline && grade != null && color != null && displaySize != null) {
            // Only the decoder's output surface changes here; playback keeps running.
            key(activePlayer, pipelineWantsHdr) {
                com.example.ui.GradedVideoSurface(
                    player = activePlayer,
                    grade = grade,
                    color = color,
                    videoSize = IntSize(sourceWidth, sourceHeight),
                    displaySize = displaySize,
                    wantHdr = pipelineWantsHdr,
                    onOutputHdr = { pipelineOutputHdr = it; pipelineOutputKnown = true },
                    onAttached = { playerViewModel.engine.refreshPausedFrame() },
                    onFirstFrame = { pipelineFirstFrames++ },
                    onFailed = {
                        // Release a held copy at once: the direct surface takes over.
                        pipelineFirstFrames++
                        playerViewModel.engine.onPicturePipelineFailed()
                        android.widget.Toast.makeText(context, "Picture modes aren't available on this phone",
                            android.widget.Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            NativeHdrPlayerSurface(activePlayer, Modifier.fillMaxSize(), bufferSize = null,
                displaySize = displaySize)
        }
        }
        handoverFrame?.let { frame ->
            val rect = handoverRect
            val handoverAlpha = remember(frame) { androidx.compose.animation.core.Animatable(1f) }
            LaunchedEffect(frame) {
                val waitsFrom = handoverWaitsFrom
                if (waitsFrom != null) {
                    // Moving onto the picture pipeline: keep the copy until it has drawn.
                    kotlinx.coroutines.withTimeoutOrNull(1_500) {
                        androidx.compose.runtime.snapshotFlow { pipelineFirstFrames }.first { it != waitsFrom }
                    }
                    delay(50)
                } else {
                    // The new surface needs a few frames to start (a paused one is redrawn at 250 ms).
                    delay(450)
                }
                handoverAlpha.animateTo(0f, tween(150))
                if (handoverFrame === frame) {
                    handoverFrame = null
                    handoverWaitsFrom = null
                }
            }
            var origin by remember { mutableStateOf(Offset.Zero) }
            androidx.compose.foundation.Canvas(
                Modifier.fillMaxSize()
                    .onGloballyPositioned { origin = it.positionInWindow() }
                    .alpha(handoverAlpha.value)
            ) {
                if (rect != null) drawImage(
                    frame,
                    dstOffset = IntOffset((rect.left - origin.x).roundToInt(), (rect.top - origin.y).roundToInt()),
                    dstSize = IntSize(rect.width(), rect.height()),
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                )
            }
        }
        // Brightness above 100% is drawn into the video by the picture pipeline;
        // no layer is laid over the picture. Only frame-shape modes add black mattes.
        val matteWindow = shownWindow
        if (videoGeometry != null && matteWindow != null &&
            videoGeometry.copy(windowWidth = matteWindow.width, windowHeight = matteWindow.height)
                .needsMattes(containerSize.width, containerSize.height)) {
            val frame = videoGeometry.copy(windowWidth = matteWindow.width, windowHeight = matteWindow.height)
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val top = ((size.height - frame.windowHeight) / 2f).coerceAtLeast(0f)
                val bottom = (top + frame.windowHeight).coerceAtMost(size.height)
                val left = ((size.width - frame.windowWidth) / 2f).coerceAtLeast(0f)
                val right = (left + frame.windowWidth).coerceAtMost(size.width)
                val black = Color.Black
                if (top > 0f) drawRect(black, size = androidx.compose.ui.geometry.Size(size.width, top))
                if (bottom < size.height) drawRect(black, topLeft = androidx.compose.ui.geometry.Offset(0f, bottom),
                    size = androidx.compose.ui.geometry.Size(size.width, size.height - bottom))
                if (left > 0f) drawRect(black, topLeft = androidx.compose.ui.geometry.Offset(0f, top),
                    size = androidx.compose.ui.geometry.Size(left, bottom - top))
                if (right < size.width) drawRect(black, topLeft = androidx.compose.ui.geometry.Offset(right, top),
                    size = androidx.compose.ui.geometry.Size(size.width - right, bottom - top))
            }
        }

        val surfaceMaskAlpha by animateFloatAsState(
            targetValue = if (firstFrameRendered) 0f else 1f,
            animationSpec = tween(150),
            label = "firstFrameMaskAlpha"
        )
        if (surfaceMaskAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(surfaceMaskAlpha)
                    .background(Color.Black)
            )
        }



        key(currentVideo?.uri) {
            // Keep one Compose gesture owner above every rendering backend.
            // Native SurfaceViews remain non-clickable and the GLES view no
            // longer receives a competing touch stream.
            com.example.ui.components.GestureOverlay(
                isLocked = isScreenLocked,
                onSingleTap = {
                    if (isScreenLocked) showLockedUnlockControl = !showLockedUnlockControl
                    else areControlsVisible = !areControlsVisible
                },
                onDoubleTapLeft = { skipBy(-10_000L) },
                onDoubleTapCenter = { playerViewModel.togglePlayPause() },
                onDoubleTapRight = { skipBy(10_000L) },
                isPlaying = isPlaying,
                onBrightnessDelta = { delta ->
                    activity?.let { act ->
                        applyWindowBrightness(act.window, playerViewModel.onBrightnessGesture(delta, act.window.attributes.screenBrightness))
                        startLiveBrightnessBoost(act)
                    }
                },
                onVolumeDelta = { delta -> playerViewModel.onVolumeGesture(delta) },
                onScrubStart = { smoothSeekController.clear(); playerViewModel.onScrubStart() },
                onScrubMove = { delta -> playerViewModel.onScrubMove(delta) },
                onScrubEnd = { playerViewModel.onScrubEnd() },
                onScrubCancel = { playerViewModel.onScrubCancel() },
                onBrightnessGestureStart = playerViewModel::onBrightnessGestureStart,
                onBrightnessGestureEnd = {
                    fun commitBrightness() {
                        playerViewModel.onBrightnessGestureEnd()
                        // Re-apply the committed level after release. Some devices
                        // deliver a preference-state update in the same frame as the
                        // final pointer event; writing the final value here prevents
                        // that update from visually undoing a completed swipe.
                        playerViewModel.playerBrightness.value?.let { level ->
                            activity?.let { act ->
                                val attributes = act.window.attributes
                                attributes.screenBrightness = level.coerceAtMost(1f)
                                act.window.attributes = attributes
                            }
                        }
                    }
                    // Crossing 100% moves the video onto (or off) the picture pipeline. Hold the
                    // current frame on screen while that happens instead of showing black.
                    val level = playerViewModel.playerBrightness.value ?: 1f
                    // The engine's own value: the collected state can lag a swipe that already moved.
                    val grade = playerViewModel.engine.pictureGrade.value
                    val act = activity
                    val switching = !usingVlc && !isHdrContent && act != null &&
                        ((grade == null && level > 1f) ||
                            (grade != null && grade.preset == com.example.player.ColorPresets.NEUTRAL && level <= 1f))
                    if (switching && act != null) {
                        // The pipeline only shows once the video's colour is known.
                        val ontoPipeline = grade == null && playerViewModel.engine.videoColor.value != null
                        val framesBefore = pipelineFirstFrames
                        com.example.ui.VideoFrameHandover.capture(act.window.decorView) { bitmap, rect ->
                            if (bitmap != null && rect != null) {
                                handoverWaitsFrom = if (ontoPipeline) framesBefore else null
                                handoverFrame = bitmap.asImageBitmap()
                                handoverRect = rect
                            }
                            commitBrightness()
                        }
                    } else {
                        commitBrightness()
                    }
                },
                onVolumeGestureStart = { playerViewModel.onVolumeGestureStart() },
                onVolumeGestureEnd = { playerViewModel.onVolumeGestureEnd() },
                brightnessLevel = brightnessLevel,
                volumeLevel = volumeLevel,
                // PlayerScreen already renders the shared seek-preview HUD.
                scrubTimeMs = null,
                scrubDeltaMs = 0L,
                doubleTapOffsetMs = smoothSeekController.offsetMs,
                onPinchZoom = { zoomFactor ->
                    pinchActive = true; pinchToken++
                    playerViewModel.setVideoScale(videoScale * zoomFactor)
                    showZoomOverlay = true
                },
                onPinchPan = { delta ->
                    pinchActive = true; pinchToken++
                    videoPan = clampPan(videoPan + delta)
                },
                onLongPress = { x, width ->
                    when {
                        x < width / 3f -> {
                            nativeHoldSeekDirection = -1
                            holdSeekSide = HoldSeekSide.REWIND
                        }
                        x > width * 2f / 3f -> {
                            nativeHoldSeekDirection = 1
                            holdSeekSide = HoldSeekSide.FORWARD
                        }
                        else -> showAspectPicker = true
                    }
                },
                onLongPressEnd = {
                    nativeHoldSeekDirection = 0
                    holdSeekSide = null
                },
                modifier = Modifier.fillMaxSize().testTag("player_gesture_surface"),
            )
        }

        AspectRatioPickerOverlay(
            visible = showAspectPicker,
            current = aspectRatioMode,
            onSelect = {
                playerViewModel.setAspectRatio(it)
                showAspectPicker = false
                showAspectRatioIndicator = true
            },
            modifier = Modifier.align(Alignment.CenterStart),
        )

        AspectRatioOverlayIndicator(
            visible = showAspectRatioIndicator,
            mode = aspectRatioMode,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp),
        )

        SpeedOverlayIndicator(
            visible = showSpeedOverlay,
            speedLabel = formatSpeedLabel(playbackSpeed),
            modifier = Modifier.align(Alignment.Center),
        )

        ZoomOverlayIndicator(
            visible = showZoomOverlay,
            scale = videoScale,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 58.dp),
        )

        HoldSeekOverlayIndicator(
            side = holdSeekSide,
            modifier = Modifier
                .align(if (holdSeekSide == HoldSeekSide.REWIND) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 28.dp),
        )

        SeekPreviewHud(
            targetMs = scrubTimeMs ?: smoothSeekController.targetMs.takeIf { showButtonSeekPreview },
            deltaMs = if (scrubTimeMs != null) scrubDeltaMs else smoothSeekController.offsetMs,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 70.dp),
        )

        if (subtitleCueText.isNotEmpty() && !isScreenLocked) {
            // Keep captions at the bottom of the visible video area in every size
            // mode, at their own size (no stretching of the text).
            val captionArea = videoGeometry?.let { frame ->
                with(controlsDensity) {
                    Modifier.size(
                        minOf(frame.windowWidth, containerSize.width).toDp(),
                        minOf(frame.windowHeight, containerSize.height).toDp(),
                    )
                }
            } ?: Modifier.fillMaxSize()
            Box(modifier = Modifier.align(Alignment.Center).then(captionArea)) {
                Text(
                    text = subtitleCueText.joinToString("\n"),
                    style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                    color = Color(subtitleStyle.textColorHex),
                    fontSize = subtitleStyle.fontSizeSp.coerceIn(12, 48).sp,
                    fontFamily = when (subtitleStyle.fontFamily) {
                        "Monospace" -> FontFamily.Monospace
                        "Serif" -> FontFamily.Serif
                        "Cursive" -> FontFamily.Cursive
                        else -> FontFamily.SansSerif
                    },
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 24.dp,
                            end = 24.dp,
                            bottom = (24 + subtitleStyle.verticalOffsetDp.coerceIn(0, 240)).dp,
                        )
                        .background(
                            Color.Black.copy(alpha = subtitleStyle.bgOpacity.coerceIn(0f, 1f)),
                            RoundedCornerShape(5.dp),
                        )
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }

        // 2. UI Controls Overlay Layer
        ControlsOverlay(
            onBottomControlsHeight = { bottomControlsHeight = with(controlsDensity) { it.toDp() } },
            isVisible = areControlsVisible,
            isLocked = isScreenLocked,
            showLockedUnlockControl = showLockedUnlockControl,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs,
            video = currentVideo,
            aspectRatioMode = aspectRatioMode,
            playbackSpeed = playbackSpeed,
            isBgPlayActive = isBgPlayActive,
            videoScale = videoScale,
            onTogglePlayPause = { playerViewModel.setPlaying(!isPlaying) },
            onSeekTo = playerViewModel::seekTo,
            onSeekBarTouch = { touching ->
                touchingSeekBar = touching
                if (touching) smoothSeekController.clear()
            },
            onRewind10 = { skipBy(-10_000L, fromButton = true) },
            onFastForward10 = { skipBy(10_000L, fromButton = true) },
            onPrevious = { playAdjacentVideo(-1) },
            onNext = { playAdjacentVideo(1) },
            onBack = onBack,
            onToggleLock = {
                val locking = !isScreenLocked
                playerViewModel.engine.setScreenLocked(locking)
                areControlsVisible = !locking
                showLockedUnlockControl = locking
                if (locking) {
                    playerViewModel.closeSheet()
                    showAspectPicker = false
                    showHdrPresetMenu = false
                    showHdrCustomizer = false
                }
            },
            onRotateScreen = {
                playerViewModel.cycleScreenOrientation(
                    context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            },
            onZoomIn = { playerViewModel.zoomIn() },
            onZoomOut = { playerViewModel.zoomOut() },
            onEnterPip = onEnterPip,
            onToggleBgPlay = { playerViewModel.playAsAudio(); onPlayAsAudio() },
            isMuted = isMuted,
            onToggleMute = { playerViewModel.toggleMute() },
            onOpenFile = { videoPickerLauncher.launch("video/*") },
            isHdrEnhanceActive = applyColorPresetToVideo,
            pictureModeLabel = if (applyColorPresetToVideo) hdrColorPreset.name.removePrefix("HDR ").removeSuffix(" HDR") else "Original",
            isHdrSwitching = managedHdrSwitching,
            onToggleHdrEnhance = {
                showHdrPresetMenu = false
                showHdrCustomizer = false
                changePicture(!shouldApplyColorPreset(hdrColorPreset, hdrEnhanceActive), playerViewModel::togglePictureEnhancement)
            },
            onHdrBounds = { guideHdrBounds = it },
            onAspectBounds = { guideAspectBounds = it },
            onEqualizerBounds = { guideEqualizerBounds = it },
            equalizerPresets = com.example.ui.components.EqualizerPresetNames,
            selectedEqualizerPreset = equalizerPreset,
            onEqualizerPresetSelected = { playerViewModel.setEqualizerPreset(it) },
            onLongPressHdrEnhance = {
                showHdrPresetMenu = true
                showHdrCustomizer = false
            },
            onToggleSubtitles = {
                // CC now opens the caption picker on a normal tap. Cycling tracks
                // was undiscoverable and prevented users from seeing the embedded
                // languages in a movie unless they knew to long-press the icon.
                playerViewModel.refreshCaptionTracks()
                playerViewModel.openSheet(ActiveSheet.SUBTITLE_SETTINGS)
            },
            onOpenAudioSettings = {
                if (activeSheet == ActiveSheet.AUDIO_SETTINGS) {
                    playerViewModel.closeSheet()
                } else {
                    playerViewModel.openSheet(ActiveSheet.AUDIO_SETTINGS)
                }
            },
            onOpenEqualizer = {
                if (activeSheet == ActiveSheet.EQUALIZER) {
                    playerViewModel.closeSheet()
                } else {
                    playerViewModel.openSheet(ActiveSheet.EQUALIZER)
                }
            },
            onOpenVideoSettings = { playerViewModel.openSheet(ActiveSheet.VIDEO_SETTINGS) },
            onOpenTelemetry = { playerViewModel.openSheet(ActiveSheet.DECODER_TELEMETRY) },
            onCycleAspectRatio = {
                playerViewModel.cycleAspectRatio()
                showAspectRatioIndicator = true
            },
            onLongPressAspectRatio = { showAspectPicker = true },
            onAspectRatioSelected = {
                playerViewModel.setAspectRatio(it)
                showAspectRatioIndicator = true
            },
            onCycleSpeed = {
                val nextSpeed = nextPlaybackSpeed(playbackSpeed)
                playerViewModel.setPlaybackSpeed(nextSpeed)
                showSpeedOverlay = true
            },
            chapterStartsMs = chapters.map { it.startMs },
            onOpenChapters = { showChapters = true },
            onScreenshot = screenshot@{
                val host = activity ?: return@screenshot
                if (savingFrame) return@screenshot
                savingFrame = true
                seekScope.launch {
                    val result = com.example.player.FrameCapture.capture(
                        host, currentVideo?.uri, currentPositionMs, currentVideo?.title)
                    savingFrame = false
                    val text = when (result) {
                        is com.example.player.FrameCapture.Result.Saved -> "Frame saved to Pictures/HiOne"
                        com.example.player.FrameCapture.Result.NeedsStoragePermission ->
                            "Allow storage access for HiOne to save pictures"
                        com.example.player.FrameCapture.Result.Failed -> "Couldn't save this frame. Try again."
                    }
                    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            isNightAudio = nightAudio,
            onToggleNightAudio = {
                val text = when (playerViewModel.toggleNightAudio()) {
                    PlayerViewModel.NightAudioResult.ON -> "Night audio on: quieter peaks, clearer voices"
                    PlayerViewModel.NightAudioResult.OFF -> "Night audio off"
                    PlayerViewModel.NightAudioResult.NEEDS_PREMIUM -> "Night audio is part of HiOne Premium"
                    PlayerViewModel.NightAudioResult.NOT_SUPPORTED ->
                        if (usingVlc) "Night audio doesn't work with this video's player engine"
                        else "Night audio isn't supported on this phone"
                }
                android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
            },
        )

        if (showChapters && chapters.isNotEmpty()) {
            val currentIndex = chapters.indexOfLast { it.startMs <= currentPositionMs }
            AlertDialog(
                onDismissRequest = { showChapters = false },
                title = { Text("Chapters") },
                text = {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(chapters.size) { index ->
                            val chapter = chapters[index]
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clickable {
                                        playerViewModel.seekTo(chapter.startMs)
                                        showChapters = false
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    formatChapterTime(chapter.startMs),
                                    fontSize = 13.sp,
                                    modifier = Modifier.width(72.dp),
                                )
                                Text(
                                    chapter.title,
                                    fontSize = 14.sp,
                                    fontWeight = if (index == currentIndex) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showChapters = false }) { Text("Close") } },
            )
        }

        if (firstFrameRendered && !isScreenLocked && areControlsVisible && !showHdrPresetMenu && !showHdrCustomizer && activeSheet == ActiveSheet.NONE) {
            com.example.ui.components.PlayerGestureCoach(
                playerTip, guideHdrBounds, guideAspectBounds, guideEqualizerBounds, guideRootOrigin,
                modifier = Modifier.fillMaxSize(),
            )
        }
            com.example.ui.HdrEnablingWindow(hdrWindow == true && playerError == null,
                if (applyColorPresetToVideo) hdrColorPreset.name else playerViewModel.lastEnhancedPreset.name) { hdrWindow = null }
            com.example.ui.HdrDisablingWindow(hdrWindow == false && playerError == null) { hdrWindow = null }
            com.example.ui.HdrOverlayIndicator(
                visible = hdrWindow == null && showHdrStatusOverlay,
                hdrActive = applyColorPresetToVideo,
                preset = hdrColorPreset,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp),
            )
        val pictureMenuBottomInset = if (areControlsVisible) {
            val halfHeight = with(controlsDensity) { (containerSize.height / 2).toDp() }
            val inset = minOf(bottomControlsHeight + 4.dp, halfHeight)
            if (!showHdrCustomizer && containerSize.width > containerSize.height) {
                (inset - 12.dp).coerceAtLeast(0.dp)
            } else inset
        } else 12.dp
        HdrPresetMenu(
            onClose = { showHdrPresetMenu = false; showHdrCustomizer = false },
            visible = showHdrPresetMenu || showHdrCustomizer,
            selected = hdrColorPreset,
            customPreset = draftCustomHdrPreset,
            customizing = showHdrCustomizer,
            selectedColor = selectedHdrColor,
            colorIntensity = com.example.player.selectiveIntensityFromAdjustment(colourBands[selectedHdrColor]),
            colorIntensities = colourBands.mapValues { com.example.player.selectiveIntensityFromAdjustment(it.value) },
            colorSaturations = colourBands.mapValues { it.value?.saturation ?: 1f },
            enhancementActive = applyColorPresetToVideo,
            onToggleEnhancement = { changePicture(!applyColorPresetToVideo, playerViewModel::togglePictureEnhancement) },
            onCopyDiagnostics = {
                // Picture/HDR facts only: no file names, paths or account data.
                val act = activity
                val text = playerViewModel.engine.pictureDiagnostics(act)
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                val copied = runCatching {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("HiOne picture info", text)); true
                }.getOrDefault(false)
                android.widget.Toast.makeText(context, if (copied) "Picture info copied" else "Could not copy picture info",
                    android.widget.Toast.LENGTH_SHORT).show()
            },
            onColorSelected = {
                selectedHdrColor = it
                // Selecting a swatch only selects its controls. It must not tint the
                // picture, reset global controls or enable HDR by itself.
            },
            onBandChange = { intensity, saturation ->
                val hue = hdrColorHue(selectedHdrColor.color)
                val otherBands = draftCustomHdrPreset.targetAdjustments.filterNot { kotlin.math.abs(it.hue - hue) < .001f }
                val gain = 1.2f - 0.4f * intensity
                val neutral = kotlin.math.abs(gain - 1f) < .001f && kotlin.math.abs(saturation - 1f) < .001f
                val nextPreset = draftCustomHdrPreset.copy(
                    targetAdjustments = if (neutral) otherBands else otherBands + ColorTargetAdjustment(hue, gain, gain, gain, saturation),
                )
                draftCustomHdrPreset = nextPreset
                changePicture(shouldApplyColorPreset(nextPreset, true)) { playerViewModel.selectPictureMode(nextPreset) }
            },
            onCustomize = {
                showHdrCustomizer = true
            },
            onCustomPresetChange = { preset ->
                draftCustomHdrPreset = preset.copy(name = ColorPresets.CUSTOM.name)
                changePicture(shouldApplyColorPreset(preset, preset != ColorPresets.HDR_DISABLED)) { playerViewModel.selectPictureMode(preset.copy(name = ColorPresets.CUSTOM.name)) }
            },
            onApplyCustomPreset = { preset ->
                changePicture(shouldApplyColorPreset(preset, preset != ColorPresets.HDR_DISABLED)) { playerViewModel.selectPictureMode(preset.copy(name = ColorPresets.CUSTOM.name)) }
            },
            onSelect = { preset ->
                changePicture(shouldApplyColorPreset(preset, preset != ColorPresets.HDR_DISABLED)) { playerViewModel.selectPictureMode(preset) }
                hdrMenuInteractionNonce++
            },
            onUserInteraction = { hdrMenuInteractionNonce++ },
                            onAdjustingChange = { isHdrMenuInteracting = it },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 28.dp, bottom = pictureMenuBottomInset),
        )

        if (isNetworkStream && isBuffering && !isPlaying && playerError == null && !isScreenLocked) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(24.dp)
                    .semantics { contentDescription = "Buffering stream" },
                strokeWidth = 2.dp,
                color = Color.White,
            )
        }

        if (showStartOverPrompt && !isScreenLocked) {
            Button(
                onClick = { playerViewModel.playCurrentVideoFromStart() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = if (areControlsVisible) bottomControlsHeight + 8.dp else 32.dp)
                    .heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White.copy(alpha = 0.92f),
                    contentColor = Color.Black,
                ),
            ) {
                Text("Start over", fontSize = 11.sp)
            }
        }

        // Error Card Overlay
        playerError?.let { err ->
            val isDecoderCapabilityError = err.startsWith("This device cannot decode")
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEE000000)),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    border = androidx.compose.foundation.BorderStroke(1.dp, com.example.ui.theme.LocalHiPalette.current.surfaceBorder),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Error",
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (isDecoderCapabilityError) "Video Not Supported" else "Playback Failed",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = err,
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = { currentVideo?.let { playerViewModel.playVideo(it) } },
                                colors = ButtonDefaults.buttonColors(containerColor = com.example.ui.theme.HiPrimaryCyan, contentColor = Color.Black)
                            ) {
                                Text("Retry")
                            }
                            OutlinedButton(
                                onClick = { videoPickerLauncher.launch("video/*") }
                            ) {
                                Text("Open local video", color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        // 4. Modal Bottom Sheets & Dialogs
        when (activeSheet) {
            ActiveSheet.AUDIO_SETTINGS -> {
                AudioSettingsBottomSheet(
                    audioTracks = availableAudioTracks,
                    volumeBoostPercent = volumeBoostPercent,
                    audioDelayMs = audioDelayMs,
                    onSelectTrack = {
                        playerViewModel.selectAudioTrack(it)
                        playerViewModel.closeSheet()
                    },
                    onVolumeBoostChange = { playerViewModel.setVolumeBoost(it) },
                    onAudioDelayChange = { playerViewModel.setAudioDelay(it) },
                    onDismiss = { playerViewModel.closeSheet() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 12.dp, bottom = 128.dp),
                )
            }
            ActiveSheet.EQUALIZER -> {
                EqualizerBottomSheet(
                    selectedPreset = equalizerPreset,
                    customBandsDb = equalizerBandsDb,
                    onSelectPreset = { playerViewModel.setEqualizerPreset(it) },
                    onCustomBandChange = { index, gainDb ->
                        playerViewModel.setCustomEqualizerBand(index, gainDb)
                    },
                    onDismiss = { playerViewModel.closeSheet() },
                )
            }
            ActiveSheet.VIDEO_SETTINGS -> {
                VideoSettingsBottomSheet(
                    currentAspectRatio = aspectRatioMode,
                    onAspectRatioSelected = {
                        playerViewModel.setAspectRatio(it)
                        showAspectRatioIndicator = true
                        playerViewModel.closeSheet()
                    },
                    sleepTimerMinutes = sleepTimerMinutes,
                    onSetSleepTimer = { playerViewModel.setSleepTimer(it) },
                    currentThemeMode = currentThemeMode,
                    onThemeSelected = onThemeSelected,
                    onDismiss = { playerViewModel.closeSheet() }
                )
            }
            ActiveSheet.SUBTITLE_SETTINGS -> {
                SubtitleSettingsBottomSheet(
                    videoTitle = currentVideo?.title,
                    videoUri = currentVideo?.uri,
                    videoSizeBytes = currentVideo?.sizeBytes ?: 0L,
                    subtitleTracks = availableSubtitleTracks,
                    subtitleOffsetMs = subtitleOffsetMs,
                    onSelectTrack = { playerViewModel.selectSubtitleTrack(it) },
                    onSubtitleOffsetChange = { playerViewModel.setSubtitleOffset(it) },
                    onLoadExternalSubtitle = { playerViewModel.loadExternalSubtitle(it) },
                    onOpenCustomizeAppearance = { playerViewModel.openSheet(ActiveSheet.SUBTITLE_CUSTOMIZATION) },
                    onDismiss = { playerViewModel.closeSheet() }
                )
            }
            ActiveSheet.DECODER_TELEMETRY -> {
                VideoInfoDialog(
                    video = currentVideo,
                    telemetry = telemetry,
                    onDismiss = { playerViewModel.closeSheet() }
                )
            }
            ActiveSheet.SUBTITLE_CUSTOMIZATION -> {
                SubtitleCustomizationBottomSheet(
                    config = subtitleStyle,
                    onUpdateStyle = { playerViewModel.updateSubtitleStyle(it) },
                    onDismiss = { playerViewModel.closeSheet() }
                )
            }
            ActiveSheet.FETCH_SUBTITLE_URL_DIALOG -> {
                FetchSubtitleUrlDialog(
                    onFetchUrl = { playerViewModel.fetchSubtitleFromUrl(it) },
                    onDismiss = { playerViewModel.closeSheet() }
                )
            }
            else -> {}
        }
    }
}

private fun hdrColorHue(color: Color): Float {
    val max = maxOf(color.red, color.green, color.blue)
    val min = minOf(color.red, color.green, color.blue)
    val chroma = max - min
    if (chroma < 0.001f) return 0f
    val raw = when (max) {
        color.red -> ((color.green - color.blue) / chroma) % 6f
        color.green -> ((color.blue - color.red) / chroma) + 2f
        else -> ((color.red - color.green) / chroma) + 4f
    }
    return ((raw / 6f) + 1f) % 1f
}

private fun formatChapterTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total / 60) % 60
    val sec = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
