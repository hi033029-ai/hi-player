package com.example.notifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.example.R
import java.io.ByteArrayOutputStream

/**
 * Artwork for background-play notifications when a video or web page has none.
 * Android 13+ colors its media player card from the artwork, so drawing it in the
 * app theme is what makes that card follow the theme.
 */
object MediaArtwork {
    private const val SIZE = 384
    @Volatile private var cached: Pair<NotificationTheme.Colors, Bitmap>? = null
    @Volatile private var cachedPng: Pair<NotificationTheme.Colors, ByteArray>? = null

    fun bitmap(context: Context): Bitmap {
        val colors = NotificationTheme.load(context)
        cached?.takeIf { it.first == colors }?.let { return it.second }
        return draw(context, colors).also { cached = colors to it }
    }

    fun png(context: Context): ByteArray {
        val colors = NotificationTheme.load(context)
        cachedPng?.takeIf { it.first == colors }?.let { return it.second }
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap(context).compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        cachedPng = colors to bytes
        return bytes
    }

    private fun draw(context: Context, colors: NotificationTheme.Colors): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = SIZE.toFloat()
        canvas.drawColor(colors.surface)
        // Soft accent glow behind the mark.
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s / 2f, s / 2f, s * 0.48f,
                intArrayOf((colors.accent and 0x00FFFFFF) or (0x55 shl 24), colors.accent and 0x00FFFFFF),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(s / 2f, s / 2f, s * 0.48f, glow)
        val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.accent }
        canvas.drawCircle(s / 2f, s / 2f, s * 0.27f, circle)
        ContextCompat.getDrawable(context, R.drawable.hi_player_notification)?.mutate()?.let { mark ->
            val wrapped = DrawableCompat.wrap(mark)
            DrawableCompat.setTint(wrapped, colors.onAccent)
            val half = (s * 0.17f).toInt()
            val c = (s / 2f).toInt()
            wrapped.setBounds(c - half, c - half, c + half, c + half)
            wrapped.draw(canvas)
        }
        return bitmap
    }
}
