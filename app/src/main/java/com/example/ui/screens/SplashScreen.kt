package com.example.ui.screens

import com.example.data.AppTextSize

import com.example.ui.theme.hiContainerBorder

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Recycling
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.AppThemeMode
import kotlin.math.roundToInt

enum class OnboardingStep {
    SPLASH_LOGO,
    WELCOME_NOTE,
    PERMISSIONS,
}

/** Setup pages after the logo: welcome (look and text size), then permissions. */
private const val SETUP_STEPS = 2

@Composable
fun SplashScreen(
    isFirstLaunch: Boolean,
    onFinish: (selectedTheme: AppThemeMode, textSizeSp: Int) -> Unit,
    onSkip: () -> Unit = {},
    modifier: Modifier = Modifier,
    initialTheme: AppThemeMode = AppThemeMode.SYSTEM,
    onThemeChanged: (AppThemeMode) -> Unit = {},
) {
    val context = LocalContext.current
    var currentStep by rememberSaveable { mutableStateOf(OnboardingStep.SPLASH_LOGO) }
    var selectedTheme by rememberSaveable { mutableStateOf(initialTheme) }
    var textSizeSp by rememberSaveable { mutableStateOf(AppTextSize.DEFAULT) }

    var introShown by rememberSaveable { mutableStateOf(false) }
    var finishing by rememberSaveable { mutableStateOf(false) }
    fun finishOnce() {
        if (!finishing) {
            finishing = true
            onFinish(selectedTheme, textSizeSp)
        }
    }
    BackHandler(enabled = currentStep == OnboardingStep.PERMISSIONS) {
        currentStep = OnboardingStep.WELCOME_NOTE
    }

    // Only persisted settings gate entry. Branding must not impose an artificial wait.
    LaunchedEffect(Unit) {
        if (currentStep != OnboardingStep.SPLASH_LOGO) return@LaunchedEffect
        if (isFirstLaunch) currentStep = OnboardingStep.WELCOME_NOTE else finishOnce()
    }

    com.example.ui.theme.HiPlayerTheme(themeMode = selectedTheme, uiTextScale = AppTextSize.scale(textSizeSp)) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            com.example.ui.theme.LocalHiPalette.current.background,
                            com.example.ui.theme.LocalHiPalette.current.background
                        )
                    )
                )
                .safeDrawingPadding(),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    (slideInHorizontally(tween(260)) { if (forward) it / 6 else -it / 6 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(260)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(180)))
                },
                label = "onboarding_step"
            ) { step ->
                when (step) {
                    OnboardingStep.SPLASH_LOGO -> {
                        SplashLogoView(
                            scale = 1f,
                            alpha = 1f
                        )
                    }

                    OnboardingStep.WELCOME_NOTE -> {
                        WelcomeNoteView(
                            selectedTheme = selectedTheme,
                            onThemeSelected = { selectedTheme = it; onThemeChanged(it) },
                            textSizeSp = textSizeSp,
                            onTextSizeChanged = { textSizeSp = it },
                            playIntro = !introShown,
                            onIntroFinished = { introShown = true },
                            onContinue = {
                                introShown = true
                                currentStep = OnboardingStep.PERMISSIONS
                            },
                            onSkip = {
                                introShown = true
                                if (!finishing) { finishing = true; onSkip() }
                            }
                        )
                    }

                    OnboardingStep.PERMISSIONS -> {
                        PermissionsSetupView(
                            selectedTheme = selectedTheme,
                            onComplete = { finishOnce() },
                            onSkip = { finishOnce() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SplashLogoView(
    scale: Float,
    alpha: Float
) {
    val context = LocalContext.current
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val ambientPulse by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .scale(scale)
            .alpha(alpha)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            contentAlignment = Alignment.Center
        ) {
            // Soft background glow
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                com.example.ui.theme.LocalHiPalette.current.primary.copy(alpha = 0.25f),
                                Color.Transparent
                            )
                        )
                    )
            )

            com.example.ui.components.HiPlayerLogoBadge(
                size = 82.dp,
                shape = RoundedCornerShape(percent = 38)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "HiOne",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = com.example.ui.theme.LocalHiPalette.current.textPrimary,
            letterSpacing = 0.5.sp
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "4K UHD Blu-ray & Hi-Fi Audio",
            fontSize = 12.sp,
            color = com.example.ui.theme.LocalHiPalette.current.primary,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp
        )
    }
}

