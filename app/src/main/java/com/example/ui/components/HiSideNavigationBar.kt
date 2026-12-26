package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalColourfulStyle
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.contrastContentColor
import com.example.ui.theme.hiBarColors
import kotlin.math.abs

private val LEAD = 20.dp // room for the dip above the first tab
private val TRAIL = 8.dp
private val ICON_TOP = 2.dp
private val LABEL_HOP = 12.dp // how far the chosen tab's name moves down, clear of the dip

/**
 * [HiBottomNavigationBar] turned to stand on its end, for a phone held sideways, where a bar along
 * the bottom would take a quarter of the height: the same shape, with the same circle resting in
 * the same dip, on the side of the content.
 */
@Composable
fun HiSideNavigationBar(
    currentTab: NavTab,
    onTabSelected: (NavTab) -> Unit,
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
    val scroll = rememberScrollState()
    val tops = remember { mutableStateListOf<Float>().apply { repeat(HI_TABS.size) { add(0f) } } }

    val target = tabIndex(currentTab)
    LaunchedEffect(target, slide) {
        slide.animateTo(target.toFloat(), spring(dampingRatio = 0.68f, stiffness = 320f))
    }

    Column(
        modifier = modifier.fillMaxHeight().padding(end = 6.dp, top = 6.dp, bottom = 8.dp)
            .testTag("hi_side_navigation_bar")
            .padding(start = BAR_RISE)
            .width(IntrinsicSize.Max)
            .drawBehind {
                val rtl = layoutDirection == LayoutDirection.Rtl
                val position = slide.value
                val dip = DIP_RADIUS.toPx()
                val curve = DIP_CURVE.toPx()
                val drop = CIRCLE_DROP.toPx()
                val iconSize = ICON_SIZE.toPx()
                val halfDip = TabBarGeometry.halfDip(dip, curve, drop)
                fun middle(at: Float) =
                    (LEAD + ICON_TOP).toPx() + TabBarGeometry.along(tops, at) + iconSize / 2f - scroll.value
                val y = TabBarGeometry.keepInside(middle(position), halfDip + 4.dp.toPx(), size.height)
                val x = if (rtl) size.width - drop else drop
                // The bottom bar's shape with x and y changed over, so its top edge faces the content.
                path.dippedBar(Size(size.height, size.width), y, halfDip, dip, curve, drop, BAR_CORNER.toPx())
                withTransform({
                    if (rtl) scale(-1f, 1f, center)
                    rotate(90f, Offset.Zero)
                    scale(1f, -1f, Offset.Zero)
                }) {
                    drawPath(path, Brush.horizontalGradient(barColors, startX = 0f, endX = size.height))
                    if (edge != null) drawPath(path, edge, style = Stroke(0.75.dp.toPx()))
                }

                // The circle stretches a little along the way it is moving.
                val speed = (abs(slide.velocity) / 14f).coerceAtMost(1f)
                scale(1f - 0.16f * speed, 1f + 0.22f * speed, pivot = Offset(x, y)) {
                    drawCircle(circleColor, CIRCLE_RADIUS.toPx(), Offset(x, y))
                }
                // Large text can make the tabs taller than the bar, and then they scroll inside it.
                clipRect(left = -BAR_RISE.toPx(), right = size.width + BAR_RISE.toPx()) {
                    icons.forEachIndexed { index, painter ->
                        val held = TabBarGeometry.hold(position, index)
                        val homeX = size.width / 2f
                        val homeY = middle(index.toFloat())
                        translate(homeX + (x - homeX) * held - iconSize / 2f, homeY + (y - homeY) * held - iconSize / 2f) {
                            with(painter) {
                                draw(Size(iconSize, iconSize), colorFilter = ColorFilter.tint(lerp(restingIcon, circleIcon, held)))
                            }
                        }
                    }
                }
            }
            .selectableGroup()
            .verticalScroll(scroll)
            .padding(top = LEAD, bottom = TRAIL),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HI_TABS.forEachIndexed { index, spec ->
            val selected = spec.tab == currentTab
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(min = 62.dp)
                    .onPlaced { tops[index] = it.positionInParent().y }
                    .selectable(
                        selected = selected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = false, radius = 32.dp),
                        role = Role.Tab,
                        onClick = { onTabSelected(spec.tab) },
                    )
                    .padding(start = 6.dp, end = 6.dp, top = ICON_TOP, bottom = LABEL_HOP + 3.dp)
                    .testTag(spec.tag),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The icon is drawn with the bar, because it moves into the circle.
                Spacer(Modifier.size(ICON_SIZE + 2.dp))
                Text(
                    spec.label,
                    modifier = Modifier.graphicsLayer {
                        translationY = LABEL_HOP.toPx() * TabBarGeometry.hold(slide.value, index)
                    },
                    color = if (selected) palette.textPrimary else palette.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
