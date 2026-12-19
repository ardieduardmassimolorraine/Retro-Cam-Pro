package com.retrocam.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.animation.DecelerateInterpolator

/** Rueda horizontal de cámaras: arrastra o lanza, se ajusta al centro y elige la cámara. */
class CamDial(ctx: Context) : View(ctx) {
    var onSelect: ((Int) -> Unit)? = null
    var enabledDial = true
    var english = false

    private val d = ctx.resources.displayMetrics.density
    private val itemW = 78f * d
    private var pos = 0f
    private var settled = 0
    private var anim: ValueAnimator? = null
    private var vt: VelocityTracker? = null
    private var downX = 0f
    private var lastX = 0f
    private var moved = false
    private var lastTick = -1

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mp = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun n() = Cams.all.size

    fun setIndex(i: Int, animate: Boolean) {
        val t = i.coerceIn(0, n() - 1)
        settled = t
        if (animate) animateTo(t.toFloat(), false) else { anim?.cancel(); pos = t.toFloat(); invalidate() }
    }

    private fun animateTo(target: Float, notify: Boolean) {
        anim?.cancel()
        val from = pos
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = (120 + Math.min(380f, Math.abs(target - from) * 60f)).toLong()
        va.interpolator = DecelerateInterpolator()
        va.addUpdateListener { pos = from + (target - from) * (it.animatedValue as Float); tick(); invalidate() }
        va.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                if (pos.toInt().toFloat() != target) pos = target
                if (notify) {
                    val idx = Math.round(target)
                    if (idx != settled) { settled = idx; onSelect?.invoke(idx) }
                }
            }
        })
        anim = va
        va.start()
    }

    private fun tick() {
        val r = Math.round(pos)
        if (r != lastTick) { lastTick = r; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    private fun settle(velocityItems: Float) {
        val target = Math.round(pos + velocityItems * .22f).coerceIn(0, n() - 1)
        animateTo(target.toFloat(), true)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!enabledDial) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.cancel()
                parent?.requestDisallowInterceptTouchEvent(true)
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                downX = e.x; lastX = e.x; moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (Math.abs(e.x - downX) > 8 * d) moved = true
                if (moved) {
                    pos = (pos - (e.x - lastX) / itemW).coerceIn(0f, (n() - 1).toFloat())
                    tick(); invalidate()
                }
                lastX = e.x
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                vt?.recycle(); vt = null
                if (!moved && e.actionMasked == MotionEvent.ACTION_UP) {
                    val off = (e.x - width / 2f) / itemW
                    animateTo(Math.round(pos + off).coerceIn(0, n() - 1).toFloat(), true)
                } else settle(-vx / itemW)
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height * .40f
        val first = Math.max(0, (pos - cx / itemW - 1).toInt())
        val last = Math.min(n() - 1, (pos + cx / itemW + 1).toInt())
        for (i in first..last) {
            val off = i - pos
            val a = Math.abs(off)
            val x = cx + off * itemW
            val k = (1f - Math.min(1f, a) * .34f)
            val r = 21f * d * k
            val cam = Cams.all[i]
            val alpha = (255 * (1f - Math.min(1f, a / 3.4f) * .72f) * (if (enabledDial) 1f else .45f)).toInt()
            /* cuerpo de lente */
            fill.shader = RadialGradient(x - r * .3f, cy - r * .35f, r * 1.4f, intArrayOf(lighten(cam.sw, .45f), cam.sw, darken(cam.sw, .55f)), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = alpha
            c.drawCircle(x, cy, r, fill)
            fill.shader = null
            fill.color = 0xFF0B0B0E.toInt(); fill.alpha = (alpha * .92f).toInt()
            c.drawCircle(x, cy, r * .56f, fill)
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = (alpha * .75f).toInt()
            c.drawCircle(x - r * .2f, cy - r * .22f, r * .1f, fill)
            ring.strokeWidth = (if (a < .5f) 2.6f else 1.2f) * d
            ring.color = if (a < .5f) 0xFFF4F3EF.toInt() else 0x55FFFFFF
            ring.alpha = if (a < .5f) 255 else (alpha * .6f).toInt()
            c.drawCircle(x, cy, r + (if (a < .5f) 3f * d else 1f * d), ring)
            /* megapíxeles dentro del lente */
            mp.textSize = 7.5f * d * k
            mp.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            mp.textAlign = Paint.Align.CENTER
            mp.color = 0xFFFFFFFF.toInt(); mp.alpha = (alpha * .85f).toInt()
            c.drawText(cam.mp.replace(" ", ""), x, cy + 2.6f * d * k, mp)
            /* nombre */
            txt.textSize = (if (a < .5f) 10.5f else 9f) * d
            txt.typeface = Typeface.create(Typeface.DEFAULT, if (a < .5f) Typeface.BOLD else Typeface.NORMAL)
            txt.textAlign = Paint.Align.CENTER
            txt.color = if (a < .5f) 0xFFF4F3EF.toInt() else 0xFF9BA0AA.toInt()
            txt.alpha = alpha
            var nm = if (english) cam.nameEn else cam.name
            while (nm.length > 3 && txt.measureText(nm) > itemW - 4 * d) nm = nm.dropLast(2).trimEnd() + "…"
            c.drawText(nm, x, cy + r + 17f * d, txt)
        }
    }

    private fun lighten(c: Int, f: Float): Int {
        val r = (c shr 16 and 255); val g = (c shr 8 and 255); val b = (c and 255)
        return (0xFF shl 24) or ((r + (255 - r) * f).toInt() shl 16) or ((g + (255 - g) * f).toInt() shl 8) or (b + (255 - b) * f).toInt()
    }
    private fun darken(c: Int, f: Float): Int {
        val r = (c shr 16 and 255); val g = (c shr 8 and 255); val b = (c and 255)
        return (0xFF shl 24) or ((r * (1 - f)).toInt() shl 16) or ((g * (1 - f)).toInt() shl 8) or (b * (1 - f)).toInt()
    }
}

/** Cuadrito de cámara con un lente dibujado (para el editor y las listas). */
class LensView(ctx: Context, private val color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var selectedLens = false
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val d = resources.displayMetrics.density
        val cx = w / 2f; val cy = h / 2f
        val r = Math.min(w, h) * .30f
        p.shader = android.graphics.LinearGradient(0f, 0f, w, h, intArrayOf(mix(color, 0xFFFFFFFF.toInt(), .25f), color, mix(color, 0xFF000000.toInt(), .55f)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        p.style = Paint.Style.FILL
        c.drawRoundRect(0f, 0f, w, h, 14f * d, 14f * d, p)
        p.shader = null
        p.color = 0xFF0B0B0E.toInt()
        c.drawCircle(cx, cy, r, p)
        p.shader = RadialGradient(cx - r * .3f, cy - r * .3f, r, intArrayOf(mix(color, 0xFFFFFFFF.toInt(), .5f), mix(color, 0xFF000000.toInt(), .6f), 0xFF050507.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * .78f, p)
        p.shader = null
        p.color = 0xCCFFFFFF.toInt()
        c.drawCircle(cx - r * .28f, cy - r * .3f, r * .13f, p)
        if (selectedLens) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * d; p.color = 0xFFF4F3EF.toInt()
            c.drawRoundRect(1.5f * d, 1.5f * d, w - 1.5f * d, h - 1.5f * d, 13f * d, 13f * d, p)
        }
    }
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 255) * (1 - t) + (b shr s and 255) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