@Composable
private fun WelcomeNoteView(
    selectedTheme: AppThemeMode,
    onThemeSelected: (AppThemeMode) -> Unit,
    textSizeSp: Int,
    onTextSizeChanged: (Int) -> Unit,
    playIntro: Boolean,
    onIntroFinished: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit
) {
    var footerHeight by remember { mutableStateOf(150.dp) }
    val intro = remember { Animatable(if (playIntro) 0f else 1f) }
    LaunchedEffect(playIntro) {
        if (playIntro) {
            intro.animateTo(1f, tween(1450, easing = FastOutSlowInEasing))
            onIntroFinished()
        } else intro.snapTo(1f)
    }
    val scroll = rememberScrollState()
    // Clipped so the logo, which scrolls with the page, never draws over the status bar.
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val gather = (intro.value / 0.65f).coerceIn(0f, 1f)
        val rise = ((intro.value - 0.55f) / 0.45f).coerceIn(0f, 1f)
        val startY = (maxHeight / 2 - 70.dp).coerceAtLeast(20.dp)
        Column(
            modifier = Modifier.fillMaxSize().padding(bottom = footerHeight)
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val palette = com.example.ui.theme.LocalHiPalette.current
            Spacer(Modifier.height(118.dp))
            Text("Welcome to HiOne", fontSize = 24.sp, fontWeight = FontWeight.Bold,
                color = palette.textPrimary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("Your videos, music and browser together in one app.",
                fontSize = 14.sp, lineHeight = 20.sp, color = palette.textSecondary, textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp))
            Spacer(Modifier.height(20.dp))
            BrightnessHighlight(Modifier.fillMaxWidth().widthIn(max = 720.dp).graphicsLayer {
                val shown = ((intro.value - 0.35f) / 0.30f).coerceIn(0f, 1f)
                alpha = shown; translationY = (1f - shown) * 16.dp.toPx()
            })
            Spacer(Modifier.height(10.dp))
            val features = listOf(
                WelcomeFeatureItem(Icons.Default.Tv, "Videos & HDR", "Picture presets, and resume where you left off"),
                WelcomeFeatureItem(Icons.Default.Headphones, "Music", "Background play, lyrics and equalizer"),
                WelcomeFeatureItem(Icons.Default.Public, "Browser", "Tabs, downloads and online video"),
                WelcomeFeatureItem(Icons.Default.Subtitles, "Subtitles", "Load a file or find open captions"),
                WelcomeFeatureItem(Icons.Default.Recycling, "Recycle Bin", "Bring back removed videos and songs"),
                WelcomeFeatureItem(Icons.Default.TouchApp, "Gestures", "Double-tap to seek, swipe for brightness and volume"),
            )
            BoxWithConstraints(Modifier.fillMaxWidth().widthIn(max = 720.dp)) {
                // Wider screens fit three cards a row; large text gets one card per row so nothing clips.
                val fontScale = LocalDensity.current.fontScale
                val columns = when {
                    fontScale >= 1.5f || maxWidth < 300.dp -> 1
                    maxWidth >= 600.dp -> 3
                    else -> 2
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    features.chunked(columns).forEachIndexed { row, items ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items.forEachIndexed { column, item ->
                                // Cards ease in one after another while the logo settles; decoration only.
                                val order = row * columns + column
                                val shown = ((intro.value - 0.40f - order * 0.06f) / 0.30f).coerceIn(0f, 1f)
                                WelcomeFeature(item, Modifier.weight(1f).fillMaxHeight()
                                    .graphicsLayer { alpha = shown; translationY = (1f - shown) * 16.dp.toPx() })
                            }
                            repeat(columns - items.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Choose your look", modifier = Modifier.align(Alignment.Start), fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp, color = palette.textPrimary)
            Text("You can change it any time in Settings.", modifier = Modifier.align(Alignment.Start),
                fontSize = 13.sp, color = palette.textSecondary)
            Spacer(Modifier.height(6.dp))
            com.example.ui.components.HorizontalThemeSelector(selectedTheme, onThemeSelected)
            Spacer(Modifier.height(20.dp))
            // Text size sits here rather than on its own page, so setup stays short.
            Text("Text size", modifier = Modifier.align(Alignment.Start), fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp, color = palette.textPrimary)
            Text("This page changes as you slide, so you can see the size.", modifier = Modifier.align(Alignment.Start),
                fontSize = 13.sp, color = palette.textSecondary)
            Spacer(Modifier.height(4.dp))
            Slider(
                value = textSizeSp.toFloat(),
                onValueChange = { onTextSizeChanged(it.roundToInt()) },
                valueRange = AppTextSize.sliderRange,
                steps = AppTextSize.SLIDER_STEPS,
                modifier = Modifier.fillMaxWidth().testTag("onboarding_text_size_slider")
                    .semantics { contentDescription = "Text size, ${AppTextSize.label(textSizeSp)}" },
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Small", fontSize = 12.sp, color = palette.textSecondary)
                Text(AppTextSize.label(textSizeSp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.primary)
                Text("Large", fontSize = 12.sp, color = palette.textSecondary)
            }
            Spacer(Modifier.height(12.dp))
        }
        // Decoration never gates navigation: Continue and Skip remain usable while it animates.
        // The logo belongs to the top of the page: it moves up with the content instead of
        // staying pinned over the feature cards.
        Box(Modifier.align(Alignment.TopCenter).offset(y = startY + (20.dp - startY) * rise)
            .offset { androidx.compose.ui.unit.IntOffset(0, -scroll.value) }
            .size(96.dp).scale(1.65f - 0.65f * rise).testTag("first_run_pixel_logo"),
            contentAlignment = Alignment.Center) {
            val logoColor = com.example.ui.theme.LocalHiPalette.current.primary
            Canvas(Modifier.size(96.dp)) {
                val targets = listOf(
                    0.27f to 0.20f, 0.27f to 0.32f, 0.27f to 0.44f, 0.27f to 0.56f, 0.27f to 0.68f, 0.27f to 0.80f,
                    0.38f to 0.26f, 0.49f to 0.32f, 0.60f to 0.38f, 0.71f to 0.45f, 0.78f to 0.50f,
                    0.38f to 0.74f, 0.49f to 0.68f, 0.60f to 0.62f, 0.71f to 0.55f,
                    0.14f to 0.28f, 0.10f to 0.42f, 0.16f to 0.56f, 0.09f to 0.69f, 0.21f to 0.82f,
                )
                targets.forEachIndexed { i, (x, y) ->
                    val sx = ((i * 47 + 13) % 101) / 100f
                    val sy = ((i * 71 + 29) % 101) / 100f
                    drawRect(color = logoColor.copy(alpha = (1f - rise).coerceIn(0f, 1f)),
                        topLeft = androidx.compose.ui.geometry.Offset(size.width * (sx + (x - sx) * gather), size.height * (sy + (y - sy) * gather)),
                        size = androidx.compose.ui.geometry.Size(size.width * 0.055f, size.height * 0.055f))
                }
            }
            Image(painter = com.example.ui.components.rememberHiPlayerLogoPainter(),
                contentDescription = "HiOne logo", contentScale = ContentScale.Fit,
                colorFilter = com.example.ui.components.HiOneLogoTint(),
                modifier = Modifier.size(70.dp).alpha(((gather - 0.60f) / 0.40f).coerceIn(0f, 1f)))
        }
        OnboardingActions(
            onHeightChanged = { footerHeight = it }, primaryLabel = "Continue", onPrimary = onContinue,
            accent = com.example.ui.theme.LocalHiPalette.current.primary,
            secondaryLabel = "Skip setup", onSecondary = onSkip, primaryTag = "welcome_continue_button",
            secondaryTag = "welcome_skip_button", step = 0,
        )
    }
}

/** The new brightness boost gets its own card above the feature grid. */
@Composable
private fun BrightnessHighlight(modifier: Modifier = Modifier) {
    val palette = com.example.ui.theme.LocalHiPalette.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(palette.primary.copy(alpha = 0.22f), palette.secondary.copy(alpha = 0.10f))))
            .border(1.dp, palette.primary.copy(alpha = 0.35f), shape)
            .semantics(mergeDescendants = true) {}
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(palette.primary.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Default.BrightnessHigh, contentDescription = null, tint = palette.primary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Up to 200% brightness", fontWeight = FontWeight.Bold, color = palette.textPrimary, fontSize = 16.sp,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Text("NEW", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = com.example.ui.theme.contrastContentColor(palette.primary, palette.surface),
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(palette.primary)
                        .padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Text("Video too dark? In the player, swipe up on the left side past 100%, up to 200%, to brighten dark scenes.",
                color = palette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

private class WelcomeFeatureItem(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val title: String,
    val description: String,
)

@Composable
private fun WelcomeFeature(item: WelcomeFeatureItem, modifier: Modifier = Modifier) {
    val palette = com.example.ui.theme.LocalHiPalette.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(palette.surfaceElevated)
            .border(1.dp, palette.surfaceBorder.copy(alpha = 0.5f), shape)
            .semantics(mergeDescendants = true) {}
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(palette.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(item.icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(22.dp))
        }
        Text(item.title, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, fontSize = 15.sp)
        Text(item.description, color = palette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun PermissionsSetupView(
    selectedTheme: AppThemeMode,
    onComplete: () -> Unit,
    onSkip: () -> Unit = onComplete,
) {
    val context = LocalContext.current

    var requesting by remember { mutableStateOf(false) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }

    val permissionsToRequest = remember {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.READ_MEDIA_VIDEO)
            list.add(Manifest.permission.READ_MEDIA_AUDIO)
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            list.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        list.toTypedArray()
    }

    // Full storage access ("All files access", Android 11+) is a separate switch in Android
    // Settings; it can't be granted from a dialog. Returning from Settings finishes setup either way.
    val needsAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        requesting = false
        onComplete()
    }
    fun requestAllFilesThenFinish() {
        if (!needsAllFiles || com.example.filemanager.StoragePermission.isGranted()) {
            requesting = false
            onComplete()
            return
        }
        val pageForHiOne = com.example.filemanager.StoragePermission.buildRequestIntent(context)
        try {
            allFilesLauncher.launch(pageForHiOne)
        } catch (_: android.content.ActivityNotFoundException) {
            // Some phones only have the list of all apps.
            try {
                allFilesLauncher.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (error: Exception) {
                requesting = false
                permissionMessage = com.example.ui.feedback.UserFacingErrors.report("all_files_prompt", error,
                    "Couldn't open storage settings. You can allow full storage access later in your phone's settings.")
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Declining does not block entry; access can be allowed later from the library.
        requestAllFilesThenFinish()
    }

    val accentColor = com.example.ui.theme.getPaletteForTheme(selectedTheme, androidx.compose.foundation.isSystemInDarkTheme()).primary

    var footerHeight by remember { mutableStateOf(180.dp) }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp)
                .padding(bottom = footerHeight + 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Allow access",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = com.example.ui.theme.LocalHiPalette.current.textPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = if (needsAllFiles) "For the best experience, allow full storage access so HiOne can find all your videos and music. You can choose Not now and allow it later."
                    else "Allow media access to scan your library and notifications for playback controls. You can choose Not now and allow it later.",
                fontSize = 14.sp,
                color = com.example.ui.theme.LocalHiPalette.current.textSecondary,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )

            Spacer(modifier = Modifier.height(18.dp))

            if (needsAllFiles) {
                PermissionCard(
                    icon = Icons.Default.Folder,
                    title = "Full storage access",
                    description = "Find every video and song, play downloads, open ZIP, RAR and 7z archives, and use the Recycle Bin. " +
                        "Android opens a settings page: turn on \u201cAllow access to manage all files\u201d, then go back.",
                    accentColor = accentColor
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
            PermissionCard(
                icon = Icons.Default.Tv,
                title = "Media access",
                description = "Scan and play 4K video and audio from your device.",
                accentColor = accentColor
            )

            Spacer(modifier = Modifier.height(10.dp))

            PermissionCard(
                icon = Icons.Default.Notifications,
                title = "Playback Notifications",
                description = "Background playback controls and status notifications.",
                accentColor = accentColor
            )
        }

        }
        OnboardingActions(
            onHeightChanged = { footerHeight = it },
            primaryLabel = if (requesting) "Opening permissions…" else "Allow access",
            onPrimary = {
                val hasAll = permissionsToRequest.all {
                    androidx.core.content.ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
                }
                if (hasAll) { requesting = true; permissionMessage = null; requestAllFilesThenFinish() } else {
                    requesting = true
                    permissionMessage = null
                    try { launcher.launch(permissionsToRequest) }
                    catch (error: Exception) {
                        requesting = false
                        permissionMessage = com.example.ui.feedback.UserFacingErrors.report("permission_prompt", error,
                            "Couldn't open permissions. Try again, or choose Not now and allow access later in Settings.")
                    }
                }
            },
            accent = accentColor, primaryEnabled = !requesting,
            secondaryLabel = "Not now", onSecondary = onSkip, secondaryEnabled = !requesting,
            primaryTag = "grant_permissions_button", message = permissionMessage, step = 1,
        )
    }
}

@Composable
private fun PermissionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    accentColor: Color
) {
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = com.example.ui.theme.LocalHiPalette.current.surfaceElevated),
        border = androidx.compose.foundation.BorderStroke(1.dp, com.example.ui.theme.LocalHiPalette.current.surfaceBorder),
        elevation = CardDefaults.cardElevation(0.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp)).hiContainerBorder(RoundedCornerShape(8.dp))
                    .background(accentColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = com.example.ui.theme.LocalHiPalette.current.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    fontSize = 14.sp,
                    color = com.example.ui.theme.LocalHiPalette.current.textSecondary,
                    lineHeight = 20.sp
                )
            }
        }
    }
}

