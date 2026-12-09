package com.example.ui.components

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Gestures the first-use guides demonstrate with an animated hand instead of written steps. */
enum class HandGesture(internal val cycleMs: Int, internal val stillPhase: Float) {
    /** Swipe left, then right: changes library tabs. */
    SWIPE_SIDEWAYS(2600, 0.30f),
    /** Double-tap the right side, then the left: seeks forward and back. */
    DOUBLE_TAP_SIDES(3200, 0.20f),
    /** Swipe up on the left (brightness), then on the right (volume). */
    SWIPE_UP_DOWN(3200, 0.30f),
    /** Touch and hold a single control. */
    TAP_AND_HOLD(2200, 0.55f),
}

/** False when the person turned animations off in Android; the demo then shows one still frame. */
@Composable
fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }.getOrDefault(true)
    }
}

private fun segment(t: Float, start: Float, end: Float) = ((t - start) / (end - start)).coerceIn(0f, 1f)
private fun ease(x: Float) = FastOutSlowInEasing.transform(x)

/** Where the TouchApp icon's fingertip sits inside the icon, as a fraction of its size. */
private const val TIP_X = 0.48f
private const val TIP_Y = 0.27f

/**
 * A looping hand that performs [gesture]. Purely visual: it never consumes touches, so the
 * person can try the real gesture underneath. [description] is read by screen readers.
 */
