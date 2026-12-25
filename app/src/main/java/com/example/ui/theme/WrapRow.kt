package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth

/**
 * Items side by side; the ones that don't fit continue on the next line.
 *
 * Used instead of Compose's FlowRow, which is experimental: its signature changed between
 * library versions, so a build that packs a newer version than it was compiled with crashes
 * as soon as one is shown.
 */
@Composable
internal fun WrapRow(
    spacing: Dp,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val itemLimits = constraints.copy(minWidth = 0, minHeight = 0)
        val lines = mutableListOf<List<Placeable>>()
        var line = mutableListOf<Placeable>()
        var lineWidth = 0
        measurables.forEach { measurable ->
            val item = measurable.measure(itemLimits)
            if (line.isNotEmpty() && lineWidth + gap + item.width > constraints.maxWidth) {
                lines += line
                line = mutableListOf()
                lineWidth = 0
            }
            lineWidth += item.width + if (line.isEmpty()) 0 else gap
            line += item
        }
        if (line.isNotEmpty()) lines += line
        fun widthOf(items: List<Placeable>) = items.sumOf { it.width } + gap * (items.size - 1)
        val width = constraints.constrainWidth(lines.maxOfOrNull(::widthOf) ?: 0)
        val height = constraints.constrainHeight(lines.sumOf { items -> items.maxOf { it.height } })
        layout(width, height) {
            var y = 0
            lines.forEach { items ->
                // placeRelative mirrors for right-to-left languages, so align as left-to-right here.
                var x = alignment.align(widthOf(items), width, LayoutDirection.Ltr)
                items.forEach { item ->
                    item.placeRelative(x, y)
                    x += item.width + gap
                }
                y += items.maxOf { it.height }
            }
        }
    }
}
