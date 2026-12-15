package com.retrocam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/** Visor: dibuja el cuadro ya procesado, ajustado al espacio, con cuadrícula y fecha opcionales. */
class ViewfinderView(ctx: Context) : View(ctx) {
    @Volatile var bmp: Bitmap? = null
    var pix = false
    var grid = false
    var stampText: String? = null
    var stampColor = Color.WHITE
    var stampShadow = Color.BLACK
    var recording = false

    private val paint = Paint()
    private val line = Paint().also { it.color = 0x66FFFFFF; it.strokeWidth = 1.5f }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).also { it.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
    private val dst = RectF()
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = 0xFFE5392D.toInt() }

    /** Rectángulo donde se dibuja la imagen (para los toques y el zoom). */
    val imageRect: RectF get() = dst

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val b = bmp ?: return
        if (b.isRecycled) return
        val vw = width.toFloat(); val vh = height.toFloat()
        val s = Math.min(vw / b.width, vh / b.height)
        val w = b.width * s; val h = b.height * s
        dst.set((vw - w) / 2f, (vh - h) / 2f, (vw + w) / 2f, (vh + h) / 2f)
        paint.isFilterBitmap = !pix
        c.drawBitmap(b, null, dst, paint)
        if (grid) {
            val x1 = dst.left + w / 3f; val x2 = dst.left + 2f * w / 3f
            val y1 = dst.top + h / 3f; val y2 = dst.top + 2f * h / 3f
            c.drawLine(x1, dst.top, x1, dst.bottom, line); c.drawLine(x2, dst.top, x2, dst.bottom, line)
            c.drawLine(dst.left, y1, dst.right, y1, line); c.drawLine(dst.left, y2, dst.right, y2, line)
        }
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
    }
}
