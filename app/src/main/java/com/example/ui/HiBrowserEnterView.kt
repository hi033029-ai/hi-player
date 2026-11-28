package com.example.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hi Browser entering animation (~2.2s, no text):
 *
 *  1. Cyan screen. Three orbits draw themselves in around the "Hi" hand, which pops in and waves.
 *  2. A pixel comet rides each orbit and speeds up while the orbits pull in (anticipation).
 *  3. Burst: orbits fly outward and a circular opening grows from the hand, with a pixel ring
 *     on its edge, revealing the browser that is already loaded underneath.
 *
 * Put this view ON TOP of your browser view (both in the same FrameLayout) and call play().
 * The browser shows through the circular opening, so nothing needs to be captured or faked.
 *
 *   val enter = HiBrowserEnterView(this)
 *   root.addView(enter, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
 *   enter.onReveal = { /* optional: start loading / focus the address bar */ }
 *   enter.onFinished = { root.removeView(enter) }
 *   enter.post { enter.play() }
 *
 * Tap during the animation to jump straight to the reveal.
 * Drawn in a 1280x1280 design space (same as HiIntroView) and scaled to fit.
 */
class HiBrowserEnterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onFinished: (() -> Unit)? = null
    var onReveal: (() -> Unit)? = null

    private companion object {
        const val TOTAL_S = 2.2f      // whole animation
        const val REVEAL_T = .72f     // timeline point where the opening starts
        const val CELL = 20f          // pixel grid size
        const val TRAIL = 14          // pixels in each comet tail
        const val RX = 330f           // orbit radii
        const val RY = 120f

        val FB = floatArrayOf(557f, 715f, 594f, 648f, 634f, 645f, 672f, 652f, 712f, 676f)
        val FT = floatArrayOf(513f, 637f, 603f, 507f, 660f, 472f, 706f, 503f, 748f, 568f)
    }

    private val pi = PI.toFloat()
    private val tau = pi * 2f

    private var t = 0f
    private var running = false
    private var startNs = 0L
    private var revealed = false
    private var finished = false

    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#00B8D9") }
    private val pOrbit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f
        strokeCap = Paint.Cap.ROUND
        color = Color.BLACK
    }
    private val pFinger = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 18f
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val pWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pPixWhite = Paint().apply { color = Color.WHITE }   // no AA: crisp pixels
    private val pPixBlack = Paint().apply { color = Color.BLACK }
    private val holePath = Path()
    private val oval = RectF(-RX, -RY, RX, RY)
    private val rect = RectF()

    /** Starts the animation. */
    fun play() {
        t = 0f
        revealed = false
        finished = false
        startNs = System.nanoTime()
        running = true
        invalidate()
    }

    /** Tap to skip ahead to the reveal. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && running && t < REVEAL_T) {
            startNs = System.nanoTime() - (REVEAL_T * TOTAL_S * 1e9f).toLong()
        }
        return true
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    private fun seg(v: Float, from: Float, to: Float) = ((v - from) / (to - from)).coerceIn(0f, 1f)
    private fun dec(x: Float) = 1f - (1f - x).pow(4)
    private fun ov(x: Float, k: Float): Float {
        val y = x - 1f
        return (y * y * ((k + 1f) * y + k) + 1f).coerceAtLeast(0f)
    }

    override fun onDraw(c: Canvas) {
        if (running) {
            t = min(1f, (System.nanoTime() - startNs) / 1e9f / TOTAL_S)
            if (!revealed && t >= REVEAL_T) {
                revealed = true
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                post { onReveal?.invoke() }
            }
        }

        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h) / 1280f

        val k = t * TOTAL_S
        if (s <= 0f) return
        val ir = kotlin.math.hypot(w, h) / (2f * s) * dec(seg(t, REVEAL_T, .95f))           // opening radius (design units)
        val fade = 1f - seg(t, .76f, .92f)
        val b = seg(t, REVEAL_T, .92f)
        val osc = 1f - .35f * dec(seg(t, .6f, .72f)) + 2.6f * b * b   // orbit scale: pull in, then burst
        val grot = k * .5f                                          // slow gyroscope spin

        // Cyan screen with a circular hole that opens onto the browser underneath
        holePath.reset()
        holePath.fillType = Path.FillType.EVEN_ODD
        holePath.addRect(0f, 0f, w, h, Path.Direction.CW)
        holePath.addCircle(w / 2f, h / 2f, ir * s, Path.Direction.CW)
        c.drawPath(holePath, pBg)

        c.save()
        c.translate(w / 2f, h / 2f)
        c.scale(s, s)
        c.translate(-640f, -640f)

        drawOrbits(c, osc, grot, fade)
        drawComets(c, k, osc, grot, fade)
        drawHand(c, k, b, fade)
        drawEdgePixels(c, ir)

        c.restore()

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

    /** Three tilted orbits that draw themselves in, like an atom. */
    private fun drawOrbits(c: Canvas, osc: Float, grot: Float, fade: Float) {
        pOrbit.alpha = (.9f * fade * 255).toInt()
        for (i in 0..2) {
            val sw = dec(seg(t, .04f * i, .2f + .04f * i))
            if (sw <= 0f) continue
            c.save()
            c.translate(640f, 640f)
            c.scale(osc, osc)
            c.rotate((grot + i * pi / 3f) * 180f / pi)
            c.drawArc(oval, 0f, 360f * sw, false, pOrbit)
            c.restore()
        }
    }

    /** One pixel comet per orbit, snapped to a pixel grid, speeding up before the reveal. */
    private fun drawComets(c: Canvas, k: Float, osc: Float, grot: Float, fade: Float) {
        val ca = seg(t, .15f, .28f) * fade
        if (ca <= 0f) return
        val th = k * tau * .9f + tau * 3f * seg(t, .5f, .72f).pow(3)
        for (i in 0..2) {
            val rho = grot + i * pi / 3f
            val cr = cos(rho)
            val sr = sin(rho)
            val dir = if (i % 2 == 1) -1f else 1f
            for (j in TRAIL - 1 downTo 0) {
                val a = dir * th + i * 2.1f - dir * j * .1f
                val x = RX * cos(a) * osc
                val y = RY * sin(a) * osc
                val qx = ((640f + x * cr - y * sr) / CELL).roundToInt() * CELL
                val qy = ((640f + x * sr + y * cr) / CELL).roundToInt() * CELL
                val sz = CELL * (if (j == 0) 1.2f else 1f - j.toFloat() / TRAIL * .6f)
                val al = ca * (1f - j.toFloat() / TRAIL).pow(1.2f)
                val p = if (j == 0) pPixWhite else pPixBlack
                p.alpha = (al * 255).toInt()
                c.drawRect(qx - sz / 2f, qy - sz / 2f, qx + sz / 2f, qy + sz / 2f, p)
            }
        }
    }

    /** The "Hi" hand in the middle: pops in, waves, then grows and fades as the opening starts. */
    private fun drawHand(c: Canvas, k: Float, b: Float, fade: Float) {
        val hp = ov(seg(t, .08f, .24f), 2.2f)
        if (hp <= 0f) return
        val hs = .72f * hp * (1f + 1.2f * b * b) * (1f - .15f * dec(seg(t, .6f, .72f)))
        val wave = seg(t, .2f, .6f) * 9f * sin(k * tau * 2.2f)
        val layer = c.saveLayerAlpha(-2000f, -2000f, 4000f, 4000f, (fade * 255).toInt())
        c.translate(640f, 640f)
        c.scale(hs, hs)
        c.translate(-630f, -631f)
        c.rotate(wave, 640f, 800f)   // wave about the wrist
        for (i in 0..4) {
            c.drawLine(FB[2 * i], FB[2 * i + 1], FT[2 * i], FT[2 * i + 1], pFinger)
        }
        c.save()
        c.rotate(9f, 638f, 722f)
        rect.set(638f - 81f, 722f - 76f, 638f + 81f, 722f + 76f)
        c.drawRoundRect(rect, 58f, 58f, pWhite)
        c.restore()
        c.restoreToCount(layer)
    }

    /** Black pixel ring riding the edge of the circular opening. */
    private fun drawEdgePixels(c: Canvas, ir: Float) {
        val ip = seg(t, REVEAL_T, .95f)
        if (ip <= 0f || ip >= 1f) return
        val n = min(500, maxOf(12, (tau * ir / CELL).roundToInt()))
        pPixBlack.alpha = ((1f - ip) * 255).toInt()
        for (i in 0 until n) {
            val a = i.toFloat() / n * tau
            val qx = ((640f + cos(a) * (ir + CELL)) / CELL).roundToInt() * CELL
            val qy = ((640f + sin(a) * (ir + CELL)) / CELL).roundToInt() * CELL
            c.drawRect(qx - CELL * .4f, qy - CELL * .4f, qx + CELL * .4f, qy + CELL * .4f, pPixBlack)
        }
    }
}
