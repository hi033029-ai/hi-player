package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R

/**
 * The HiOne mark alone (a folder with a play symbol), with no background square. Draw it
 * with [HiOneLogoTint] so it takes the current theme's colour.
 */
@Composable
fun rememberHiPlayerLogoPainter(): Painter = painterResource(R.drawable.hi_one_logo_glyph)

/** The theme's accent colour for the logo; the page behind it shows through the play cut-out. */
@Composable
fun HiOneLogoTint(): ColorFilter = ColorFilter.tint(com.example.ui.theme.LocalHiPalette.current.primary)

/** The logo for headers, onboarding and HiBrowser: the mark in the theme's colour, no frame. */
@Composable
fun HiPlayerLogoBadge(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    shape: Shape = RoundedCornerShape(percent = 38),
    backgroundColor: Color = Color.Transparent,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(backgroundColor),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = rememberHiPlayerLogoPainter(),
            contentDescription = "HiOne Logo",
            contentScale = ContentScale.Fit,
            colorFilter = HiOneLogoTint(),
            modifier = Modifier.size(size * 0.86f),
        )
    }
}
