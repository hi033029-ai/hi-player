package com.example.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hi intro (no text anywhere):
 *
 *  1. A closed hand on cyan.
 *  2. Fingers open one by one and each raises an icon:
 *       thumb  -> video player + 4K HDR (screen, play, HDR sun)
 *       finger -> music player (notes)
 *       finger -> browser (globe, orbit rings, orbiting dots)
 *       finger -> manager (folder + file)
 *       finger -> themes / settings (gear + half-filled theme dial)
 *  3. The icons are absorbed back into the hand.
 *  4. Only the waving hand remains, with a rotating pixel comet orbiting it.
 *  5. Fast exit: quick zoom + fade into the app.
 *
 * Everything is drawn in a 1280x1280 design space and scaled to fit the view.
 *
 * Usage (MainActivity, root is a FrameLayout):
 *
 *   val intro = HiIntroView(this)
 *   root.addView(intro, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
 *   intro.onFinished = { root.removeView(intro) }
 *   intro.post { intro.play() }                       // auto: exits ~1.5s after the pixel orbit appears
 *   // intro.post { intro.play(waitForFinish = true) } // keeps spinning until you call intro.finish()
 *
 * Tap: during the icons it jumps to the pixel orbit; during the orbit it exits.
 * Tip: set windowSplashScreenBackground to #00B8D9 so there's no flash before this starts.
 */
class HiIntroView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onFinished: (() -> Unit)? = null

    private companion object {
        const val INTRO_S = 6.2f        // seconds until the pixel orbit is fully in
        const val HOLD_T = .80f         // timeline point where it waits (orbit spinning)
        const val EXIT_S = .35f         // fast ending
        const val AUTO_HOLD_S = 1.5f    // extra orbit time before auto exit
        const val SKIP_T = .60f         // tap during icons jumps here
        const val BADGE_R = 64f
        const val FAN_R = 345f          // distance of icon badges from the palm
        const val FDUR = .06f           // finger opening length (timeline units)
        const val CELL = 22f            // pixel grid size of the orbit
        const val TRAIL = 16            // pixels in each comet tail

        // Finger base / tip points in design space (x, y pairs), thumb first
        val FB = floatArrayOf(557f, 715f, 594f, 648f, 634f, 645f, 672f, 652f, 712f, 676f)
        val FT = floatArrayOf(513f, 637f, 603f, 507f, 660f, 472f, 706f, 503f, 748f, 568f)
        val ST = floatArrayOf(.06f, .14f, .22f, .30f, .38f)   // when each finger starts opening
        val ANG = floatArrayOf(-64f, -32f, 0f, 32f, 64f)       // badge fan angles (deg)
    }

    private val pi = PI.toFloat()
    private val tau = pi * 2f

    // Clock / state
    private var t = 0f                 // timeline progress 0..1
    private var clock = 0f             // real seconds since play()
    private var running = false
    private var startNs = 0L
    private var released = false
    private var relClock = 0f
    private var reqRel = false
    private var waitForFinish = false
    private var finished = false
    private var lastStarted = 0

    private fun strokePaint(w: Float, color: Int, cap: Paint.Cap = Paint.Cap.ROUND) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = w
            strokeCap = cap
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }

    private val pWhiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pBlackFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val pPixWhite = Paint().apply { color = Color.WHITE }   // no AA: crisp pixels
    private val pPixBlack = Paint().apply { color = Color.BLACK }
    private val pFinger = strokePaint(18f, Color.WHITE)
    private val pConn = strokePaint(8f, Color.WHITE)
    private val pRipple = strokePaint(6f, Color.WHITE)
    private val ink = strokePaint(7f, Color.WHITE)
    private val teeth = strokePaint(9f, Color.WHITE, Paint.Cap.BUTT)
    private val inkBoth = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 4f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val path = Path()
    private val rect = RectF()

    /**
     * Starts the intro. With waitForFinish = false it exits on its own;
     * with true it keeps the hand + pixel orbit spinning until [finish] is called.
     */
    fun play(waitForFinish: Boolean = false) {
        this.waitForFinish = waitForFinish
        released = false
        reqRel = false
        finished = false
        lastStarted = 0
        t = 0f
        clock = 0f
        startNs = System.nanoTime()
        running = true
        invalidate()
    }

    /** Call when your app is ready (used with play(waitForFinish = true)). */
    fun finish() {
        reqRel = true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && running && !released) {
            if (t < SKIP_T) {
                // jump to the moment the icons are gone and the pixel orbit starts
                startNs = System.nanoTime() - ((SKIP_T / HOLD_T * INTRO_S) * 1e9f).toLong()
            } else if (!waitForFinish) {
                reqRel = true
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    // ---- easing helpers ----
    private fun seg(v: Float, from: Float, to: Float) = ((v - from) / (to - from)).coerceIn(0f, 1f)
    private fun dec(x: Float) = 1f - (1f - x).pow(4)
    private fun ov(x: Float, k: Float): Float {
        val y = x - 1f
        return (y * y * ((k + 1f) * y + k) + 1f).coerceAtLeast(0f)
    }

    private fun ext(i: Int) = ov(seg(t, ST[i], ST[i] + FDUR), 1.6f)
    private fun tipX(i: Int) = FB[2 * i] + (FT[2 * i] - FB[2 * i]) * ext(i)
    private fun tipY(i: Int) = FB[2 * i + 1] + (FT[2 * i + 1] - FB[2 * i + 1]) * ext(i)

    private fun advance() {
        clock = (System.nanoTime() - startNs) / 1e9f
        if (!released && (reqRel || (!waitForFinish && clock >= INTRO_S + AUTO_HOLD_S))
        ) {
            released = true
            relClock = clock
        }
        t = if (released) {
            min(1f, HOLD_T + (clock - relClock) / EXIT_S * (1f - HOLD_T))
        } else {
            min(HOLD_T, clock / INTRO_S * HOLD_T)
        }
        val started = ST.count { t >= it }
        if (started > lastStarted) {
            lastStarted = started
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    override fun onDraw(c: Canvas) {
        if (running) advance()

        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h) / 1280f

        val ex = seg(t, HOLD_T, 1f)                // exit progress
        val fade = 1f - seg(ex, .1f, .85f)
        val z = 1f + .6f * ex * ex

        c.drawColor(Color.argb(((1f - ex) * 255).toInt(), 0, 184, 217)) // #00B8D9

        val layer = c.saveLayerAlpha(0f, 0f, w, h, (fade * 255).toInt())
        c.translate(w / 2f, h / 2f)
        c.scale(s * z, s * z)
        c.translate(-640f, -640f)

        drawBadges(c)   // behind the hand so they get absorbed into it
        drawHand(c)
        drawPixels(c)

        c.restoreToCount(layer)

        if (running) {
            if (t >= 1f) {
                running = false
                if (!finished) {
                    finished = true
                    post { onFinished?.invoke() }
                }
            } else {
                postInvalidateOnAnimation()
            }
        }
    }

    private fun drawHand(c: Canvas) {
        val hp = ov(seg(t, .02f, .12f), 2.2f)
        if (hp <= 0f) return
        // Friendly wave once the icons are gone
        val wave = seg(t, .64f, .72f) * 8f * sin(clock * tau * 1.4f)
        c.save()
        c.rotate(wave, 640f, 800f)
        c.scale(hp, hp, 638f, 722f)
        for (i in 0..4) {
            c.drawLine(FB[2 * i], FB[2 * i + 1], tipX(i), tipY(i), pFinger)
        }
        c.save()
        c.rotate(9f, 638f, 722f)
        rect.set(638f - 81f, 722f - 76f, 638f + 81f, 722f + 76f)
        c.drawRoundRect(rect, 58f, 58f, pWhiteFill)
        c.restore()
        c.restore()
    }

    private fun drawBadges(c: Canvas) {
        val k = clock // seconds, drives the looping icon animations
        for (i in 0..4) {
            val s0 = ST[i]
            val h0 = .50f + .01f * i                       // when this icon starts to hide
            val hd = seg(t, h0 + .012f, h0 + .07f)
            if (hd >= 1f) continue
            val a = ANG[i] * pi / 180f
            val bx = 640f + FAN_R * sin(a)
            val by = 720f - FAN_R * cos(a)

            // Connector from the fingertip to the badge (retracts when hiding)
            val cp = dec(seg(t, s0 + .02f, s0 + .07f)) * (1f - dec(seg(t, h0, h0 + .03f)))
            if (cp > 0f) {
                val tx = tipX(i)
                val ty = tipY(i)
                val dx = bx - tx
                val dy = by - ty
                val len = hypot(dx, dy)
                val ux = dx / len
                val uy = dy / len
                val d1 = 14f + (len - BADGE_R - 6f - 14f) * cp
                c.drawLine(tx + ux * 14f, ty + uy * 14f, tx + ux * d1, ty + uy * d1, pConn)
            }

            val bp = seg(t, s0 + .035f, s0 + .10f)
            if (bp <= 0f) continue

            // Pop ripple
            val rp = seg(t, s0 + .035f, s0 + .16f)
            if (rp < 1f) {
                pRipple.alpha = ((1f - rp) * 230).toInt()
                c.drawCircle(bx, by, BADGE_R + 50f * dec(rp), pRipple)
            }

            // Hide: shrink while sliding into the palm
            val p = hd * hd
            val sc = ov(bp, 2.2f) * (1f - p)
            val px = bx + (638f - bx) * p
            val py = by + (722f - by) * p

            c.save()
            c.translate(px, py)
            c.scale(sc, sc)
            c.drawCircle(0f, 0f, BADGE_R, pBlackFill)
            when (i) {
                0 -> iconPlayer(c, k)
                1 -> iconMusic(c, k)
                2 -> iconBrowser(c, k)
                3 -> iconManager(c, k)
                else -> iconSettings(c, k)
            }
            c.restore()
        }
    }

    /** Rotating pixel comet (two opposite heads) snapped to a pixel grid. */
    private fun drawPixels(c: Canvas) {
        val pr = seg(t, .58f, .72f)
        if (pr <= 0f) return
        val r = 140f + 160f * dec(pr)
        val th = clock * tau * .85f
        for (hd in 0..1) {
            for (j in TRAIL - 1 downTo 0) {
                val a = th + hd * pi - j * .085f
                val x = ((640f + r * cos(a)) / CELL).roundToInt() * CELL
                val y = ((640f + r * sin(a)) / CELL).roundToInt() * CELL
                val sz = CELL * (if (j == 0) 1.15f else 1f - j.toFloat() / TRAIL * .6f)
                val al = pr * (1f - j.toFloat() / TRAIL).pow(1.2f)
                val p = if (j == 0) pPixWhite else pPixBlack
                p.alpha = (al * 255).toInt()
                c.drawRect(x - sz / 2f, y - sz / 2f, x + sz / 2f, y + sz / 2f, p)
            }
        }
    }

    // ---- icons (local space, centered on the badge, white on black) ----

    /** Video player + 4K HDR: screen with play button and a spinning HDR sun. */
    private fun iconPlayer(c: Canvas, k: Float) {
        ink.strokeWidth = 7f
        rect.set(-36f, -18f, 36f, 32f)
        c.drawRoundRect(rect, 9f, 9f, ink)
        val p = 1f + .06f * sin(k * 6f)
        c.save()
        c.translate(0f, 7f)
        c.scale(p, p)
        path.reset()
        path.moveTo(-8f, -12f); path.lineTo(-8f, 12f); path.lineTo(14f, 0f); path.close()
        c.drawPath(path, inkBoth)
        c.restore()
        c.save()
        c.translate(26f, -34f)
        c.rotate(k * 1.5f * 180f / pi)
        ink.strokeWidth = 3.5f
        c.drawCircle(0f, 0f, 4.5f, pWhiteFill)
        for (j in 0 until 8) {
            val a = j * pi / 4f
            c.drawLine(cos(a) * 8f, sin(a) * 8f, cos(a) * 12f, sin(a) * 12f, ink)
        }
        c.restore()
    }

    /** Music player: beamed notes that bob. */
    private fun iconMusic(c: Canvas, k: Float) {
        ink.strokeWidth = 7f
        val b1 = 3f * sin(k * 5f)
        val b2 = 3f * sin(k * 5f + pi)
        noteHead(c, -14f, 20f + b1)
        noteHead(c, 20f, 12f + b2)
        path.reset()
        path.moveTo(-5f, 20f + b1); path.lineTo(-5f, -26f)
        path.lineTo(29f, -34f); path.lineTo(29f, 12f + b2)
        c.drawPath(path, ink)
    }

    private fun noteHead(c: Canvas, cx: Float, cy: Float) {
        c.save()
        c.rotate(-17f, cx, cy)
        rect.set(cx - 10f, cy - 8f, cx + 10f, cy + 8f)
        c.drawOval(rect, pWhiteFill)
        c.restore()
    }

    /** Browser: globe with two orbit rings and dots circling them. */
    private fun iconBrowser(c: Canvas, k: Float) {
        ink.strokeWidth = 6f
        c.drawCircle(0f, 0f, 17f, ink)
        ink.strokeWidth = 4f
        rect.set(-7f, -17f, 7f, 17f)
        c.drawOval(rect, ink)
        c.drawLine(-17f, 0f, 17f, 0f, ink)
        val rots = floatArrayOf(-.45f, .6f)
        for (j in 0..1) {
            c.save()
            c.rotate(rots[j] * 180f / pi)
            ink.strokeWidth = 3.5f
            rect.set(-44f, -15f, 44f, 15f)
            c.drawOval(rect, ink)
            val a = k * 4.2f * (if (j == 1) -1f else 1f) + j * 2f
            c.drawCircle(44f * cos(a), 15f * sin(a), 5.5f, pWhiteFill)
            c.restore()
        }
    }

    /** Manager: folder with a file sliding in and out. */
    private fun iconManager(c: Canvas, k: Float) {
        ink.strokeWidth = 7f
        val sl = 5f * sin(k * 4f)
        c.drawRect(-18f, -24f + sl, 18f, 0f + sl, pWhiteFill)
        path.reset()
        path.moveTo(-34f, -14f); path.lineTo(-12f, -14f); path.lineTo(-4f, -6f)
        path.lineTo(34f, -6f); path.lineTo(34f, 28f); path.lineTo(-34f, 28f); path.close()
        c.drawPath(path, pBlackFill)
        c.drawPath(path, ink)
    }

    /** Themes / settings: rotating gear with a counter-rotating half-filled theme dial. */
    private fun iconSettings(c: Canvas, k: Float) {
        c.save()
        c.rotate(k * .7f * 180f / pi)
        ink.strokeWidth = 6f
        c.drawCircle(0f, 0f, 21f, ink)
        for (j in 0 until 8) {
            val a = j * pi / 4f
            c.drawLine(cos(a) * 25f, sin(a) * 25f, cos(a) * 34f, sin(a) * 34f, teeth)
        }
        c.restore()
        c.save()
        c.rotate(-k * 1.4f * 180f / pi)
        ink.strokeWidth = 4f
        c.drawCircle(0f, 0f, 10f, ink)
        rect.set(-10f, -10f, 10f, 10f)
        c.drawArc(rect, 90f, 180f, true, pWhiteFill)
        c.restore()
    }
}
