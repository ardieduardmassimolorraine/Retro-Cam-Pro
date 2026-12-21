package com.retrocam.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.util.Calendar

/**
 * Fecha, hora y marca de agua impresas sobre la imagen, con varios estilos:
 * 1 DIGITAL (naranja de cámara de rollo), 2 VHS (PLAY ▶ y fecha en blanco), 3 CAMCORDER (● REC),
 * 4 LCD (ámbar con brillo), 5 LIMPIO (blanco discreto). 0 = AUTO (según la cámara).
 */
object Stamp {
    private val MES_ES = arrayOf("ENE", "FEB", "MAR", "ABR", "MAY", "JUN", "JUL", "AGO", "SEP", "OCT", "NOV", "DIC")
    private val MES_EN = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

    fun styleOf(cam: Cam, prefs: Prefs): Int {
        val s = prefs.stampStyle
        if (s in 1..5) return s
        return when {
            cam.vhs -> 2
            cam.cat == "video" -> 3
            cam.cat == "cel" -> 5
            else -> 1
        }
    }

    private fun two(v: Int) = String.format("%02d", v)

    fun dateStr(cam: Cam, prefs: Prefs, c: Calendar, style: Int): String {
        val d = c.get(Calendar.DAY_OF_MONTH); val m = c.get(Calendar.MONTH); val y0 = c.get(Calendar.YEAR)
        val y = if (prefs.eraDate) cam.yr else y0
        var f = prefs.stampFmt
        if (style == 2 && f == 0) f = 2
        val mes = (if (T.en) MES_EN else MES_ES)[m]
        return when (f) {
            1 -> "'" + two(y % 100) + " " + two(m + 1) + " " + two(d)
            2 -> if (style == 2) "$mes. ${two(d)} $y" else "$mes ${two(d)} $y"
            3 -> two(d) + "/" + two(m + 1) + "/" + y
            4 -> "$y." + two(m + 1) + "." + two(d)
            else -> two(d) + " " + two(m + 1) + " " + y
        }
    }

    fun timeStr(c: Calendar, style: Int): String {
        val h = c.get(Calendar.HOUR_OF_DAY); val mi = c.get(Calendar.MINUTE); val s = c.get(Calendar.SECOND)
        return when (style) {
            2 -> { val h12 = if (h % 12 == 0) 12 else h % 12; "$h12:${two(mi)} " + (if (h < 12) "AM" else "PM") }
            3 -> two(h) + ":" + two(mi) + ":" + two(s)
            else -> two(h) + ":" + two(mi)
        }
    }

    /** Texto de una línea (para vistas previas simples). */
    fun text(cam: Cam, prefs: Prefs): String {
        val st = styleOf(cam, prefs)
        val c = Calendar.getInstance()
        return when (prefs.stampContent) {
            2 -> timeStr(c, st)
            1 -> dateStr(cam, prefs, c, st) + "  " + timeStr(c, st)
            else -> dateStr(cam, prefs, c, st)
        }
    }

    fun draw(cv: Canvas, w: Int, h: Int, cam: Cam, prefs: Prefs, forceDate: Boolean = false, video: Boolean = false) {
        val wm = prefs.watermark
        val showDate = prefs.dateStamp || forceDate
        if (wm.isEmpty() && !showDate) return
        val st = styleOf(cam, prefs)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val k = when (prefs.stampSize) { 0 -> .034f; 2 -> .054f; else -> .042f }
        val size = Math.max(13f, w * k)
        val m = Math.max(12f, w * .035f)
        val off = Math.max(1f, w * (if (st == 2) .004f else .002f))
        val main = when (st) { 2 -> 0xFFF2F2F2.toInt(); 3 -> 0xFFFFFFFF.toInt(); 4 -> 0xFFFFB347.toInt(); 5 -> 0xF2FFFFFF.toInt(); else -> cam.tsColor }
        val shade = when (st) { 2, 3 -> 0xFF000000.toInt(); 4 -> 0x00000000; 5 -> 0x99000000.toInt(); else -> cam.tsShadow }

        fun put(t: String, x: Float, y: Float, align: Paint.Align, color: Int = main) {
            p.textAlign = align
            if (st == 4) {
                p.setShadowLayer(size * .5f, 0f, 0f, 0xCCFF8A00.toInt())
                p.color = color
                cv.drawText(t, x, y, p)
                p.clearShadowLayer()
                return
            }
            if (st == 5) p.setShadowLayer(size * .22f, 0f, 1f, shade)
            else { p.color = shade; cv.drawText(t, x + off, y + off, p) }
            p.color = color
            cv.drawText(t, x, y, p)
            p.clearShadowLayer()
        }

        var dateAlignRight = true
        if (showDate) {
            p.textSize = size
            if (st == 2) p.letterSpacing = .06f
            val c = Calendar.getInstance()
            val lines = ArrayList<String>()
            val date = dateStr(cam, prefs, c, st)
            val time = timeStr(c, st)
            when (st) {
                2 -> when (prefs.stampContent) {
                    2 -> lines.add(time)
                    1 -> { lines.add(time); lines.add(date) }
                    else -> lines.add(date)
                }
                else -> lines.add(when (prefs.stampContent) { 2 -> time; 1 -> "$date  $time"; else -> date })
            }
            val pos = prefs.stampPos
            val right = pos == 0 || pos == 2
            val bottom = pos == 0 || pos == 1
            dateAlignRight = right
            val x = if (right) w - m else m
            val al = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
            val lh = size * 1.18f
            if (bottom) {
                var y = h - m
                for (i in lines.indices.reversed()) { put(lines[i], x, y, al); y -= lh }
            } else {
                var y = m + size
                if (st == 2 && !right) y += lh * 1.2f
                for (ln in lines) { put(ln, x, y, al); y += lh }
            }
            p.letterSpacing = 0f
            /* adornos del estilo */
            if (st == 2) {
                p.textSize = size * 1.1f
                p.letterSpacing = .06f
                val px = if (right && (pos == 2)) m else if (!right && pos == 3) w - m else m
                put("PLAY ▶", px, m + size * 1.1f, if (px == m) Paint.Align.LEFT else Paint.Align.RIGHT)
                p.letterSpacing = 0f
            }
            if (st == 3 && video) {
                p.textSize = size
                if (prefs.stampPos == 3) put("● REC", w - m, m + size, Paint.Align.RIGHT, 0xFFFF3B30.toInt())
                else put("● REC", m, m + size, Paint.Align.LEFT, 0xFFFF3B30.toInt())
            }
        }
        if (wm.isNotEmpty()) {
            p.textSize = Math.max(13f, w * .034f)
            val onLeft = !(showDate && !dateAlignRight)
            val x = if (onLeft) m else w - m
            put(wm, x, h - m, if (onLeft) Paint.Align.LEFT else Paint.Align.RIGHT)
        }
    }
}