/** Shared bottom anchor and 48dp minimum actions; labels may grow for accessibility. */
@Composable
private fun BoxScope.OnboardingActions(
    primaryLabel: String,
    onPrimary: () -> Unit,
    accent: Color,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    primaryTag: String,
    secondaryTag: String = "onboarding_secondary_button",
    primaryEnabled: Boolean = true,
    secondaryEnabled: Boolean = true,
    contentColor: Color? = null,
    message: String? = null,
    onHeightChanged: (Dp) -> Unit = {},
    step: Int? = null,
) {
    val density = LocalDensity.current
    Column(
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .onSizeChanged { with(density) { onHeightChanged(it.height.toDp()) } }
            .background(com.example.ui.theme.LocalHiPalette.current.background).padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        step?.let { current ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                contentDescription = "Step ${current + 1} of $SETUP_STEPS"
            }, horizontalArrangement = Arrangement.Center) {
                repeat(SETUP_STEPS) { i ->
                    Box(Modifier.padding(horizontal = 4.dp).height(6.dp).width(if (i == current) 22.dp else 6.dp)
                        .clip(CircleShape).background(if (i == current) accent else
                            com.example.ui.theme.LocalHiPalette.current.textSecondary.copy(alpha = 0.35f)))
                }
            }
        }
        message?.let { Text(it, color = com.example.ui.theme.LocalHiPalette.current.textSecondary, fontSize = 14.sp) }
        TextButton(onClick = onSecondary, enabled = secondaryEnabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(secondaryTag)) {
            Text(secondaryLabel, color = com.example.ui.theme.LocalHiPalette.current.primary, fontSize = 14.sp)
        }
        Button(onClick = onPrimary, enabled = primaryEnabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(primaryTag),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = contentColor ?: com.example.ui.theme.contrastContentColor(accent, com.example.ui.theme.LocalHiPalette.current.surface))) {
            Text(primaryLabel, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
