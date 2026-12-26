package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalColourfulStyle
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.contrastContentColor
import com.example.ui.theme.hiBarColors
import kotlin.math.abs

private val BAR_SHAPE = RoundedCornerShape(22.dp)
private val SPOT = 44.dp // the circle, and the room each icon has for it
private val SIDE_ICON = 24.dp

/**
 * The same tabs as [HiBottomNavigationBar], down the side for a phone held sideways, where a bar
 * along the bottom would take a quarter of the height. The circle slides between tabs here too.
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
    val edge = if (LocalColourfulStyle.current == null) Modifier.border(0.75.dp, palette.surfaceBorder, BAR_SHAPE) else Modifier
    val circleColor = palette.primary
    val circleIcon = contrastContentColor(palette.primary, palette.surface)
    val restingIcon = palette.textSecondary
    val icons = HI_TABS.map { rememberVectorPainter(it.icon) }
    val tops = remember { mutableStateListOf<Float>().apply { repeat(HI_TABS.size) { add(0f) } } }

    val target = tabIndex(currentTab)
    LaunchedEffect(target, slide) {
        slide.animateTo(target.toFloat(), spring(dampingRatio = 0.68f, stiffness = 320f))
    }

    Column(
        modifier = modifier.fillMaxHeight().padding(start = 8.dp, top = 6.dp, bottom = 8.dp)
            .testTag("hi_side_navigation_bar")
            .width(IntrinsicSize.Max)
            .clip(BAR_SHAPE)
            .background(Brush.verticalGradient(barColors))
            .then(edge)
            // Large text can need more height than the window has.
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
            .drawBehind {
                val spot = SPOT.toPx()
                val iconSize = SIDE_ICON.toPx()
                val middle = Offset(size.width / 2f, TabBarGeometry.along(tops, slide.value) + spot / 2f)
                // The circle stretches a little along the way it is moving.
                val speed = (abs(slide.velocity) / 14f).coerceAtMost(1f)
                scale(1f - 0.16f * speed, 1f + 0.22f * speed, pivot = middle) {
                    drawCircle(circleColor, spot / 2f, middle)
                }
                icons.forEachIndexed { index, painter ->
                    val held = TabBarGeometry.hold(slide.value, index)
                    translate((size.width - iconSize) / 2f, tops[index] + (spot - iconSize) / 2f) {
                        with(painter) {
                            draw(Size(iconSize, iconSize), colorFilter = ColorFilter.tint(lerp(restingIcon, circleIcon, held)))
                        }
                    }
                }
            }
            .selectableGroup(),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HI_TABS.forEachIndexed { index, spec ->
            val selected = spec.tab == currentTab
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(min = 64.dp)
                    .onPlaced { tops[index] = it.positionInParent().y }
                    .selectable(
                        selected = selected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = false, radius = 32.dp),
                        role = Role.Tab,
                        onClick = { onTabSelected(spec.tab) },
                    )
                    .testTag(spec.tag),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The icon is drawn with the bar, because it changes colour as the circle passes.
                Spacer(Modifier.size(SPOT))
                Text(
                    spec.label,
                    modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 3.dp),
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
