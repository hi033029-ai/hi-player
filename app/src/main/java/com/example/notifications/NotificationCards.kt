package com.example.notifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.example.R

/**
 * HiOne notification card: a themed badge (progress ring or state icon), title,
 * detail line and a themed progress bar. Ongoing foreground notifications are
 * colorized with the app theme's surface color; other notifications keep the
 * system background and only the badge and bar use the theme accent.
 */
object NotificationCards {
    enum class State { ACTIVE, PAUSED, DONE, FAILED }

    data class Card(
        val title: String,
        val detail: String,
        /** 0..100, or null when the total is unknown. */
        val percent: Int?,
        val state: State,
        /** Optional second line in the expanded card, e.g. the queue. */
        val extra: String? = null,
        /** Short transfer speed, e.g. "3.4 MB/s", drawn inside the badge under the percent. */
        val speed: String? = null,
        /** One row per file in the expanded card when several download at once. */
        val items: List<Item> = emptyList(),
    )

    /** A single file shown as its own row inside the expanded card. */
    data class Item(
        val name: String,
        val detail: String,
        /** 0..100, or null when the total is unknown. */
        val percent: Int?,
        val speed: String? = null,
        val state: State = State.ACTIVE,
    )

    /**
     * Applies the card to [builder]. [colorized] must only be true for a
     * foreground-service notification: Android draws the theme background there.
     */
    fun apply(context: Context, builder: NotificationCompat.Builder, card: Card, colorized: Boolean) {
        val colors = NotificationTheme.load(context)
        builder.setColor(if (colorized) colors.surface else colors.accent)
            .setColorized(colorized)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(views(context, R.layout.notification_card_small, card, colors, colorized, small = true))
            .setCustomBigContentView(views(context, R.layout.notification_card_big, card, colors, colorized, small = false))
    }

    /** Platform-builder variant for services that use android.app.Notification.Builder. */
    fun apply(context: Context, builder: android.app.Notification.Builder, card: Card, colorized: Boolean) {
        val colors = NotificationTheme.load(context)
        builder.setColor(if (colorized) colors.surface else colors.accent)
        if (Build.VERSION.SDK_INT >= 26) builder.setColorized(colorized)
        builder.setStyle(android.app.Notification.DecoratedCustomViewStyle())
            .setCustomContentView(views(context, R.layout.notification_card_small, card, colors, colorized, small = true))
            .setCustomBigContentView(views(context, R.layout.notification_card_big, card, colors, colorized, small = false))
    }

