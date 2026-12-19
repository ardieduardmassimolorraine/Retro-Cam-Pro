package com.retrocam.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Visor: dibuja el cuadro ya procesado. Como en cualquier cámara, la interfaz del teléfono
 * se queda en vertical y SOLO la imagen gira cuando giras el teléfono (la imagen, el texto en pantalla,
 * la fecha y la cuadrícula giran juntos, como si estuvieran impresos en la imagen).
 */
class ViewfinderView(ctx: Context) : View(ctx) {
    @Volatile var bmp: Bitmap? = null
    @Volatile var frameLand = false
    @Volatile var devAngle = 0
    var pix = false
    var grid = false
    var stampText: String? = null
    var stampColor = Color.WHITE
    var stampShadow = Color.BLACK
    var recording = false
    var hudTL: String? = null
    var hudBL: String? = null
    var hudClock: String? = null

    private val paint = Paint()
    private val line = Paint().also { it.color = 0x66FFFFFF; it.strokeWidth = 1.5f }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).also { it.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
    private val dst = RectF()
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = 0xFFE5392D.toInt() }
    private val d = ctx.resources.displayMetrics.density

    private var curRot = 0f
    private var animTarget = 0f
    private var lastLandRot = -90f
    private var anim: ValueAnimator? = null

    /** Ángulo con el que hay que girar la imagen para que se vea derecha. */
    private fun wantedRot(): Float {
        val a = devAngle
        if (frameLand) {
            val r = when (a) { 90 -> -90f; 270 -> 90f; else -> lastLandRot }
            lastLandRot = r
            return r
        }
        return if (a == 180) 180f else 0f
    }

    private fun norm(x: Float): Float { var v = x % 360f; if (v < 0) v += 360f; return v }

    private fun ensureAnim(target: Float) {
        if (Math.abs(norm(target) - norm(animTarget)) < .5f && anim != null) return
        if (Math.abs(norm(target) - norm(curRot)) < .5f && anim == null) { animTarget = target; return }
        animTarget = target
        val delta = ((norm(target) - norm(curRot) + 540f) % 360f) - 180f
        val from = curRot
        anim?.cancel()
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = 260
        va.interpolator = DecelerateInterpolator()
        va.addUpdateListener { curRot = from + delta * (it.animatedValue as Float); invalidate() }
        va.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) { curRot = norm(from + delta); anim = null; invalidate() }
        })
        anim = va
        va.start()
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val b = bmp ?: return
        if (b.isRecycled) return
        ensureAnim(wantedRot())
        val vw = width.toFloat(); val vh = height.toFloat()
        val rad = Math.toRadians(curRot.toDouble())
        val ca = Math.abs(Math.cos(rad)).toFloat(); val sa = Math.abs(Math.sin(rad)).toFloat()
        val fw = b.width * ca + b.height * sa
        val fh = b.width * sa + b.height * ca
        val s = Math.min(vw / fw, vh / fh)
        val w = b.width * s; val h = b.height * s
        c.save()
        c.translate(vw / 2f, vh / 2f)
        c.rotate(curRot)
        dst.set(-w / 2f, -h / 2f, w / 2f, h / 2f)
        paint.isFilterBitmap = !pix
        c.drawBitmap(b, null, dst, paint)
        if (grid) {
            val x1 = dst.left + w / 3f; val x2 = dst.left + 2f * w / 3f
            val y1 = dst.top + h / 3f; val y2 = dst.top + 2f * h / 3f
            c.drawLine(x1, dst.top, x1, dst.bottom, line); c.drawLine(x2, dst.top, x2, dst.bottom, line)
            c.drawLine(dst.left, y1, dst.right, y1, line); c.drawLine(dst.left, y2, dst.right, y2, line)
        }
        val m = 14f * d
        txt.setShadowLayer(3f, 0f, 1f, 0xCC000000.toInt())
        val tl = hudTL
        if (tl != null) {
            txt.textSize = 9f * d; txt.letterSpacing = .12f
            txt.color = 0xBFFFFFFF.toInt(); txt.textAlign = Paint.Align.LEFT
            var y = dst.top + m + 10f * d
            for (ln in tl.split("\n")) { c.drawText(ln, dst.left + m, y, txt); y += 14f * d }
        }
        val ck = hudClock
        if (ck != null) {
            txt.textSize = 10f * d; txt.letterSpacing = .12f
            txt.color = 0xD9FFFFFF.toInt(); txt.textAlign = Paint.Align.RIGHT
            c.drawText(ck, dst.right - m, dst.top + m + 10f * d, txt)
        }
        val bl = hudBL
        if (bl != null) {
            txt.textSize = 9f * d; txt.letterSpacing = .12f
            txt.color = 0xCCFFFFFF.toInt(); txt.textAlign = Paint.Align.LEFT
            c.drawText(bl, dst.left + m, dst.bottom - m, txt)
        }
        txt.clearShadowLayer()
        txt.letterSpacing = 0f
        val st = stampText
        if (st != null) {
            txt.textSize = Math.max(12f, w * .042f)
            txt.textAlign = Paint.Align.RIGHT
            txt.color = stampShadow
            c.drawText(st, dst.right - 12f + 1.5f, dst.bottom - 10f + 1.5f, txt)
            txt.color = stampColor
            c.drawText(st, dst.right - 12f, dst.bottom - 10f, txt)
        }
        if (recording) c.drawCircle(dst.left + 22f, dst.top + 22f, 7f, dot)
        c.restore()
    }
}
