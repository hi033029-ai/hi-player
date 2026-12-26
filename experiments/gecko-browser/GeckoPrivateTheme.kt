package com.example.browser.gecko

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.ui.components.HideFromScreenshots
import com.example.ui.theme.HiPaletteScope
import com.example.ui.theme.HiThemePalette
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.PrivateBrowsingPalette

/**
 * Private tabs use a pure-black browser theme (home, toolbar, menu, tabs and
 * dialogs) so it is obvious at a glance that browsing is private. Web pages
 * themselves are not recoloured. [content] stays at one call site so tab and
 * menu state survive switching between regular and private tabs.
 */
@Composable
internal fun GeckoPrivateTheme(privateTab: Boolean, content: @Composable () -> Unit) {
    val appPalette = LocalAppPalette.current ?: LocalHiPalette.current
    if (privateTab) {
        GeckoPrivateSystemBars()
        HideFromScreenshots()
    }
    CompositionLocalProvider(LocalAppPalette provides appPalette) {
        HiPaletteScope(if (privateTab) PrivateBrowsingPalette else appPalette, content)
    }
}

/**
 * The app's own palette inside [GeckoPrivateTheme]. Page appearance (light/dark
 * web content) follows this, so opening a private tab does not flip every page.
 */
internal val LocalAppPalette = staticCompositionLocalOf<HiThemePalette?> { null }

/** Light status/navigation icons over the black private chrome; restored on leaving. */
@Composable
private fun GeckoPrivateSystemBars() {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity, view) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        val lightStatus = controller.isAppearanceLightStatusBars
        val lightNavigation = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            controller.isAppearanceLightStatusBars = lightStatus
            controller.isAppearanceLightNavigationBars = lightNavigation
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
