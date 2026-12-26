package com.example.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlin.math.roundToInt

/** True when the window is wide but too short for bars above and below the content, as on a phone held sideways. */
@Composable
fun isSidewaysPhone(): Boolean = LocalConfiguration.current.let { isSideways(it.screenWidthDp, it.screenHeightDp) }

/** Tablets and unfolded phones have the height for the usual bars either way up. */
internal fun isSideways(widthDp: Int, heightDp: Int): Boolean = heightDp in 1 until 480 && widthDp > heightDp

/** Where the bars of a [HidingBars] are. */
@Stable
class HidingBarsState {
    /** How much of the bars is hidden, in pixels. */
    var hidden by mutableFloatStateOf(0f)
        private set
    internal val moved by derivedStateOf { hidden > 0f }
    internal var height = 0

    private var hides = false
    private var moves = 0
    private var movedByFinger = false
    private var release: Velocity? = null

    internal fun use(hides: Boolean) {
        this.hides = hides
        if (!hides && hidden != 0f) hidden = 0f
    }

    internal fun fingerDown() {
        movedByFinger = false
        release = null
    }

    internal fun fingerUp(velocity: Velocity?) {
        if (movedByFinger) release = velocity
    }

    /** Brings the bars back, for when something in them has changed. */
    suspend fun show() {
        if (hidden > 0f) moveTo(0f)
    }

    private suspend fun moveTo(target: Float) {
        val started = ++moves
        // A finger that takes over leaves the rest of this move without effect.
        animate(hidden.coerceAtMost(height.toFloat()), target, animationSpec = tween(160)) { value, _ ->
            if (moves == started) hidden = value
        }
    }

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!hides || available.y == 0f) return Offset.Zero
            moves++
            val before = hidden.coerceAtMost(height.toFloat())
            val after = (before - available.y).coerceIn(0f, height.toFloat())
            if (after == before) return Offset.Zero
            hidden = after
            movedByFinger = true
            return Offset(0f, before - after)
        }

        /**
         * The list travels with the finger while the bars slide, and measures the finger's speed
         * against itself, so a quick flick would look like no speed at all and stop dead. The
         * speed is measured here too, where nothing moves; the difference goes back to the list.
         */
        override suspend fun onPreFling(available: Velocity): Velocity {
            val actual = release ?: return Velocity.Zero
            release = null
            return Velocity(0f, available.y - actual.y)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            // Never rest half hidden.
            val full = height.toFloat()
            if (hides && hidden > 0f && hidden < full) moveTo(if (hidden > full / 2) full else 0f)
            return Velocity.Zero
        }
    }
}

/**
 * [bars] above [content]. When [hides], the bars slide away as the content scrolls down and come
 * back as soon as it scrolls up, so the content can have the whole window.
 *
 * Both cases are one layout, so turning the phone keeps the content where it was.
 */
@Composable
fun HidingBars(
    bars: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    state: HidingBarsState = remember { HidingBarsState() },
    hides: Boolean = isSidewaysPhone(),
    content: @Composable () -> Unit,
) {
    SideEffect { state.use(hides) }
    Layout(
        content = {
            Column { bars() }
            // Content with nothing to scroll, such as an empty list, still moves the bars.
            Box(Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical, enabled = hides),
                propagateMinConstraints = true) { content() }
        },
        modifier = modifier.clipToBounds().nestedScroll(state.connection).pointerInput(state, hides) {
            if (!hides) return@pointerInput
            val fastest = Velocity(viewConfiguration.maximumFlingVelocity, viewConfiguration.maximumFlingVelocity)
            val tracker = VelocityTracker()
            awaitEachGesture {
                // Only watches: every touch still belongs to the content.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                state.fingerDown()
                tracker.resetTracking()
                tracker.addPointerInputChange(down)
                var oneFinger = true
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.size > 1) oneFinger = false
                    event.changes.firstOrNull { it.id == down.id }?.let { tracker.addPointerInputChange(it) }
                } while (event.changes.any { it.pressed })
                state.fingerUp(if (oneFinger) tracker.calculateVelocity(fastest) else null)
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // Large text can make the bars taller than a sideways window; sliding still shows all of them.
        val top = measurables[0].measure(Constraints(minWidth = width, maxWidth = width,
            maxHeight = if (hides) Constraints.Infinity else height))
        state.height = top.height
        // The content is resized only as the bars start to leave and once they are back, never on the way.
        val room = if (hides && state.moved) height else (height - top.height).coerceAtLeast(0)
        val body = measurables[1].measure(Constraints.fixed(width, room))
        layout(width, height) {
            val gone = if (hides) state.hidden.roundToInt().coerceAtMost(top.height) else 0
            body.place(0, top.height - gone)
            top.place(0, -gone)
        }
    }
}