@Composable
fun GestureHandDemo(
    gesture: HandGesture,
    description: String,
    modifier: Modifier = Modifier,
    accent: Color = Color(0xFF35D4DD),
    handColor: Color = Color.White,
) {
    val animate = rememberAnimationsEnabled()
    val transition = rememberInfiniteTransition(label = "gesture_hand")
    val cycle by transition.animateFloat(0f, 1f,
        infiniteRepeatable(tween(gesture.cycleMs, easing = LinearEasing)), label = "gesture_cycle")
    val t = if (animate) cycle else gesture.stillPhase
    val density = LocalDensity.current
    BoxWithConstraints(modifier.semantics { contentDescription = description }) {
        val fallback = with(density) { 240.dp.toPx() }
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else fallback
        val h = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else fallback * 0.6f

        var tip = Offset(w / 2, h / 2)
        var pressed = false
        var handAlpha = 1f
        val ripples = ArrayList<Pair<Offset, Float>>(2)
        var trail: Pair<Offset, Offset>? = null
        var trailAlpha = 0f
        var hold = -1f
        var badge: ImageVector? = null
        var badgeAt = Offset.Zero
        var badgeAlpha = 0f
        var level: Triple<Float, Float, Float>? = null // x, progress, alpha
        var chevrons = false

        when (gesture) {
            HandGesture.SWIPE_SIDEWAYS -> {
                chevrons = true
                val left = Offset(w * 0.27f, h * 0.55f)
                val right = Offset(w * 0.73f, h * 0.55f)
                when {
                    t < 0.08f -> { tip = right; handAlpha = segment(t, 0f, 0.08f) }
                    t < 0.44f -> {
                        tip = lerp(right, left, ease(segment(t, 0.08f, 0.44f))); pressed = true
                        trail = right to tip; trailAlpha = 1f
                    }
                    t < 0.56f -> { tip = left; trail = right to left; trailAlpha = 1f - segment(t, 0.44f, 0.56f) }
                    t < 0.92f -> {
                        tip = lerp(left, right, ease(segment(t, 0.56f, 0.92f))); pressed = true
                        trail = left to tip; trailAlpha = 1f
                    }
                    else -> {
                        tip = right; trail = left to right; trailAlpha = 1f - segment(t, 0.92f, 1f)
                        handAlpha = 1f - segment(t, 0.96f, 1f)
                    }
                }
            }
            HandGesture.DOUBLE_TAP_SIDES -> {
                val rightSide = t < 0.5f
                val local = if (rightSide) t / 0.5f else (t - 0.5f) / 0.5f
                tip = Offset(w * if (rightSide) 0.74f else 0.26f, h * 0.6f)
                handAlpha = segment(local, 0f, 0.06f) * (1f - segment(local, 0.88f, 1f))
                pressed = local in 0.10f..0.17f || local in 0.26f..0.33f
                for (start in floatArrayOf(0.10f, 0.26f)) {
                    if (local >= start && local < start + 0.32f) ripples += tip to segment(local, start, start + 0.32f)
                }
                badge = if (rightSide) Icons.Default.FastForward else Icons.Default.FastRewind
                badgeAt = Offset(tip.x, h * 0.2f)
                badgeAlpha = segment(local, 0.30f, 0.40f) * (1f - segment(local, 0.74f, 0.88f))
            }
            HandGesture.SWIPE_UP_DOWN -> {
                val leftSide = t < 0.5f
                val local = if (leftSide) t / 0.5f else (t - 0.5f) / 0.5f
                val x = w * if (leftSide) 0.3f else 0.7f
                val bottom = Offset(x, h * 0.78f)
                val top = Offset(x, h * 0.36f)
                val travel = ease(segment(local, 0.10f, 0.52f))
                tip = lerp(bottom, top, travel)
                pressed = local in 0.10f..0.52f
                handAlpha = segment(local, 0f, 0.08f) * (1f - segment(local, 0.86f, 1f))
                trail = bottom to tip
                trailAlpha = if (local < 0.52f) 1f else 1f - segment(local, 0.52f, 0.66f)
                badge = if (leftSide) Icons.Default.BrightnessMedium else Icons.Default.VolumeUp
                val barX = x + w * if (leftSide) 0.2f else -0.2f
                badgeAt = Offset(barX, h * 0.16f)
                badgeAlpha = segment(local, 0.06f, 0.14f) * (1f - segment(local, 0.80f, 0.94f))
                level = Triple(barX, 0.25f + 0.65f * travel, badgeAlpha)
            }
            HandGesture.TAP_AND_HOLD -> {
                handAlpha = segment(t, 0f, 0.08f) * (1f - segment(t, 0.90f, 1f))
                pressed = t in 0.12f..0.70f
                hold = if (t in 0.12f..0.70f) segment(t, 0.12f, 0.60f) else -1f
                if (t in 0.60f..0.88f) ripples += tip to segment(t, 0.60f, 0.88f)
            }
        }

        val stroke = with(density) { 3.dp.toPx() }
        Canvas(Modifier.fillMaxSize()) {
            trail?.let { (from, to) ->
                if (trailAlpha > 0f) drawLine(accent.copy(alpha = 0.55f * trailAlpha), from, to,
                    strokeWidth = 8.dp.toPx(), cap = StrokeCap.Round)
            }
            level?.let { (x, progress, alpha) ->
                if (alpha > 0f) {
                    val barTop = h * 0.30f
                    val barHeight = h * 0.52f
                    val barWidth = 6.dp.toPx()
                    drawRoundRect(Color.White.copy(alpha = 0.28f * alpha), Offset(x - barWidth / 2, barTop),
                        Size(barWidth, barHeight), CornerRadius(barWidth))
                    drawRoundRect(accent.copy(alpha = alpha), Offset(x - barWidth / 2, barTop + barHeight * (1f - progress)),
                        Size(barWidth, barHeight * progress), CornerRadius(barWidth))
                }
            }
            ripples.forEach { (center, p) ->
                drawCircle(accent.copy(alpha = 0.75f * (1f - p)), radius = 10.dp.toPx() + 30.dp.toPx() * p,
                    center = center, style = Stroke(stroke))
            }
            if (hold >= 0f) {
                val r = 24.dp.toPx()
                val topLeft = Offset(tip.x - r, tip.y - r)
                drawCircle(Color.White.copy(alpha = 0.25f), r, tip, style = Stroke(stroke))
                drawArc(accent, -90f, 360f * hold, useCenter = false, topLeft = topLeft,
                    size = Size(r * 2, r * 2), style = Stroke(stroke, cap = StrokeCap.Round))
            }
            if (pressed) drawCircle(accent.copy(alpha = 0.35f * handAlpha), 12.dp.toPx(), tip)
        }
        if (chevrons) {
            Icon(Icons.Default.ChevronLeft, null, tint = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.CenterStart).size(36.dp))
            Icon(Icons.Default.ChevronRight, null, tint = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.CenterEnd).size(36.dp))
        }
        badge?.let { icon ->
            val badgeSize = 34.dp
            val half = with(density) { (badgeSize / 2).toPx() }
            Box(Modifier.offset { IntOffset((badgeAt.x - half).roundToInt(), (badgeAt.y - half).roundToInt()) }
                .size(badgeSize).graphicsLayer { alpha = badgeAlpha }
                .background(Color.Black.copy(alpha = 0.35f), androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        val handSize = 56.dp
        val handPx = with(density) { handSize.toPx() }
        Icon(Icons.Default.TouchApp, null, tint = handColor,
            modifier = Modifier
                .offset { IntOffset((tip.x - handPx * TIP_X).roundToInt(), (tip.y - handPx * TIP_Y).roundToInt()) }
                .size(handSize)
                .graphicsLayer {
                    alpha = handAlpha
                    val s = if (pressed) 0.88f else 1f
                    scaleX = s; scaleY = s
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(TIP_X, TIP_Y)
                })
    }
}

/**
 * First-use library guide: a hand swipes across the list to show that swiping changes tabs
 * (for example Folders ↔ Videos). It doesn't block the list, so the person can swipe for
 * real; the caller dismisses it when the page changes. Skip always ends it.
 */
@Composable
fun LibrarySwipeCoach(state: FirstUseTipState, description: String, modifier: Modifier = Modifier) {
    if (!state.visible) return
    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).testTag("library_swipe_coach")) {
        GestureHandDemo(
            HandGesture.SWIPE_SIDEWAYS, description,
            Modifier.align(Alignment.Center).fillMaxWidth(0.86f).widthIn(max = 380.dp).height(170.dp),
        )
        TextButton(onClick = state::dismiss,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)
                .heightIn(min = 48.dp).testTag("library_swipe_coach_skip")) {
            Text("Skip", color = Color.White, fontSize = 16.sp)
        }
    }
}
