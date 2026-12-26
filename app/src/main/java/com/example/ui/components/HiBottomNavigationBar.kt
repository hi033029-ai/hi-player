package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalColourfulStyle
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.contrastContentColor
import com.example.ui.theme.hiBarColors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

internal data class TabSpec(
    val tab: NavTab,
    val label: String,
    val icon: ImageVector,
    val tag: String,
)

internal val HI_TABS = listOf(
    TabSpec(NavTab.VIDEOS, "Home", Icons.Default.Home, "nav_item_home"),
    TabSpec(NavTab.MUSIC, "Music", Icons.Default.MusicNote, "nav_item_music"),
    TabSpec(NavTab.BROWSER, "Browser", Icons.Default.Language, "nav_item_browser"),
    TabSpec(NavTab.SETTINGS, "Settings", Icons.Default.Settings, "nav_item_settings"),
)

// Shared with the bar down the side, so the two always look alike.
internal val BAR_RISE = 18.dp // room above the bar for the circle
internal val BAR_CORNER = 22.dp
internal val CIRCLE_RADIUS = 22.dp
internal val CIRCLE_DROP = 4.dp // the circle's middle, below the bar's top edge
internal val DIP_RADIUS = 27.dp
internal val DIP_CURVE = 10.dp
internal val ICON_SIZE = 24.dp
private val BAR_SIDE = 10.dp
private val ICON_MIDDLE = 23.dp

/** Where the circle is, counted in tabs. Shared by the app's bar and the browser's, so it slides on from one to the other. */
@Composable
fun rememberTabSlide(currentTab: NavTab): Animatable<Float, AnimationVector1D> =
    remember { Animatable(tabIndex(currentTab).toFloat()) }

internal fun tabIndex(tab: NavTab): Int = HI_TABS.indexOfFirst { it.tab == tab }.coerceAtLeast(0)

/** Positions inside the bar, in the bar's own units. */
internal object TabBarGeometry {
    /** The middle of the tab at [position]; a position between two tabs is between their middles. */
    fun middle(position: Float, count: Int, width: Float, side: Float, rtl: Boolean): Float {
        val x = side + (width - 2f * side) / count * (position + 0.5f)
        return if (rtl) width - x else x
    }

    /** Half the dip's width where it meets the bar's edge. */
    fun halfDip(dip: Float, curve: Float, drop: Float): Float =
        sqrt((dip + curve) * (dip + curve) - (curve - drop) * (curve - drop))

    /** Keeps the whole dip inside a bar of [width]; [reach] is half the dip's width. */
    fun keepInside(x: Float, reach: Float, width: Float): Float =
        if (width <= 2f * reach) width / 2f else x.coerceIn(reach, width - reach)

    /** The place [position] tabs along [places], in between two of them when it is not a whole number. */
    fun along(places: List<Float>, position: Float): Float {
        val at = position.coerceIn(0f, places.lastIndex.toFloat())
        val from = at.toInt()
        val to = (from + 1).coerceAtMost(places.lastIndex)
        return places[from] + (places[to] - places[from]) * (at - from)
    }

    /** 1 when the circle is on the tab, 0 when it is clear of it, smooth in between. */
    fun hold(position: Float, index: Int): Float {
        val near = (1f - abs(position - index) * 1.6f).coerceIn(0f, 1f)
        return near * near * (3f - 2f * near)
    }
}

/**
 * The selected tab sits in a circle that rests in a dip in the bar. Choosing another tab
 * slides the circle and the dip there together, and each icon hops into the circle as it passes.
 */
