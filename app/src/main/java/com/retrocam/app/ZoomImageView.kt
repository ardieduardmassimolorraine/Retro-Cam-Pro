package com.retrocam.app

import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/** Imagen con zoom de pellizco, arrastre y doble toque (para ver las fotos en la galería). */
class ZoomImageView(ctx: Context) : ImageView(ctx) {
    private val m = Matrix()
    private val vals = FloatArray(9)
    private var base = 1f
    private val maxK = 6f

    val zoomed: Boolean get() = currentScale() > base * 1.03f

    init { scaleType = ScaleType.MATRIX }

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            var f = d.scaleFactor
            val cur = currentScale()
            if (cur * f > base * maxK) f = base * maxK / cur
            if (cur * f < base) f = base / cur
            m.postScale(f, f, d.focusX, d.focusY)
            fix(); imageMatrix = m
            return true
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (zoomed) fit() else { m.postScale(2.6f, 2.6f, e.x, e.y); fix(); imageMatrix = m }
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoomed || scaler.isInProgress) return false
            m.postTranslate(-dx, -dy); fix(); imageMatrix = m
            return true
        }
    })

    private fun currentScale(): Float { m.getValues(vals); return vals[Matrix.MSCALE_X] }

    private fun fit() {
        val dr = drawable ?: return
        val vw = width.toFloat(); val vh = height.toFloat()
        if (vw <= 0 || vh <= 0) return
        val dw = dr.intrinsicWidth.toFloat(); val dh = dr.intrinsicHeight.toFloat()
        base = Math.min(vw / dw, vh / dh)
        m.reset()
        m.postScale(base, base)
        m.postTranslate((vw - dw * base) / 2f, (vh - dh * base) / 2f)
        imageMatrix = m
    }

    private fun fix() {
        val dr = drawable ?: return
        val r = RectF(0f, 0f, dr.intrinsicWidth.toFloat(), dr.intrinsicHeight.toFloat())
        m.mapRect(r)
        val vw = width.toFloat(); val vh = height.toFloat()
        var dx = 0f; var dy = 0f
        if (r.width() <= vw) dx = (vw - r.width()) / 2f - r.left else { if (r.left > 0) dx = -r.left; if (r.right < vw) dx = vw - r.right }
        if (r.height() <= vh) dy = (vh - r.height()) / 2f - r.top else { if (r.top > 0) dy = -r.top; if (r.bottom < vh) dy = vh - r.bottom }
        m.postTranslate(dx, dy)
    }

    override fun setImageBitmap(bm: android.graphics.Bitmap?) { super.setImageBitmap(bm); post { fit() } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); fit() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        gestures.onTouchEvent(e)
        if (zoomed || e.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }
}
