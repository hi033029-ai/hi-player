package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val CoachAccent = Color(0xFF35D4DD)
private val CoachCard = Color(0xF21B252D)

private sealed interface CoachStep {
    /** A hand demonstrates a gesture on a small screen drawing; no written instructions. */
    data class Gesture(val gesture: HandGesture, val description: String) : CoachStep
    /** A hand touches and holds a real control; the card says "Long press to see presets". */
    data class Hold(val target: Rect, val control: String) : CoachStep
}

/**
 * Player-only, skippable first-use guide. The instructions sit in one card in the middle of
 * the screen, with Skip and Next. Gestures are shown by an animated hand. For the controls
 * with presets (HDR, Screen size, Equalizer) the real button is spotlighted, the hand holds
 * it, and the card above says "Long press to see presets". Steps whose button isn't on screen
 * are left out. [modifier] should fill the player so measured button bounds line up.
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
        local(hdrBounds)?.let { add(CoachStep.Hold(it, "HDR")) }
        local(aspectBounds)?.let { add(CoachStep.Hold(it, "Screen size")) }
        local(equalizerBounds)?.let { add(CoachStep.Hold(it, "Equalizer")) }
    }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val stepIndex = index.coerceIn(0, steps.lastIndex)
    val step = steps[stepIndex]
    val last = stepIndex == steps.lastIndex
    val density = LocalDensity.current

    BoxWithConstraints(modifier.fillMaxSize()
        // The guide covers the player: taps here must not seek, toggle playback or hide controls.
        .pointerInput(Unit) { detectTapGestures {} }
        .testTag("player_gesture_coach")) {
        val hold = step as? CoachStep.Hold
        // Dim everything; a Hold step leaves a lit window around its real button.
        Canvas(Modifier.fillMaxSize()) {
            val scrim = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
                hold?.target?.let { t ->
                    val gap = 6.dp.toPx()
                    addRoundRect(RoundRect(t.left - gap, t.top - gap, t.right + gap, t.bottom + gap, CornerRadius(14.dp.toPx())))
                }
            }
            drawPath(scrim, Color.Black.copy(alpha = 0.68f))
            hold?.target?.let { t ->
                val gap = 6.dp.toPx()
                drawRoundRect(CoachAccent, Offset(t.left - gap, t.top - gap), Size(t.width + gap * 2, t.height + gap * 2),
                    CornerRadius(14.dp.toPx()), style = Stroke(2.5.dp.toPx()))
            }
        }
        if (hold != null) {
            val demo = 120.dp
            val half = with(density) { (demo / 2).toPx() }
            GestureHandDemo(HandGesture.TAP_AND_HOLD, "${hold.control}: long press to see presets",
                Modifier.offset { IntOffset((hold.target.center.x - half).roundToInt(), (hold.target.center.y - half).roundToInt()) }
                    .size(demo))
        }

        // The card is centred on the screen. For a Hold step it is centred in the space above
        // the highlighted button so it never covers it.
        val spaceAbove = hold?.let { with(density) { it.target.top.toDp() } - 20.dp }
        val cardArea = if (spaceAbove != null && spaceAbove >= 150.dp) Modifier.fillMaxWidth().height(spaceAbove)
            else Modifier.fillMaxSize()
        Box(cardArea.systemBarsPadding().padding(16.dp), contentAlignment = Alignment.Center) {
            Surface(color = CoachCard, shape = RoundedCornerShape(20.dp),
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    AnimatedContent(targetState = stepIndex, transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "coach_step") { shown ->
                        when (val current = steps.getOrNull(shown) ?: step) {
                            is CoachStep.Gesture -> GestureStage(current)
                            is CoachStep.Hold -> Column(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(current.control, color = CoachAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("Long press to see presets", color = Color.White, fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            steps.indices.forEach { i ->
                                Box(Modifier.size(if (i == stepIndex) 9.dp else 7.dp).background(
                                    if (i == stepIndex) CoachAccent else Color.White.copy(alpha = 0.4f), CircleShape))
                            }
                        }
                        TextButton(onClick = state::dismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("player_coach_skip")) {
                            Text("Skip", color = Color.White, fontSize = 15.sp)
                        }
                        Spacer(Modifier.width(4.dp))
                        Button(onClick = { if (last) state.dismiss() else index = stepIndex + 1 },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("player_coach_next"),
                            colors = ButtonDefaults.buttonColors(containerColor = CoachAccent, contentColor = Color(0xFF00363A))) {
                            Text(if (last) "Done" else "Next", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

/** A small drawing of the screen, split into left and right halves, with the hand on it. */
@Composable
private fun GestureStage(step: CoachStep.Gesture) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().height(150.dp).border(1.dp, Color.White.copy(alpha = 0.22f), shape)
        .background(Color.Black.copy(alpha = 0.25f), shape)) {
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width / 2
            drawLine(Color.White.copy(alpha = 0.14f), Offset(x, 12.dp.toPx()), Offset(x, size.height - 12.dp.toPx()),
                strokeWidth = 1.dp.toPx())
        }
        GestureHandDemo(step.gesture, step.description,
            Modifier.fillMaxSize().semantics { liveRegion = LiveRegionMode.Polite })
    }
}