@Composable
fun HiBottomNavigationBar(
    currentTab: NavTab,
    onTabSelected: (NavTab) -> Unit,
    onOpenHubSheet: () -> Unit,
    modifier: Modifier = Modifier,
    slide: Animatable<Float, AnimationVector1D> = rememberTabSlide(currentTab),
) {
    val palette = LocalHiPalette.current
    val barColors = hiBarColors()
    // The plain bar has a quiet edge; the Colourful one is already set off by its colours.
    val edge = if (LocalColourfulStyle.current == null) palette.surfaceBorder else null
    val circleColor = palette.primary
    val circleIcon = contrastContentColor(palette.primary, palette.surface)
    val restingIcon = palette.textSecondary
    val icons = HI_TABS.map { rememberVectorPainter(it.icon) }
    val path = remember { Path() }

    val target = tabIndex(currentTab)
    LaunchedEffect(target, slide) {
        // Follows the phone's animation setting: with animations off the circle is simply there.
        slide.animateTo(target.toFloat(), spring(dampingRatio = 0.68f, stiffness = 320f))
    }

    Row(
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            .testTag("hi_bottom_navigation_bar")
            .padding(top = BAR_RISE)
            .drawBehind {
                val rtl = layoutDirection == LayoutDirection.Rtl
                val position = slide.value
                val dip = DIP_RADIUS.toPx()
                val curve = DIP_CURVE.toPx()
                val drop = CIRCLE_DROP.toPx()
                val halfDip = TabBarGeometry.halfDip(dip, curve, drop)
                val x = TabBarGeometry.keepInside(
                    TabBarGeometry.middle(position, HI_TABS.size, size.width, BAR_SIDE.toPx(), rtl),
                    halfDip + 4.dp.toPx(), size.width)
                path.dippedBar(size, x, halfDip, dip, curve, drop, BAR_CORNER.toPx())
                drawPath(path, Brush.horizontalGradient(barColors))
                if (edge != null) drawPath(path, edge, style = Stroke(0.75.dp.toPx()))

                // The circle stretches a little along the way it is moving.
                val speed = (abs(slide.velocity) / 14f).coerceAtMost(1f)
                scale(1f + 0.22f * speed, 1f - 0.16f * speed, pivot = Offset(x, drop)) {
                    drawCircle(circleColor, CIRCLE_RADIUS.toPx(), Offset(x, drop))
                }
                val iconSize = ICON_SIZE.toPx()
                val iconMiddle = ICON_MIDDLE.toPx()
                icons.forEachIndexed { index, painter ->
                    val held = TabBarGeometry.hold(position, index)
                    val home = TabBarGeometry.middle(index.toFloat(), HI_TABS.size, size.width, BAR_SIDE.toPx(), rtl)
                    translate(home + (x - home) * held - iconSize / 2f, iconMiddle + (drop - iconMiddle) * held - iconSize / 2f) {
                        with(painter) {
                            draw(Size(iconSize, iconSize), colorFilter = ColorFilter.tint(lerp(restingIcon, circleIcon, held)))
                        }
                    }
                }
            }
            .selectableGroup()
            .padding(horizontal = BAR_SIDE),
        verticalAlignment = Alignment.Top,
    ) {
        HI_TABS.forEach { spec ->
            val selected = spec.tab == currentTab
            Column(
                modifier = Modifier.weight(1f).heightIn(min = 64.dp)
                    .selectable(
                        selected = selected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = false, radius = 32.dp),
                        role = Role.Tab,
                        onClick = { onTabSelected(spec.tab) },
                    )
                    .padding(start = 2.dp, end = 2.dp, top = ICON_MIDDLE - ICON_SIZE / 2, bottom = 8.dp)
                    .testTag(spec.tag),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The icon is drawn with the bar, because it moves into the circle.
                Spacer(Modifier.size(ICON_SIZE + 5.dp))
                Text(
                    spec.label,
                    color = if (selected) palette.textPrimary else palette.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A rounded bar with a round dip at [x] in its top edge, joined to the edge by two small curves. */
internal fun Path.dippedBar(size: Size, x: Float, halfDip: Float, dip: Float, curve: Float, drop: Float, corner: Float) {
    fun arc(middleX: Float, middleY: Float, radius: Float, start: Float, sweep: Float) =
        arcTo(Rect(Offset(middleX, middleY), radius), start, sweep, forceMoveTo = false)
    val tilt = Math.toDegrees(atan2(drop - curve, halfDip).toDouble()).toFloat()
    val left = x - halfDip
    val right = x + halfDip
    val topLeft = corner.coerceAtMost(left.coerceAtLeast(0f))
    val topRight = corner.coerceAtMost((size.width - right).coerceAtLeast(0f))
    reset()
    moveTo(topLeft, 0f)
    lineTo(left, 0f)
    arc(left, curve, curve, -90f, 90f + tilt)
    arc(x, drop, dip, 180f + tilt, -(180f + 2f * tilt))
    arc(right, curve, curve, 180f - tilt, 90f + tilt)
    lineTo(size.width - topRight, 0f)
    arc(size.width - topRight, topRight, topRight, -90f, 90f)
    lineTo(size.width, size.height - corner)
    arc(size.width - corner, size.height - corner, corner, 0f, 90f)
    lineTo(corner, size.height)
    arc(corner, size.height - corner, corner, 90f, 90f)
    lineTo(0f, topLeft)
    arc(topLeft, topLeft, topLeft, 180f, 90f)
    close()
}
