package com.example.viewmodel

import com.example.player.ColorPreset
import com.example.player.ColorPresets
import com.example.player.isIdentityTransform

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PlayerPreferencesRepository
import com.example.db.HiPlayerDatabase
import com.example.db.VideoEntity
import com.example.model.AspectRatioMode
import com.example.model.VideoItem
import com.example.model.VideoTrackInfo
import com.example.player.HiMediaSessionService
import com.example.player.HiPlayerEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class ActiveSheet {
    NONE,
    AUDIO_SETTINGS,
    EQUALIZER,
    VIDEO_SETTINGS,
    SUBTITLE_SETTINGS,
    DECODER_TELEMETRY,
    SUBTITLE_CUSTOMIZATION,
    FETCH_SUBTITLE_URL_DIALOG
}

data class SubtitleStyleConfig(
    val fontSizeSp: Int = 16,
    val fontFamily: String = "SansSerif",
    val textColorHex: Long = 0xFFFFFFFF,
    val bgOpacity: Float = 0.6f,
    val verticalOffsetDp: Int = 24
)

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val database = HiPlayerDatabase.getInstance(application)
    private val videoDao = database.videoDao()
    private val preferencesRepo = PlayerPreferencesRepository(application)
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    // Immediate local copies survive an Activity/ViewModel being closed before
    // an asynchronous DataStore write finishes. Existing DataStore values are
    // still used as the fallback for upgrades.
    private val lastPlayerControls = application.getSharedPreferences("player_last_controls_v1", Context.MODE_PRIVATE)
    private val rememberedAudioTracks = application.getSharedPreferences("player_audio_tracks_v1", Context.MODE_PRIVATE)
    private var pendingAudioTrack: Pair<String, VideoTrackInfo>? = null

    val engine = HiPlayerEngine(application, viewModelScope)

    private val _currentVideo = MutableStateFlow<VideoItem?>(null)
    val currentVideo = _currentVideo.asStateFlow()

    /** Chapter marks of the current video, read from MKV/WebM files. Empty when there are none. */
    private val _chapters = MutableStateFlow<List<com.example.player.VideoChapter>>(emptyList())
    val chapters = _chapters.asStateFlow()
    private var chapterJob: Job? = null

    private val _showStartOverPrompt = MutableStateFlow(false)
    val showStartOverPrompt = _showStartOverPrompt.asStateFlow()

    /** Whether SDR playback may request a wide-gamut output surface. */
    val wideColorGamutEnabled = preferencesRepo.settingsFlow
        .map { it.enableWideColorGamut }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val _activeSheet = MutableStateFlow(ActiveSheet.NONE)
    val activeSheet = _activeSheet.asStateFlow()

    // Video Zoom & Scale
    private val _videoScale = MutableStateFlow(1.0f)
    val videoScale = _videoScale.asStateFlow()

    // Subtitle customization and player-window brightness are app preferences,
    // not one-screen Compose state. Keeping them here lets a new player screen
    // start exactly where the user left it.
    private val _subtitleStyle = MutableStateFlow(SubtitleStyleConfig())
    val subtitleStyle = _subtitleStyle.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted = _isMuted.asStateFlow()
    private var muteSaveJob: Job? = null
    private val _playerBrightness = MutableStateFlow<Float?>(null)
    val playerBrightness = _playerBrightness.asStateFlow()

    // Orientation
    private val _screenOrientation = MutableStateFlow(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR)
    val screenOrientation = _screenOrientation.asStateFlow()

    // HUD overlays
    private val _brightnessLevel = MutableStateFlow<Float?>(null) // Up to 2.0f, or null when hidden
    val brightnessLevel = _brightnessLevel.asStateFlow()

    private val _volumeLevel = MutableStateFlow<Float?>(null) // 0.0f to 2.0f or null (hidden)
    val volumeLevel = _volumeLevel.asStateFlow()

    private val _scrubTimeMs = MutableStateFlow<Long?>(null) // null if not scrubbing
    val scrubTimeMs = _scrubTimeMs.asStateFlow()

    private val _scrubDeltaMs = MutableStateFlow<Long>(0L)
    val scrubDeltaMs = _scrubDeltaMs.asStateFlow()
    private var scrubOriginMs = 0L

    private val _sleepTimerMinutesLeft = MutableStateFlow<Int?>(null)
    val sleepTimerMinutesLeft = _sleepTimerMinutesLeft.asStateFlow()

    private var sleepTimerJob: Job? = null
    private var progressSyncJob: Job? = null
    private var hudDismissJob: Job? = null
    private var pendingBrightnessPercent: Int? = null
    private var languageSaveJob: Job? = null
    private var captionSaveJob: Job? = null
    private var brightnessSaveJob: Job? = null
    private var volumeSaveJob: Job? = null
    private var speedSaveJob: Job? = null
    private var pendingSpeedPercent: Int? = null
    // Settings and resume reads are asynchronous. Keep the job so navigation
    // can cancel it before a closed player screen is prepared again.
    private var playRequestJob: Job? = null
    // Transport actions can arrive before the selected item's settings have loaded.
    private var openingAutoPlay: Boolean? = null
    private var ratioRevision = 0L

    private val _customPicturePreset = MutableStateFlow(ColorPresets.CUSTOM)
    val customPicturePreset = _customPicturePreset.asStateFlow()
    private var pictureSaveJob: Job? = null
    private var pendingPicture: ColorPreset? = null
    var lastEnhancedPreset = ColorPresets.NATURAL_HDR
        private set

    /** Night audio (Premium): softer peaks, clearer dialogue. */
    val nightAudio = engine.nightAudio

    init {
        engine.onVideoEnded = { playAdjacentVideo(1) }
        com.example.billing.PremiumStore.init(application)
        if (lastPlayerControls.getBoolean("night_audio", false) && com.example.billing.PremiumStore.featuresUnlocked()) {
            engine.setNightAudio(true)
        }
        startProgressSync()

        viewModelScope.launch {
            engine.availableAudioTracks.collect { restoreFileAudioTrack(it) }
        }

        // The app-level HDR setting previously only changed DataStore. Observe
        // it here so a change takes effect immediately while a video is open.
        viewModelScope.launch {
            preferencesRepo.settingsFlow
                .map { Triple(it.enableHdrEnhance, it.picturePreset, it.customPicturePreset) }
                .distinctUntilChanged()
                .collect { (enabled, savedPreset, custom) ->
                    val selected = if (enabled) savedPreset else ColorPresets.HDR_DISABLED
                    if (pendingPicture != null && pendingPicture != selected) return@collect
                    pendingPicture = null
                    if (!savedPreset.isIdentityTransform()) lastEnhancedPreset = savedPreset
                    _customPicturePreset.value = custom
                    engine.setPictureMode(selected != ColorPresets.HDR_DISABLED, selected)
                }
        }

        observeSetting({ subtitleStyleFor(it) }) { _subtitleStyle.value = it }
        observeSetting({ it.playerBrightnessPercent }, ::applyRememberedBrightness)
        observeSetting({ it.volumeBoostPercent }) { engine.setVolumeBoost(savedVolumeBoost(it)) }
        observeSetting({ it.playbackSpeedPercent }) { saved ->
            if (pendingSpeedPercent == saved) pendingSpeedPercent = null
            engine.setPlaybackSpeed((pendingSpeedPercent ?: saved) / 100f)
        }
        observeSetting({ it.audioDelayMs }, engine::setAudioDelay)
        observeSetting({ it.subtitleOffsetMs }, engine::setSubtitleOffset)
        observeSetting({ it.equalizerPreset to it.equalizerBandsDb }) { (preset, bands) ->
            engine.setEqualizerPreset(preset)
            if (preset == "Custom") bands.forEachIndexed(engine::setCustomEqualizerBand)
        }
    }

    private fun <T> observeSetting(read: (com.example.data.AppPlayerSettings) -> T, apply: (T) -> Unit) {
        viewModelScope.launch {
            preferencesRepo.settingsFlow.map { read(it) }.distinctUntilChanged().collect { apply(it) }
        }
    }

    private fun subtitleStyleFor(settings: com.example.data.AppPlayerSettings) = SubtitleStyleConfig(
        fontSizeSp = settings.subtitleTextSizeSp,
        fontFamily = settings.subtitleFontFamily,
        textColorHex = settings.subtitleTextColorArgb,
        bgOpacity = settings.subtitleBackgroundOpacityPercent / 100f,
        verticalOffsetDp = settings.subtitleVerticalOffsetDp,
    )

    private var playbackQueue: List<VideoItem> = emptyList()
    private var pendingPlaybackQueue: List<VideoItem>? = null

    fun setPlaybackQueue(items: List<VideoItem>) {
        pendingPlaybackQueue = com.example.player.PlaybackQueue.snapshot(items) { it.uri.toString() }
    }

    fun playVideo(video: VideoItem, startPositionOverride: Long? = null,
                  asAudio: Boolean = false, continueQueue: Boolean = false) {
        saveCurrentProgress()
        if (_currentVideo.value != null) com.example.data.PlaybackLoudness.capture(getApplication())
        engine.pause()
        // Unknown metadata selects the native surface while the next item's
        // settings and playback record are loaded asynchronously.
        engine.beginVideoItemTransition()
        if (!continueQueue) {
            playbackQueue = pendingPlaybackQueue?.takeIf { items -> items.any { it.uri == video.uri } }
                ?: listOf(video)
        }
        pendingPlaybackQueue = null
        engine.setBackgroundPlay(asAudio)
        playRequestJob?.cancel()
        openingAutoPlay = true
        val initialRatioRevision = ratioRevision
        pendingAudioTrack = null
        _currentVideo.value = video
        _showStartOverPrompt.value = false
        loadChapters(video)
        playRequestJob = viewModelScope.launch {
            // These are independent local reads. Fetch them together so player
            // preparation is not delayed by settings I/O followed by DAO I/O.
            pictureSaveJob?.join()
            brightnessSaveJob?.join()
            volumeSaveJob?.join()
            speedSaveJob?.join()
            languageSaveJob?.join()
            captionSaveJob?.join()
            muteSaveJob?.join()
            val settingsDeferred = async { preferencesRepo.settingsFlow.first() }
            val recordDeferred = async { videoDao.getVideoRecord(video.uri.toString()) }
            // Movie.srt beside Movie.mkv loads by itself, as in other players.
            val sidecarDeferred = async(kotlinx.coroutines.Dispatchers.IO) { com.example.player.SidecarSubtitles.find(getApplication(), video) }
            val settings = settingsDeferred.await()
            engine.applyConfiguration(
                hwDecoding = settings.hardwareDecoding,
                remuxUltraBuffer = settings.remuxUltraBufferMode,
                tunneling = settings.enableTunneling
            )
            restorePlayerControls(settings)
            // applyConfiguration creates a fresh ExoPlayer, so reapply the
            // persisted picture mode to the replacement instance.
            val selected = pendingPicture ?: if (settings.enableHdrEnhance) settings.picturePreset else ColorPresets.HDR_DISABLED
            engine.setPictureMode(selected != ColorPresets.HDR_DISABLED, selected)

            val record = recordDeferred.await()
            val startPos = startPositionOverride?.coerceAtLeast(0L) ?: com.example.player.playbackResumePosition(
                savedPositionMs = record?.lastPositionMs ?: video.lastPositionMs,
                durationMs = record?.durationMs?.takeIf { it > 0L } ?: video.durationMs,
                growing = video.isPartialDownload || engine.isActivelyGrowingDownload(video.uri),
            )
            _showStartOverPrompt.value = !engine.isBackgroundPlayActive.value && startPositionOverride == null && startPos >= 10_000L

            // Restore the saved ratio before preparing the new item. Previously
            // this happened after prepareMedia, so a quick tap on resize could
            // be overwritten by the Continue Watching restore callback.
            val savedAspect = record?.customAspectRatio?.let {
                runCatching { AspectRatioMode.valueOf(it) }.getOrNull()
            } ?: runCatching { AspectRatioMode.valueOf(settings.defaultAspectRatio) }.getOrDefault(AspectRatioMode.FIT)
            if (initialRatioRevision == ratioRevision) engine.setAspectRatioMode(savedAspect)

            val autoPlay = openingAutoPlay == true
            openingAutoPlay = null
            engine.prepareMedia(
                uri = video.uri,
                autoPlay = autoPlay,
                startPositionMs = startPos,
                mediaMimeType = video.mimeType,
                mediaTitle = video.title,
            )
            pendingAudioTrack = readFileAudioTrack(video.uri)?.let { video.uri.toString() to it }
            restoreFileAudioTrack(engine.availableAudioTracks.value)
            if (settings.subtitlesEnabled) sidecarDeferred.await()?.let { subtitle ->
                if (_currentVideo.value?.uri == video.uri) engine.loadExternalSubtitleFile(subtitle)
            } else sidecarDeferred.cancel()
            engine.getPlayer().let { player ->
                // The playback notification (and lock-screen controls) exist for
                // background listening. Without that setting a video must not post
                // one; it only stops any music that is still playing.
                if (engine.usesVlc.value) {
                    HiMediaSessionService.detachPlayer(player)
                } else if (settings.backgroundPlayEnabled) {
                    HiMediaSessionService.startPlayback(getApplication(), player,
                        onNext = { playAdjacentVideo(1) }, onPrevious = { playAdjacentVideo(-1) })
                } else {
                    HiMediaSessionService.pauseOtherPlayback(player)
                }
            }

        }
    }

    /** Attaches the current video to the playback notification (Background Audio Playback). */
    fun attachVideoSessionForBackground() {
        if (engine.usesVlc.value) return // Exo MediaSession cannot control a LibVLC instance.
        if (_currentVideo.value == null) return
        val player = engine.getPlayer()
        if (HiMediaSessionService.sharedPlayer === player) return
        HiMediaSessionService.startPlayback(getApplication(), player,
            onNext = { playAdjacentVideo(1) }, onPrevious = { playAdjacentVideo(-1) })
    }

    /**
     * Leaves the player without allowing a late settings/record read to prepare
     * and start audio after the UI has returned to the library. PiP and explicit
     * Background Play deliberately bypass this method.
     */
    fun stopForNavigation() {
        playRequestJob?.cancel()
        playRequestJob = null
        openingAutoPlay = null
        _showStartOverPrompt.value = false
        closeSheet()
        engine.stopForNavigation()
        // A stopped player left in the session showed a stuck 00:00 notification.
        HiMediaSessionService.detachPlayer(engine.getPlayer())
        // The library has already persisted the resume point before this path
        // is called. Clearing the selected item prevents a disposed player
        // surface from retaining its title, controls, or growing-download HUD
        // while the main screen is recomposed.
        _currentVideo.value = null
        pendingAudioTrack = null
    }

    /** Keeps a selected stream intact when the app is temporarily backgrounded. */
    fun pauseForAppBackground() {
        // A temporarily hidden activity must retain an item that is still loading.
        if (openingAutoPlay != null) openingAutoPlay = false
        engine.pauseForAppBackground()
    }

    /** Resumes only a stream that was actively paused by the app lifecycle. */
    fun resumeAfterAppForeground() {
        engine.resumeAfterAppForeground()
    }

    fun playCurrentVideoFromStart() {
        _showStartOverPrompt.value = false
        _currentVideo.value?.let { playVideo(it, startPositionOverride = 0L, continueQueue = true) }
    }

    fun dismissStartOverPrompt() {
        _showStartOverPrompt.value = false
    }

    fun playAdjacentVideo(step: Int) {
        val current = _currentVideo.value ?: return
        val next = com.example.player.PlaybackQueue.adjacent(current, playbackQueue, step) { it.uri.toString() }
            ?: return
        playVideo(next, startPositionOverride = 0L, asAudio = engine.isBackgroundPlayActive.value, continueQueue = true)
    }

    fun playAsAudio() {
        closeSheet()
        _showStartOverPrompt.value = false
        engine.setBackgroundPlay(true)
        // Never start the dormant Media3 instance beside an active LibVLC item.
        if (engine.usesVlc.value) {
            engine.play()
            return
        }
        // Keep the existing position and decoder; this is not a new navigation.
        if (playRequestJob?.isActive == true) return
        engine.getPlayer().let { player ->
            player.play()
            HiMediaSessionService.startPlayback(getApplication(), player,
                onNext = { playAdjacentVideo(1) }, onPrevious = { playAdjacentVideo(-1) })
        }
    }

    // Zoom Controls
    fun zoomIn() {
        val current = _videoScale.value
        if (current < 3.0f) {
            _videoScale.value = (current + 0.25f).coerceAtMost(3.0f)
        }
    }

    fun zoomOut() {
        val current = _videoScale.value
        if (current > 1.0f) {
            _videoScale.value = (current - 0.25f).coerceAtLeast(1.0f)
        }
    }

    fun setVideoScale(scale: Float) {
        // Pinch is a zoom operation. Letting it shrink below the selected
        // aspect mode produced a small floating rectangle that the resize
        // button could not reliably recover from.
        _videoScale.value = scale.coerceIn(1.0f, 3.0f)
    }

    fun resetZoom() {
        _videoScale.value = 1.0f
    }

    // Subtitle Customization
    fun updateSubtitleStyle(config: SubtitleStyleConfig) {
        val normalized = config.copy(
            fontSizeSp = config.fontSizeSp.coerceIn(12, 48),
            fontFamily = config.fontFamily.ifBlank { "SansSerif" },
            bgOpacity = config.bgOpacity.coerceIn(0f, 1f),
            verticalOffsetDp = config.verticalOffsetDp.coerceIn(0, 240),
        )
        _subtitleStyle.value = normalized
        viewModelScope.launch {
            preferencesRepo.setSubtitleStyle(
                fontSizeSp = normalized.fontSizeSp,
                fontFamily = normalized.fontFamily,
                textColorArgb = normalized.textColorHex,
                backgroundOpacityPercent = (normalized.bgOpacity * 100f).roundToInt(),
                verticalOffsetDp = normalized.verticalOffsetDp,
            )
        }
    }

    // Orientation Switcher. The first press turns the screen whichever way it isn't facing now:
    // asking for landscape while already sideways changed nothing and looked unresponsive.
    fun cycleScreenOrientation(landscapeNow: Boolean = false) {
        _screenOrientation.value = when (_screenOrientation.value) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR,
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR ->
                if (landscapeNow) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
    }

    // Fetch Subtitle from URL
    fun fetchSubtitleFromUrl(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                if (connection.responseCode == 200) {
                    val content = connection.inputStream.bufferedReader().use { it.readText() }
                    val tempFile = java.io.File.createTempFile("fetched_sub", ".vtt", getApplication<Application>().cacheDir)
                    tempFile.writeText(content)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        loadExternalSubtitle(Uri.fromFile(tempFile))
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Download Current Subtitle - exports whatever subtitle is actually
    // loaded/active for this file (with the current sync offset applied),
    // instead of always writing a fake hardcoded placeholder file.
    fun downloadCurrentSubtitle(context: Context) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val video = _currentVideo.value ?: return@launch
                val exported = engine.getCurrentSubtitleForExport()
                if (exported == null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        android.widget.Toast.makeText(
                            context,
                            "No subtitle is currently loaded for this file - load or fetch one first",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    return@launch
                }
                val (text, extension) = exported
                val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val subFile = java.io.File(downloadsDir, "${video.title.substringBeforeLast(".")}_subtitles$extension")
                subFile.writeText(text)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Saved subtitle to Downloads/${subFile.name}", android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(context, com.example.ui.feedback.UserFacingErrors.report("subtitle_save", e, "Couldn't save subtitles. Check storage access and free space, then try again."), android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }


    fun setPlaying(play: Boolean) {
        if (openingAutoPlay != null) {
            openingAutoPlay = play
            return
        }
        if (play) engine.play() else engine.pause()
        saveCurrentProgress()
    }

    fun togglePlayPause() = setPlaying(!engine.isPlaying.value)

    private fun loadChapters(video: VideoItem) {
        chapterJob?.cancel()
        _chapters.value = emptyList()
        if (!com.example.player.MatroskaChapters.looksLikeMatroska(video.path, video.mimeType, video.title)) return
        chapterJob = viewModelScope.launch {
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.example.player.MatroskaChapters.read(getApplication(), video.uri)
            }
            // Only one mark is not a chapter list worth showing.
            if (_currentVideo.value?.uri == video.uri) _chapters.value = found.takeIf { it.size > 1 }.orEmpty()
        }
    }

    fun seekTo(positionMs: Long) {
        engine.seekTo(positionMs)
        saveCurrentProgress()
    }

    fun seekRelative(deltaMs: Long) {
        engine.seekRelative(deltaMs)
        saveCurrentProgress()
    }

    fun setAspectRatio(mode: AspectRatioMode) {
        ratioRevision++
        engine.setAspectRatioMode(mode)
        viewModelScope.launch { preferencesRepo.setDefaultAspectRatio(mode.name) }
        // Every resize choice starts from its own canonical geometry. Manual
        // zoom must never leak into IMAX, cinema, original, or stretch either.
        _videoScale.value = 1.0f
        val uri = _currentVideo.value?.uri?.toString() ?: return
        viewModelScope.launch { videoDao.updateAspectRatio(uri, mode.name) }
    }

    fun cycleAspectRatio() {
        val modes = AspectRatioMode.entries
        setAspectRatio(modes[(engine.aspectRatioMode.value.ordinal + 1) % modes.size])
    }

    fun toggleMute() {
        val muted = !_isMuted.value
        _isMuted.value = muted
        engine.setMuted(muted)
        muteSaveJob?.cancel()
        muteSaveJob = viewModelScope.launch { preferencesRepo.setPlayerMuted(muted) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val normalized = speed.coerceIn(0.25f, 4f)
        engine.setPlaybackSpeed(normalized)
        val percent = (normalized * 100f).roundToInt()
        pendingSpeedPercent = percent
        speedSaveJob?.cancel()
        speedSaveJob = viewModelScope.launch {
            preferencesRepo.setPlaybackSpeedPercent(percent)
            if (pendingSpeedPercent == percent) pendingSpeedPercent = null
        }
    }

    fun setVolumeBoost(percent: Int) {
        val normalized = percent.coerceIn(0, 100)
        engine.setVolumeBoost(normalized)
        persistVolumeBoost(normalized)
    }

    enum class NightAudioResult { ON, OFF, NEEDS_PREMIUM, NOT_SUPPORTED }

    fun toggleNightAudio(): NightAudioResult {
        val turnOn = !engine.nightAudio.value
        if (turnOn && !com.example.billing.PremiumStore.featuresUnlocked()) return NightAudioResult.NEEDS_PREMIUM
        if (turnOn && !engine.nightAudioSupported) return NightAudioResult.NOT_SUPPORTED
        val applied = engine.setNightAudio(turnOn)
        if (!applied) {
            engine.setNightAudio(false)
            lastPlayerControls.edit().putBoolean("night_audio", false).apply()
            return NightAudioResult.NOT_SUPPORTED
        }
        lastPlayerControls.edit().putBoolean("night_audio", turnOn).apply()
        return if (turnOn) NightAudioResult.ON else NightAudioResult.OFF
    }

    fun setEqualizerPreset(preset: String) {
        engine.setEqualizerPreset(preset)
        viewModelScope.launch {
            preferencesRepo.setEqualizer(engine.equalizerPreset.value, engine.equalizerBandsDb.value)
        }
    }

    fun setCustomEqualizerBand(index: Int, gainDb: Float) {
        engine.setCustomEqualizerBand(index, gainDb)
        viewModelScope.launch {
            preferencesRepo.setEqualizer(engine.equalizerPreset.value, engine.equalizerBandsDb.value)
        }
    }

    fun selectAudioTrack(track: VideoTrackInfo) {
        if (!track.isSupported) return
        pendingAudioTrack = null
        engine.selectAudioTrack(track)
        _currentVideo.value?.uri?.let { saveFileAudioTrack(it, track) }
        // Unknown tags cannot safely become a cross-file language preference.
        val language = com.example.data.normalizeTrackLanguage(track.language)
        if (language != null) {
            lastPlayerControls.edit().putString("audio_language", language).apply()
            languageSaveJob?.cancel()
            languageSaveJob = viewModelScope.launch { preferencesRepo.setPreferredAudioLanguage(language) }
        }
    }

    private fun audioTrackKey(uri: Uri): String? {
        // Never persist credential-bearing network URLs.
        if (uri.scheme !in listOf("content", "file")) return null
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(uri.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun saveFileAudioTrack(uri: Uri, track: VideoTrackInfo) {
        val key = audioTrackKey(uri) ?: return
        val value = org.json.JSONObject().put("id", track.id).put("label", track.label)
            .put("language", track.language ?: "").put("mime", track.mimeType ?: "")
            .put("group", track.trackGroupIndex).put("index", track.trackIndex).toString()
        rememberedAudioTracks.edit().putString(key, value).apply()
    }

    private fun readFileAudioTrack(uri: Uri): VideoTrackInfo? = runCatching {
        val key = audioTrackKey(uri) ?: return null
        val json = org.json.JSONObject(rememberedAudioTracks.getString(key, null) ?: return null)
        VideoTrackInfo(id = json.getString("id"), label = json.getString("label"),
            language = json.optString("language").ifBlank { null },
            mimeType = json.optString("mime").ifBlank { null }, isSelected = false,
            trackType = androidx.media3.common.C.TRACK_TYPE_AUDIO,
            trackGroupIndex = json.getInt("group"), trackIndex = json.getInt("index"))
    }.getOrNull()

    private fun restoreFileAudioTrack(tracks: List<VideoTrackInfo>) {
        val (uri, saved) = pendingAudioTrack ?: return
        if (_currentVideo.value?.uri?.toString() != uri ||
            (!engine.usesVlc.value &&
                engine.getPlayer().currentMediaItem?.localConfiguration?.uri?.toString() != uri)) return
        val track = matchingRememberedAudioTrack(tracks, saved) ?: return
        pendingAudioTrack = null // Clear before selection can emit another track event.
        if (!track.isSelected) engine.selectAudioTrack(track)
    }

    fun selectSubtitleTrack(track: VideoTrackInfo?) {
        if (track != null && !track.isSupported) return
        engine.selectSubtitleTrack(track)
        captionSaveJob?.cancel()
        captionSaveJob = viewModelScope.launch { preferencesRepo.setPreferredSubtitleTrack(track?.language, track != null) }
    }

    fun refreshCaptionTracks() {
        engine.refreshAvailableTracks()
    }

    fun setAudioDelay(ms: Long) {
        val normalized = ms.coerceIn(-10_000L, 10_000L)
        engine.setAudioDelay(normalized)
        viewModelScope.launch {
            preferencesRepo.setAudioDelayMs(normalized)
        }
    }

    fun setSubtitleOffset(ms: Long) {
        val normalized = ms.coerceIn(-10_000L, 10_000L)
        engine.setSubtitleOffset(normalized)
        viewModelScope.launch {
            preferencesRepo.setSubtitleOffsetMs(normalized)
        }
    }

    val hdrEnhanceActive = engine.hdrEnhanceActive

    fun togglePictureEnhancement() {
        val current = pendingPicture ?: engine.hdrColorPreset.value
        val active = com.example.player.shouldApplyColorPreset(current,
            pendingPicture != null || engine.hdrEnhanceActive.value)
        if (active) lastEnhancedPreset = current
        selectPictureMode(com.example.player.toggledPicturePreset(active, lastEnhancedPreset))
    }

    fun selectPictureMode(preset: ColorPreset) {
        pendingPicture = preset
        if (preset != ColorPresets.HDR_DISABLED && !preset.isIdentityTransform()) {
            lastEnhancedPreset = preset
        }
        if (preset.name == ColorPresets.CUSTOM.name) _customPicturePreset.value = preset
        engine.setPictureMode(preset != ColorPresets.HDR_DISABLED, preset)
        val custom = _customPicturePreset.value
        val rememberedPreset = lastEnhancedPreset
        pictureSaveJob?.cancel()
        pictureSaveJob = viewModelScope.launch {
            preferencesRepo.setPictureMode(preset, custom, rememberedPreset)
            if (pendingPicture == preset) pendingPicture = null
        }
    }

    fun loadExternalSubtitle(uri: Uri) {
        engine.loadExternalSubtitleFile(uri)
    }

    fun openSheet(sheet: ActiveSheet) {
        _activeSheet.value = sheet
    }

    fun closeSheet() {
        _activeSheet.value = ActiveSheet.NONE
    }

    // Gesture Handlers
    private var brightnessGestureActive = false

    fun onBrightnessGestureStart() {
        brightnessGestureActive = true
        _volumeLevel.value = null
        hudDismissJob?.cancel()
    }

    fun onBrightnessGestureEnd() {
        brightnessGestureActive = false
        _playerBrightness.value?.let(::persistPlayerBrightness)
        // Switching onto or off the picture pipeline for a boost happens on release.
        engine.setSoftwareBrightnessGain((_playerBrightness.value ?: 1f).coerceAtLeast(1f), commit = true)
        scheduleHudDismiss()
    }

    /** Moves the video onto the picture pipeline mid-swipe, once brightness passes 100%. */
    fun applyBrightnessBoostNow() {
        engine.setSoftwareBrightnessGain((_playerBrightness.value ?: 1f).coerceAtLeast(1f), commit = true)
    }

    fun onBrightnessGesture(delta: Float, windowBrightness: Float): Float {
        val current = _playerBrightness.value ?: windowBrightness.takeIf { it >= 0f } ?: (
            android.provider.Settings.System.getInt(
                getApplication<Application>().contentResolver,
                android.provider.Settings.System.SCREEN_BRIGHTNESS, 128,
            ).coerceIn(1, 255) / 255f
        )
        return onBrightnessGestureLevel(current + delta)
    }

    /** Returns the Android window level. The remaining gain is applied to video frames. */
    fun onBrightnessGestureLevel(level: Float): Float {
        val target = level.coerceIn(0.01f, 2f)
        _brightnessLevel.value = target
        if (brightnessGestureActive) _playerBrightness.value = target else persistPlayerBrightness(target)
        engine.setSoftwareBrightnessGain(target.coerceAtLeast(1f), commit = !brightnessGestureActive)
        scheduleHudDismiss()
        return target.coerceAtMost(1f)
    }

    private var gestureVolumeLevel: Float? = null
    private var gestureSystemVolume: Int? = null

    /** Use Android's stream steps and safety policy with the player's inline HUD. */
    fun handleVideoVolumeKey(event: android.view.KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            android.view.KeyEvent.KEYCODE_VOLUME_MUTE -> AudioManager.ADJUST_TOGGLE_MUTE
            else -> return false
        }
        if (event.action == android.view.KeyEvent.ACTION_UP) return true
        if (event.action != android.view.KeyEvent.ACTION_DOWN) return false
        if (direction == AudioManager.ADJUST_TOGGLE_MUTE && event.repeatCount > 0) return true
        // Past the phone's maximum the buttons continue into the same 100-200% boost as the
        // swipe, and step back down through the boost before lowering Android's own level.
        val boostStep = 10
        val maxBefore = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volumeBefore = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val boostBefore = engine.volumeBoostPercent.value
        val atSystemMax = volumeBefore >= maxBefore
        val boostTarget = when {
            direction == AudioManager.ADJUST_RAISE && atSystemMax -> (boostBefore + boostStep).coerceAtMost(100)
            direction == AudioManager.ADJUST_LOWER && boostBefore > 0 -> (boostBefore - boostStep).coerceAtLeast(0)
            else -> null
        }
        if (boostTarget != null) {
            if (boostTarget != boostBefore) {
                engine.setVolumeBoost(boostTarget)
                persistVolumeBoost(boostTarget)
            }
            _volumeLevel.value = 1f + boostTarget / 100f
            scheduleHudDismiss()
            return true
        }
        try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        } catch (_: SecurityException) {
            // The device can disallow volume changes in its current audio policy.
        }
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        persistPlayerVolume(volume, max)
        _volumeLevel.value = volume.toFloat() / max
        scheduleHudDismiss()
        return true
    }

    fun onVolumeGestureStart() {
        _brightnessLevel.value = null
        hudDismissJob?.cancel()
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        gestureSystemVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        gestureVolumeLevel = if (engine.volumeBoostPercent.value > 0) {
            1f + engine.volumeBoostPercent.value / 100f
        } else gestureSystemVolume!!.toFloat() / max
    }

    fun onVolumeGestureEnd() {
        gestureVolumeLevel = null
        gestureSystemVolume = null
        scheduleHudDismiss()
    }

    fun onVolumeGesture(delta: Float) {
        if (!delta.isFinite()) return
        if (gestureVolumeLevel == null) onVolumeGestureStart()
        // Retain fractional steps for the entire swipe. Rounding each motion
        // event to an integer system-volume step made ordinary swipes do nothing.
        val target = (gestureVolumeLevel!! + delta).coerceIn(0f, 2f)
        gestureVolumeLevel = target
        onVolumeGestureLevel(target)
    }

    /** Applies the complete gesture target without rereading a moving system level. */
    fun onVolumeGestureLevel(level: Float) {
        val target = level.coerceIn(0f, 2f)
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val systemRatio = target.coerceAtMost(1f)
        val targetSystem = (systemRatio * maxVolume).roundToInt().coerceIn(0, maxVolume)
        if (targetSystem != gestureSystemVolume) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetSystem, 0)
            persistPlayerVolume(targetSystem, maxVolume)
            if (gestureVolumeLevel != null) gestureSystemVolume = targetSystem
        }
        val boost = ((target - 1f).coerceAtLeast(0f) * 100f).roundToInt().coerceIn(0, 100)
        if (boost != engine.volumeBoostPercent.value) {
            engine.setVolumeBoost(boost)
            persistVolumeBoost(boost)
        }
        _volumeLevel.value = target
        scheduleHudDismiss()
    }

    private fun persistPlayerBrightness(level: Float) {
        _playerBrightness.value = level
        val percent = (level * 100f).roundToInt().coerceIn(1, 200)
        if (pendingBrightnessPercent == percent) return
        pendingBrightnessPercent = percent
        lastPlayerControls.edit().putInt("brightness", percent).apply()
        brightnessSaveJob?.cancel()
        brightnessSaveJob = viewModelScope.launch {
            preferencesRepo.setPlayerBrightnessPercent(percent)
        }
    }

    private fun persistPlayerVolume(volume: Int, maxVolume: Int) {
        if (maxVolume <= 0) return
        val percent = (volume.toFloat() / maxVolume * 100f).roundToInt()
        com.example.data.PlaybackLoudness.remember(getApplication(), percent)
        volumeSaveJob?.cancel()
        volumeSaveJob = viewModelScope.launch {
            preferencesRepo.setPlayerVolumePercent(percent)
        }
    }

    private fun persistVolumeBoost(percent: Int) {
        lastPlayerControls.edit().putInt("volume_boost", percent.coerceIn(0, 100)).apply()
        viewModelScope.launch {
            preferencesRepo.setVolumeBoostPercent(percent)
        }
    }

    fun onScrubStart() {
        _brightnessLevel.value = null
        _volumeLevel.value = null
        scrubOriginMs = engine.currentPositionMs.value
        _scrubTimeMs.value = scrubOriginMs
        _scrubDeltaMs.value = 0L
    }

    fun onScrubMove(deltaMs: Long) {
        val target = engine.clampSeekTarget(scrubOriginMs + deltaMs)
        _scrubDeltaMs.value = target - scrubOriginMs
        _scrubTimeMs.value = target
    }

    fun onScrubEnd() {
        _scrubTimeMs.value?.let { target ->
            engine.seekToNearby(target)
            saveCurrentProgress()
        }
        _scrubTimeMs.value = null
        _scrubDeltaMs.value = 0L
    }

    fun onScrubCancel() {
        _scrubTimeMs.value = null
        _scrubDeltaMs.value = 0L
    }

    private fun scheduleHudDismiss() {
        if (brightnessGestureActive || gestureVolumeLevel != null) return
        hudDismissJob?.cancel()
        hudDismissJob = viewModelScope.launch {
            delay(1500)
            _brightnessLevel.value = null
            _volumeLevel.value = null
        }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        _sleepTimerMinutesLeft.value = minutes

        if (minutes != null && minutes > 0) {
            sleepTimerJob = viewModelScope.launch {
                var remaining = minutes
                while (remaining > 0 && isActive) {
                    delay(60_000)
                    remaining--
                    _sleepTimerMinutesLeft.value = remaining
                }
                engine.pause()
                _sleepTimerMinutesLeft.value = null
            }
        }
    }

    private fun applyRememberedBrightness(savedPercent: Int) {
        val pending = pendingBrightnessPercent
        if (pending != null && savedPercent != pending) return
        if (pending == savedPercent) pendingBrightnessPercent = null
        val remembered = if (lastPlayerControls.contains("brightness"))
            lastPlayerControls.getInt("brightness", savedPercent).coerceIn(1, 200) else savedPercent
        if (!brightnessGestureActive) {
            val level = remembered.takeIf { it >= 1 }?.div(100f)
            _playerBrightness.value = level
            engine.setSoftwareBrightnessGain(level?.coerceAtLeast(1f) ?: 1f, commit = true)
        }
    }

    private fun savedVolumeBoost(fallback: Int): Int =
        lastPlayerControls.getInt("volume_boost", fallback).coerceIn(0, 100)

    private fun restorePlayerControls(settings: com.example.data.AppPlayerSettings) {
        _subtitleStyle.value = subtitleStyleFor(settings)
        applyRememberedBrightness(settings.playerBrightnessPercent)
        val preferredAudio = lastPlayerControls.getString("audio_language", null) ?: settings.preferredAudioLanguage
        engine.setRememberedTrackPreferences(preferredAudio, settings.preferredSubtitleLanguage, settings.subtitlesEnabled)
        _isMuted.value = settings.playerMuted
        engine.setMuted(settings.playerMuted)

        engine.setVolumeBoost(savedVolumeBoost(settings.volumeBoostPercent))
        engine.setPlaybackSpeed((pendingSpeedPercent ?: settings.playbackSpeedPercent) / 100f)
        engine.setAudioDelay(settings.audioDelayMs)
        engine.setSubtitleOffset(settings.subtitleOffsetMs)
        engine.setEqualizerPreset(settings.equalizerPreset)
        if (settings.equalizerPreset == "Custom") {
            settings.equalizerBandsDb.forEachIndexed { index, gainDb ->
                engine.setCustomEqualizerBand(index, gainDb)
            }
        }

        // This is deliberately scoped to playback start. The app never adjusts
        // the device's media volume merely because a user opens HiOne.
        com.example.data.PlaybackLoudness.restoreForPlayback(getApplication(), settings.playerVolumePercent)
    }

    private var lastProgressWriteMs = 0L
    private fun startProgressSync() {
        progressSyncJob?.cancel()
        progressSyncJob = viewModelScope.launch {
            while (isActive) {
                delay(500)
                if (engine.isPlaying.value) {
                    com.example.data.PlaybackLoudness.capture(getApplication())
                    if (System.currentTimeMillis() - lastProgressWriteMs >= 5_000L) {
                        lastProgressWriteMs = System.currentTimeMillis()
                        saveCurrentProgress()
                    }
                }
            }
        }
    }

    fun saveCurrentProgress() {
        val video = _currentVideo.value ?: return
        // Signed playback URLs are session-only.
        if (video.uri.scheme in setOf("http", "https") && (video.uri.encodedQuery != null || video.uri.encodedFragment != null)) return
        // Private folder videos never appear in history or Continue watching.
        if (com.example.privatevault.PrivateVault.isPrivate(getApplication<Application>(), video.uri)) return
        // The selected library item changes before async settings/probing completes.
        // Never persist the previous decoder's clock under the newly selected URI.
        if (!engine.isPreparedFor(video.uri)) return
        val pos = engine.currentPositionMs.value
        val dur = engine.durationMs.value
        if (pos > 0 || dur > 0) {
            val aspectRatio = engine.aspectRatioMode.value.name
            viewModelScope.launch {
                try {
                    videoDao.savePlaybackProgress(
                        VideoEntity(
                            uriString = video.uri.toString(),
                            title = video.title,
                            lastPositionMs = pos,
                            durationMs = dur,
                            lastWatchedTimestamp = System.currentTimeMillis(),
                            customAspectRatio = aspectRatio
                        )
                    )
                } catch (error: android.database.sqlite.SQLiteException) {
                    android.util.Log.w("HiPlayerPlayback", "Resume position save failed: " + error.javaClass.simpleName)
                }
            }
        }
    }

    override fun onCleared() {
        playRequestJob?.cancel()
        saveCurrentProgress()
        engine.release()
        super.onCleared()
    }

}
