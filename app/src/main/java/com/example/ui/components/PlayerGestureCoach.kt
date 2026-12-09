package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val CoachAccent = Color(0xFF35D4DD)

private sealed interface CoachStep {
    /** A hand demonstrates a gesture on the video; no written instructions. */
    data class Gesture(val gesture: HandGesture, val description: String) : CoachStep
    /** A hand touches and holds a real control, with the one line "Long press to see presets". */
    data class Hold(val target: Rect, val description: String) : CoachStep
}

/**
 * Player-only, skippable first-use guide. Gestures are shown by an animated hand rather than
 * text; the controls with presets (HDR, Resize, Equalizer) get a short "Long press to see
 * presets" label at the real, measured button. Steps whose button isn't on screen are left out.
 */
@Composable
fun PlayerGestureCoach(
    state: FirstUseTipState,
    hdrBounds: Rect?,
    aspectBounds: Rect?,
    equalizerBounds: Rect?,
    rootOrigin: Offset,
    modifier: Modifier = Modifier,
) {
    if (!state.visible) return
    fun local(bounds: Rect?) = bounds?.translate(-rootOrigin.x, -rootOrigin.y)?.takeIf { it.width > 0 && it.height > 0 }
    val steps = buildList<CoachStep> {
        add(CoachStep.Gesture(HandGesture.DOUBLE_TAP_SIDES,
            "Double-tap the right side to skip forward, or the left side to go back"))
        add(CoachStep.Gesture(HandGesture.SWIPE_UP_DOWN,
            "Swipe up or down on the left for brightness, or on the right for volume"))
        local(hdrBounds)?.let { add(CoachStep.Hold(it, "HDR: long press to see presets")) }
        local(aspectBounds)?.let { add(CoachStep.Hold(it, "Screen size: long press to see presets")) }
        local(equalizerBounds)?.let { add(CoachStep.Hold(it, "Equalizer: long press to see presets")) }
    }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val stepIndex = index.coerceIn(0, steps.lastIndex)
    val step = steps[stepIndex]
    val last = stepIndex == steps.lastIndex

    Box(modifier.fillMaxSize()
        // The guide sits over the video: taps here must not seek or toggle playback.
        .pointerInput(Unit) { detectTapGestures {} }
        .testTag("player_gesture_coach")) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)))

        AnimatedContent(targetState = stepIndex,
            // No clipping: the Hold steps draw over the player controls below this overlay.
            transitionSpec = { (fadeIn() togetherWith fadeOut()).using(SizeTransform(clip = false)) },
            label = "coach_step", modifier = Modifier.fillMaxSize()) { shown ->
            when (val current = steps.getOrNull(shown) ?: step) {
                is CoachStep.Gesture -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GestureHandDemo(current.gesture, current.description,
                        Modifier.fillMaxWidth(0.9f).widthIn(max = 560.dp).height(220.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite })
                }
                is CoachStep.Hold -> HoldOnControl(current)
            }
        }

        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                steps.indices.forEach { i ->
                    Box(Modifier.size(if (i == stepIndex) 9.dp else 7.dp).background(
                        if (i == stepIndex) CoachAccent else Color.White.copy(alpha = 0.45f), CircleShape))
                }
            }
            TextButton(onClick = state::dismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("player_coach_skip")) {
                Text("Skip", color = Color.White, fontSize = 15.sp)
            }
            Button(onClick = { if (last) state.dismiss() else index = stepIndex + 1 },
                modifier = Modifier.heightIn(min = 48.dp).testTag("player_coach_next"),
                colors = ButtonDefaults.buttonColors(containerColor = CoachAccent, contentColor = Color(0xFF00363A))) {
                Text(if (last) "Done" else "Next", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun HoldOnControl(step: CoachStep.Hold) {
    val target = step.target
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val gap = 4.dp.toPx()
            drawRoundRect(CoachAccent, Offset(target.left - gap, target.top - gap),
                androidx.compose.ui.geometry.Size(target.width + gap * 2, target.height + gap * 2),
                CornerRadius(12.dp.toPx()), style = Stroke(2.5.dp.toPx()))
        }
        // The hand's fingertip rests on the control's centre and holds it.
        val demo = 120.dp
        val half = with(density) { (demo / 2).toPx() }
        GestureHandDemo(HandGesture.TAP_AND_HOLD, step.description,
            Modifier.offset { androidx.compose.ui.unit.IntOffset(
                (target.center.x - half).roundToInt(), (target.center.y - half).roundToInt()) }
                .size(demo))
        // One short line above the control. It may be placed past the scrim's lower edge
        // because the controls themselves are below it; keep it on screen horizontally.
        Surface(color = Color(0xF21B252D), shape = RoundedCornerShape(12.dp),
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val margin = 12.dp.roundToPx()
                val x = (target.center.x - placeable.width / 2f).roundToInt()
                    .coerceIn(margin, (constraints.maxWidth - placeable.width - margin).coerceAtLeast(margin))
                val y = (target.top - 36.dp.toPx() - placeable.height).roundToInt().coerceAtLeast(margin)
                layout(placeable.width, placeable.height) { placeable.place(x, y) }
            }.widthIn(max = 260.dp)) {
            Text("Long press to see presets", color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}