    private fun views(context: Context, layout: Int, card: Card, colors: NotificationTheme.Colors,
                      colorized: Boolean, small: Boolean): RemoteViews {
        val density = context.resources.displayMetrics.density
        val views = RemoteViews(context.packageName, layout)
        views.setTextViewText(R.id.card_title, card.title)
        views.setTextViewText(R.id.card_detail, card.detail)
        if (colorized) {
            // Theme background: use the theme's own text colors.
            views.setTextColor(R.id.card_title, colors.text)
            views.setTextColor(R.id.card_detail, colors.textSecondary)
        }
        val badgeSize = ((if (small) 40 else 56) * density).toInt().coerceAtLeast(24)
        views.setImageViewBitmap(R.id.card_badge, badge(colors, card, badgeSize))
        val barWidth = (context.resources.displayMetrics.widthPixels * 0.72f).toInt().coerceIn(200, 1600)
        val barHeight = ((if (small) 4 else 6) * density).toInt().coerceAtLeast(3)
        val systemDark = (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val showRows = !small && card.items.isNotEmpty()
        // A failed card shows where it stopped when that's known; an unknown point gets no
        // striped bar, which would look like a download still running. With per-file rows,
        // each row has its own bar and the card-wide one is hidden.
        if (showRows || card.state == State.DONE || (card.state == State.FAILED && card.percent == null)) {
            views.setViewVisibility(R.id.card_progress, View.GONE)
        } else {
            views.setViewVisibility(R.id.card_progress, View.VISIBLE)
            views.setImageViewBitmap(R.id.card_progress, bar(colors, card, barWidth, barHeight, colorized, systemDark))
        }
        if (!small) {
            views.removeAllViews(R.id.card_items)
            if (showRows) {
                // The rows carry each file's own name, speed and progress; the summary
                // header row would only repeat them.
                views.setViewVisibility(R.id.card_header, View.GONE)
                views.setViewVisibility(R.id.card_items, View.VISIBLE)
                val rowBadge = (44 * density).toInt().coerceAtLeast(24)
                val rowBarWidth = (context.resources.displayMetrics.widthPixels * 0.6f).toInt().coerceIn(160, 1400)
                val rowBarHeight = (4 * density).toInt().coerceAtLeast(3)
                card.items.forEach { item ->
                    val itemCard = Card(item.name, item.detail, item.percent, item.state, speed = item.speed)
                    val row = RemoteViews(context.packageName, R.layout.notification_card_row)
                    row.setTextViewText(R.id.row_title, item.name)
                    row.setTextViewText(R.id.row_detail, item.detail)
                    if (colorized) {
                        row.setTextColor(R.id.row_title, colors.text)
                        row.setTextColor(R.id.row_detail, colors.textSecondary)
                    }
                    row.setImageViewBitmap(R.id.row_badge, badge(colors, itemCard, rowBadge))
                    row.setImageViewBitmap(R.id.row_progress, bar(colors, itemCard, rowBarWidth, rowBarHeight, colorized, systemDark))
                    views.addView(R.id.card_items, row)
                }
            } else {
                views.setViewVisibility(R.id.card_header, View.VISIBLE)
                views.setViewVisibility(R.id.card_items, View.GONE)
            }
            val extra = card.extra
            if (extra.isNullOrBlank()) views.setViewVisibility(R.id.card_extra, View.GONE)
            else {
                views.setViewVisibility(R.id.card_extra, View.VISIBLE)
                views.setTextViewText(R.id.card_extra, extra)
                if (colorized) views.setTextColor(R.id.card_extra, colors.textSecondary)
            }
        }
        return views
    }

    /**
     * Rounded tile in the theme accent with the percent (and the speed under it when
     * known), or an icon for the state.
     */
    private fun badge(colors: NotificationTheme.Colors, card: Card, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val s = size.toFloat()
        paint.color = colors.accent
        canvas.drawRoundRect(RectF(0f, 0f, s, s), s * 0.28f, s * 0.28f, paint)
        val ink = colors.onAccent
        val percent = card.percent
        val speed = card.speed?.takeIf { it.isNotBlank() && card.state == State.ACTIVE }
        when {
            card.state == State.ACTIVE && speed != null -> {
                // Ring (progress when known) with the percent or a small arrow on top and
                // the speed under it, both inside the ring.
                val stroke = s * 0.06f
                val inset = s * 0.08f
                val ring = RectF(inset, inset, s - inset, s - inset)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = withAlpha(ink, 0.28f)
                canvas.drawOval(ring, paint)
                if (percent != null) {
                    paint.color = ink
                    canvas.drawArc(ring, -90f, 360f * percent.coerceIn(0, 100) / 100f, false, paint)
                }
                paint.style = Paint.Style.FILL
                paint.color = ink
                paint.textAlign = Paint.Align.CENTER
                paint.isFakeBoldText = true
                val inner = s - 2f * (inset + stroke) - s * 0.06f
                if (percent != null) {
                    paint.textSize = s * 0.22f
                    fitText(paint, "$percent%", inner)
                    canvas.drawText("$percent%", s / 2f, s * 0.49f, paint)
                } else {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.06f
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeJoin = Paint.Join.ROUND
                    canvas.drawLine(s / 2f, s * 0.27f, s / 2f, s * 0.45f, paint)
                    canvas.drawPath(Path().apply {
                        moveTo(s * 0.42f, s * 0.38f); lineTo(s / 2f, s * 0.46f); lineTo(s * 0.58f, s * 0.38f)
                    }, paint)
                    paint.style = Paint.Style.FILL
                }
                paint.isFakeBoldText = false
                paint.textSize = s * 0.15f
                fitText(paint, speed, inner)
                canvas.drawText(speed, s / 2f, s * 0.66f, paint)
            }
            card.state == State.ACTIVE && percent != null -> {
                // Ring track + arc, percent in the middle.
                val stroke = s * 0.075f
                val inset = s * 0.16f
                val ring = RectF(inset, inset, s - inset, s - inset)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = withAlpha(ink, 0.28f)
                canvas.drawOval(ring, paint)
                paint.color = ink
                canvas.drawArc(ring, -90f, 360f * percent.coerceIn(0, 100) / 100f, false, paint)
                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.CENTER
                paint.isFakeBoldText = true
                paint.textSize = s * (if (percent >= 100) 0.2f else 0.24f)
                val y = s / 2f - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText("$percent%", s / 2f, y, paint)
            }
            card.state == State.ACTIVE -> drawArrow(canvas, s, ink, paint)
            card.state == State.PAUSED -> {
                paint.style = Paint.Style.FILL
                paint.color = ink
                val w = s * 0.11f
                val h = s * 0.36f
                val top = (s - h) / 2f
                canvas.drawRoundRect(RectF(s * 0.36f, top, s * 0.36f + w, top + h), w / 2f, w / 2f, paint)
                canvas.drawRoundRect(RectF(s * 0.53f, top, s * 0.53f + w, top + h), w / 2f, w / 2f, paint)
            }
            card.state == State.DONE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = s * 0.085f
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = ink
                val path = Path().apply {
                    moveTo(s * 0.30f, s * 0.52f); lineTo(s * 0.45f, s * 0.66f); lineTo(s * 0.71f, s * 0.38f)
                }
                canvas.drawPath(path, paint)
            }
            else -> {
                paint.style = Paint.Style.FILL
                paint.color = ink
                paint.textAlign = Paint.Align.CENTER
                paint.isFakeBoldText = true
                paint.textSize = s * 0.46f
                val y = s / 2f - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText("!", s / 2f, y, paint)
            }
        }
        return bitmap
    }

