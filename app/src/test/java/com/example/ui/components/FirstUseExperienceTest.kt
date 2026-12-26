package com.example.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.HiPlayerTheme
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstUseExperienceTest {
    @get:Rule val compose = createComposeRule()
    @Before fun clearTips() {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("first_use_tips", Context.MODE_PRIVATE).edit().clear().commit()
    }
    private fun screenshot(name: String) {
        val directory = System.getProperty("hi.player.qa.dir") ?: return
        val file = java.io.File(directory, "$name.png").apply { parentFile?.mkdirs() }
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        onView(isRoot()).captureRoboImage(file.absolutePath)
    }
    @Test fun systemThemeTracksConfigurationChangesWithoutReselecting() {
        val dark = mutableStateOf(true)
        compose.setContent {
            val configuration = android.content.res.Configuration(androidx.compose.ui.platform.LocalConfiguration.current).apply {
                uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (dark.value) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO
            }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides configuration) {
                HiPlayerTheme(themeMode = com.example.data.AppThemeMode.SYSTEM) {
                    androidx.compose.material3.Text(if (com.example.ui.theme.LocalHiPalette.current.isDark) "Dark appearance" else "Light appearance")
                }
            }
        }
        compose.onNodeWithText("Dark appearance").assertIsDisplayed()
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithText("Light appearance").assertIsDisplayed()
    }
    @Test fun themePickerContainsNoDuplicateMonochromeChoices() {
        compose.setContent { HiPlayerTheme {
            HorizontalThemeSelector(com.example.data.AppThemeMode.SYSTEM, {})
        } }
        compose.onNodeWithTag("theme_card_SYSTEM").assertExists()
        compose.onNodeWithTag("theme_card_CYAN_NEON_DARK").assertDoesNotExist()
        compose.onNodeWithTag("theme_card_WARM_SUNSET_LIGHT").assertDoesNotExist()
    }
    @Test fun simpleOffersSystemAndOneDarkThemeColourfulOffersAll() {
        val colourful = mutableStateOf(false)
        compose.setContent { HiPlayerTheme(colourful = colourful.value) {
            HorizontalThemeSelector(com.example.data.AppThemeMode.SYSTEM, {})
        } }
        compose.onNodeWithTag("theme_card_CRIMSON_NOIR").assertExists()
        compose.onNodeWithTag("theme_card_BLACK_GOLD").assertDoesNotExist()
        compose.runOnIdle { colourful.value = true }
        compose.onNodeWithTag("theme_card_BLACK_GOLD").assertExists()
    }
    @Test fun premiumFeaturesCarryALockUntilPremiumIsBought() {
        compose.setContent { HiPlayerTheme { PremiumMark() } }
        compose.onNodeWithTag("premium_mark").assertIsDisplayed()
    }
    @Test fun permissionRecoveryOnlyOpensSettingsWhenTapped() {
        var calls = 0
        compose.setContent { HiPlayerTheme { Box(Modifier.size(360.dp, 640.dp)) {
            LibraryPermissionPanel(audio = false, onOpenSettings = { calls++ })
        } } }
        assertEquals(0, calls)
        compose.onNodeWithTag("library_allow_access").assertIsDisplayed()
        screenshot("permission-recovery")
        compose.onNodeWithTag("library_allow_access").performClick()
        assertEquals(1, calls)
    }
    @Test fun scanFeedbackDisappearsImmediatelyAfterCompletion() {
        val status = mutableStateOf(LibraryScanStatus.SCANNING)
        compose.setContent { HiPlayerTheme { Box(Modifier.size(360.dp, 640.dp)) {
            LibraryScanFeedback(status.value, 12, audio = true, centered = true)
        } } }
        compose.onNodeWithTag("library_scan_circle").assertExists()
        compose.onNodeWithText("Scan complete · 12 audio tracks available").assertDoesNotExist()
        screenshot("scanning")
        compose.runOnIdle { status.value = LibraryScanStatus.COMPLETE }
        compose.onNodeWithTag("library_scan_circle").assertDoesNotExist()
        compose.onNodeWithText("Scan complete · 12 audio tracks available").assertDoesNotExist()
        screenshot("scan-complete-hidden")
    }
    @Test fun visualPlayerGuidePointsToHdrWithPresetHint() {
        val state = FirstUseTipState(ApplicationProvider.getApplicationContext(), "visual_test")
        compose.setContent { HiPlayerTheme { Box(Modifier.size(360.dp, 640.dp)) {
            PlayerGestureCoach(state, androidx.compose.ui.geometry.Rect(100f, 400f, 148f, 448f), null, null,
                androidx.compose.ui.geometry.Offset.Zero)
        } } }
        compose.onNodeWithContentDescription("Double-tap the right side to skip forward, or the left side to go back").assertExists()
        screenshot("visual-player-guide-double-tap")
        repeat(2) { compose.onNodeWithText("Next").performClick() }
        compose.onNodeWithText("Long press to see presets").assertIsDisplayed()
        compose.onNodeWithContentDescription("HDR: long press to see presets").assertExists()
        screenshot("visual-player-guide-hdr")
        compose.onNodeWithText("Done").performClick()
        assertFalse(state.visible)
    }
    @Test
    @Config(sdk = [34], qualifiers = "w640dp-h360dp-land")
    fun playerGuideActionsRemainVisibleInLandscape() {
        val state = FirstUseTipState(ApplicationProvider.getApplicationContext(), "visual_landscape_test")
        compose.setContent { HiPlayerTheme {
            PlayerGestureCoach(state, null, null, null, androidx.compose.ui.geometry.Offset.Zero)
        } }
        compose.onNodeWithText("Next").assertIsDisplayed()
        compose.onNodeWithText("Skip").assertIsDisplayed()
        screenshot("visual-player-guide-landscape")
    }
    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-night")
    fun welcomeRespectsSystemDarkAppearance() {
        compose.setContent { HiPlayerTheme { SplashScreen(true, { _, _ -> }) } }
        compose.onNodeWithTag("welcome_continue_button").assertIsDisplayed()
        screenshot("welcome-system-dark")
    }
    @Test fun visualPlayerGuideCanBeSkipped() {
        val state = FirstUseTipState(ApplicationProvider.getApplicationContext(), "visual_skip_test")
        compose.setContent { HiPlayerTheme {
            PlayerGestureCoach(state, null, null, null, androidx.compose.ui.geometry.Offset.Zero)
        } }
        compose.onNodeWithText("Skip").performClick()
        compose.onNodeWithTag("player_gesture_coach").assertDoesNotExist()
        assertFalse(state.visible)
    }
    @Test fun librarySwipeGuideUsesHandAndSkip() {
        val state = FirstUseTipState(ApplicationProvider.getApplicationContext(), "library_swipe_test")
        compose.setContent { HiPlayerTheme { Box(Modifier.size(360.dp, 640.dp)) {
            LibrarySwipeCoach(state, "Swipe left or right to move between Folders, Videos and Favorites")
        } } }
        compose.onNodeWithContentDescription("Swipe left or right to move between Folders, Videos and Favorites").assertExists()
        screenshot("library-swipe-guide")
        compose.onNodeWithText("Skip").performClick()
        compose.onNodeWithTag("library_swipe_coach").assertDoesNotExist()
        assertFalse(state.visible)
    }
    @Test fun contextualTipIsDismissibleAndRemembered() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val state = FirstUseTipState(context, "test_player")
        compose.setContent { HiPlayerTheme { FirstUseTip(state, "Video controls", "Double-tap left or right to seek.") } }
        compose.onNodeWithText("Got it").performClick()
        compose.onNodeWithTag("first_use_tip").assertDoesNotExist()
        assertFalse(FirstUseTipState(context, "test_player").visible)
    }
    @Test fun hdrHelpOnlyAppearsWhenCustomisationIsOpened() {
        val opened = mutableStateOf(false)
        compose.setContent { HiPlayerTheme { Box(Modifier.size(360.dp, 640.dp)) {
            com.example.ui.HdrPresetMenu(visible = opened.value, selected = com.example.player.ColorPresets.CUSTOM,
                onSelect = {}, customizing = true)
        } } }
        compose.onNodeWithText("Adjust only what you choose").assertDoesNotExist()
        compose.runOnIdle { opened.value = true }
        compose.onNodeWithText("Adjust only what you choose").assertIsDisplayed()
        screenshot("hdr-customisation-help")
        compose.onNodeWithText("Got it").performClick()
        compose.onNodeWithText("Whole picture").assertIsDisplayed()
    }
    @Test fun hdrCustomizerDoneAppliesTheCurrentCustomValuesOnce() {
        val draft = com.example.player.ColorPresets.CUSTOM.copy(
            brightness = 1.18f,
            saturation = 1.35f,
            vibrance = 1.12f,
            sharpness = 0.2f,
        )
        var applied: com.example.player.ColorPreset? = null
        var closeCount = 0
        compose.setContent { HiPlayerTheme { Box(Modifier.size(360.dp, 640.dp)) {
            com.example.ui.HdrPresetMenu(
                visible = true,
                selected = com.example.player.ColorPresets.CUSTOM,
                customPreset = draft,
                customizing = true,
                onSelect = {},
                onApplyCustomPreset = { applied = it },
                onClose = { closeCount++ },
            )
        } } }
        compose.onNodeWithText("Done").performClick()
        compose.runOnIdle {
            assertEquals(draft, applied)
            assertEquals(1, closeCount)
        }
    }
    @Test @Config(qualifiers = "w800dp-h360dp")
    fun hdrPresetPanelKeepsNamesAndSelectionVisibleInLandscape() {
        val selected = mutableStateOf(com.example.player.ColorPresets.HDR_DISABLED)
        compose.setContent { HiPlayerTheme {
            Box(Modifier.size(800.dp, 360.dp)) {
                com.example.ui.HdrPresetMenu(
                    visible = true,
                    selected = selected.value,
                    onSelect = { selected.value = it },
                )
            }
        } }
        compose.onNodeWithText("Picture mode").assertIsDisplayed()
        compose.onNodeWithText("Original").assertIsDisplayed()
        compose.onNodeWithText("Vivid").assertIsDisplayed().performClick()
        compose.onNodeWithTag("hdr_preset_hdr_vivid").assertIsSelected()
        compose.onNodeWithText("Vivid selected · tap another mode to preview").assertIsDisplayed()
    }
    @Test fun skippingPermissionsFinishesSetupWithoutAnotherSetupPage() {
        var finished = 0
        compose.setContent { HiPlayerTheme { SplashScreen(true, { _, _ -> finished++ }) } }
        compose.onNodeWithTag("welcome_continue_button").performClick()
        compose.onNodeWithText("archives", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Not now").performClick()
        assertEquals(1, finished)
        compose.onNodeWithTag("onboarding_text_size_slider").assertDoesNotExist()
    }
    @Test fun firstRunAnimationDoesNotBlockWelcomeActions() {
        compose.mainClock.autoAdvance = false
        var skipped = 0
        compose.setContent { HiPlayerTheme { SplashScreen(true, { _, _ -> }, onSkip = { skipped++ }) } }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithTag("first_run_pixel_logo").assertExists()
        compose.onNodeWithTag("welcome_skip_button").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, skipped) }
        compose.mainClock.autoAdvance = true
    }
    @Test fun welcomeSkipEntersAppWithoutRequestingPermissions() {
        var skipped = 0
        compose.setContent { HiPlayerTheme { SplashScreen(true, { _, _ -> }, onSkip = { skipped++ }) } }
        compose.onNodeWithTag("welcome_skip_button").assertIsDisplayed()
        screenshot("welcome")
        compose.onNodeWithText("Subtitles").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Archives").assertDoesNotExist()
        compose.onNodeWithText("Gestures").assertDoesNotExist()
        screenshot("welcome-features")
        compose.onNodeWithTag("welcome_skip_button").performClick()
        assertEquals(1, skipped)
    }
}
