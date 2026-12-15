package com.retrocam.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.util.Calendar

/** Fecha estilo cámara antigua y marca de agua, dibujadas sobre el cuadro final. */
object Stamp {
    fun text(cam: Cam, era: Boolean): String {
        val c = Calendar.getInstance()
        return Pipeline.dateText(cam, era, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR))
    }

    fun draw(cv: Canvas, w: Int, h: Int, cam: Cam, prefs: Prefs, forceDate: Boolean = false) {
        val wm = prefs.watermark
        val showDate = prefs.dateStamp || forceDate
        if (wm.isEmpty() && !showDate) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val off = Math.max(1f, w * .002f)
        if (wm.isNotEmpty()) {
            p.textSize = Math.max(14f, w * .034f)
            p.textAlign = Paint.Align.LEFT
            p.color = cam.tsShadow
            cv.drawText(wm, 18f + off, h - 16f + off, p)
            p.color = cam.tsColor
            cv.drawText(wm, 18f, h - 16f, p)
        }
        if (showDate) {
            p.textSize = Math.max(16f, w * .042f)
            p.textAlign = Paint.Align.RIGHT
            val t = text(cam, prefs.eraDate)
            p.color = cam.tsShadow
            cv.drawText(t, w - 18f + off, h - 16f + off, p)
            p.color = cam.tsColor
            cv.drawText(t, w - 18f, h - 16f, p)
        }
    }
}