    /** Shrinks [paint]'s text size until [text] fits in [width]. */
    private fun fitText(paint: Paint, text: String, width: Float) {
        while (paint.textSize > 6f && paint.measureText(text) > width) paint.textSize *= 0.92f
    }

    private fun drawArrow(canvas: Canvas, s: Float, ink: Int, paint: Paint) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s * 0.085f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = ink
        canvas.drawLine(s / 2f, s * 0.27f, s / 2f, s * 0.64f, paint)
        val head = Path().apply { moveTo(s * 0.34f, s * 0.50f); lineTo(s / 2f, s * 0.66f); lineTo(s * 0.66f, s * 0.50f) }
        canvas.drawPath(head, paint)
        canvas.drawLine(s * 0.30f, s * 0.76f, s * 0.70f, s * 0.76f, paint)
    }

    /**
     * Rounded progress bar. An unknown total is drawn as an even striped bar, so it
     * never suggests a percentage that isn't known.
     */
    private fun bar(colors: NotificationTheme.Colors, card: Card, width: Int, height: Int,
                    colorized: Boolean, systemDark: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = h / 2f
        // On the system background the track follows the system's light/dark mode.
        val trackBase = if (colorized) colors.text else if (systemDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        paint.color = withAlpha(trackBase, 0.16f)
        canvas.drawRoundRect(RectF(0f, 0f, w, h), radius, radius, paint)
        val fill = if (card.state == State.PAUSED || card.state == State.FAILED) withAlpha(colors.accent, 0.55f) else colors.accent
        paint.color = fill
        val percent = card.percent
        if (percent != null) {
            val end = (w * percent.coerceIn(0, 100) / 100f).coerceAtLeast(if (percent > 0) h else 0f)
            if (end > 0f) canvas.drawRoundRect(RectF(0f, 0f, end, h), radius, radius, paint)
        } else {
            paint.color = withAlpha(fill, 0.55f)
            val stripe = h * 3f
            var x = 0f
            while (x < w) {
                canvas.drawRoundRect(RectF(x, 0f, (x + stripe).coerceAtMost(w), h), radius, radius, paint)
                x += stripe * 2f
            }
        }
        return bitmap
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)
}
