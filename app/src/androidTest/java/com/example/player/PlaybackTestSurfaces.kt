package com.example.player

import android.app.Activity
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.core.view.descendants
import androidx.media3.ui.PlayerView

/**
 * Find the currently displayed decoder/output surface, not a hidden or stale view
 * left behind while Compose switches between native and graded rendering.
 */
internal fun Activity.activePlaybackSurface(engine: HiPlayerEngine): SurfaceView? {
    val root = window?.decorView as? ViewGroup ?: return null
    val visibleSurfaces = root.descendants.filterIsInstance<SurfaceView>().filter {
        it.isShown && it.width > 0 && it.height > 0 && it.holder.surface.isValid
    }.toList()
    val playerSurface = root.descendants.filterIsInstance<PlayerView>()
        .firstOrNull()?.videoSurfaceView as? SurfaceView
    val gradedPipeline = !engine.usesVlc.value && engine.pictureGrade.value != null &&
        engine.videoColor.value != null
    return if (gradedPipeline) {
        visibleSurfaces.firstOrNull { it !== playerSurface }
    } else {
        playerSurface?.takeIf { it in visibleSurfaces } ?: visibleSurfaces.firstOrNull()
    }
}
