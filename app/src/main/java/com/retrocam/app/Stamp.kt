package com.retrocam.app

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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

    /** La videocámara VHS dibuja siempre su pantalla (TBC, SP, hora y fecha), como la real. */
    fun forced(cam: Cam, prefs: Prefs) = cam.id == "vhsreal" && prefs.vhsOsd

    /** Hay algo que dibujar sobre la imagen (fecha, marca de agua o la pantalla de la VHS). */
    fun active(cam: Cam, prefs: Prefs) = prefs.dateStamp || prefs.watermark.isNotEmpty() || forced(cam, prefs)

    fun styleOf(cam: Cam, prefs: Prefs): Int {
        val s = prefs.stampStyle
        if (s in 1..5) return s
        if (cam.id == "vhsreal") return 2
        return when {
            cam.vhs -> 2
            cam.cat == "video" -> 3
            cam.cat == "cel" -> 5
            else -> 1
        }
    }

    /** Fecha y hora que se imprimen: las de ahora, o las que el usuario puso (los segundos siguen corriendo). */
    fun now(prefs: Prefs): Calendar {
        val c = Calendar.getInstance()
        if (prefs.customDate && prefs.cdY > 0) {
            c.set(prefs.cdY, Math.max(0, Math.min(11, prefs.cdM - 1)), 1)
            c.set(Calendar.DAY_OF_MONTH, Math.max(1, Math.min(c.getActualMaximum(Calendar.DAY_OF_MONTH), prefs.cdD)))
        }
        if (prefs.customTime && prefs.ctH >= 0) {
            c.set(Calendar.HOUR_OF_DAY, Math.min(23, prefs.ctH))
            c.set(Calendar.MINUTE, Math.max(0, Math.min(59, prefs.ctM)))
        }
        return c
    }

    private fun two(v: Int) = String.format("%02d", v)

    fun dateStr(cam: Cam, prefs: Prefs, c: Calendar, style: Int): String {
        val d = c.get(Calendar.DAY_OF_MONTH); val m = c.get(Calendar.MONTH); val y0 = c.get(Calendar.YEAR)
        val y = if (prefs.eraDate && !prefs.customDate) cam.yr else y0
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
        val c = now(prefs)
        return when (prefs.stampContent) {
            2 -> timeStr(c, st)
            1 -> dateStr(cam, prefs, c, st) + "  " + timeStr(c, st)
            else -> dateStr(cam, prefs, c, st)
        }
    }


    /* ---------- dígitos de 7 segmentos (fechadores de cámaras de rollo y LCD) ---------- */
    private val SEG = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)

    private fun isSegText(t: String): Boolean {
        for (ch in t) if (!(ch.isDigit() || ch == ' ' || ch == '\'' || ch == ':' || ch == '.' || ch == '/')) return false
        return true
    }

    private fun segWidth(t: String, h: Float): Float {
        var w = 0f
        for (ch in t) w += when {
            ch.isDigit() -> h * .58f + h * .2f
            ch == ' ' -> h * .4f
            ch == '\'' -> h * .22f
            ch == '/' -> h * .5f
            else -> h * .26f
        }
        return w
    }

    /** Dibuja [t] con dígitos de 7 segmentos inclinados. [y] es la base. */
    private fun segDraw(cv: Canvas, p: Paint, t: String, x: Float, y: Float, h: Float, align: Paint.Align, color: Int, glow: Boolean, ghost: Boolean) {
        val total = segWidth(t, h)
        val x0 = when (align) { Paint.Align.RIGHT -> x - total; Paint.Align.CENTER -> x - total / 2; else -> x }
        val th = Math.max(1.6f, h * .13f)
        val cw = h * .58f
        val lo = th / 2f; val hi = cw - th / 2f
        val top = -h + th / 2f; val mid = -h / 2f; val bot = -th / 2f
        val old = p.style
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        fun pass(width: Float, alpha: Int, lit: Boolean) {
            p.strokeWidth = width
            var cx = 0f
            for (ch in t) {
                if (ch.isDigit()) {
                    val m = SEG[ch - '0']
                    val ls = floatArrayOf(
                        lo, top, hi, top,  hi, top, hi, mid,  hi, mid, hi, bot,  lo, bot, hi, bot,
                        lo, mid, lo, bot,  lo, top, lo, mid,  lo, mid, hi, mid)
                    val bits = intArrayOf(0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40)
                    for (i in 0 until 7) {
                        val on = (m and bits[i]) != 0
                        if (on != lit) continue
                        p.color = color
                        p.alpha = alpha
                        cv.drawLine(cx + ls[i * 4], ls[i * 4 + 1], cx + ls[i * 4 + 2], ls[i * 4 + 3], p)
                    }
                    cx += cw + h * .2f
                } else when (ch) {
                    ' ' -> cx += h * .4f
                    '\'' -> { if (lit) { p.color = color; p.alpha = alpha; cv.drawLine(cx + h * .06f, -h, cx, -h * .72f, p) }; cx += h * .22f }
                    '/' -> { if (lit) { p.color = color; p.alpha = alpha; cv.drawLine(cx + h * .42f, -h + th, cx + h * .08f, -th, p) }; cx += h * .5f }
                    ':' -> { if (lit) { p.style = Paint.Style.FILL; p.color = color; p.alpha = alpha
                        cv.drawCircle(cx + h * .1f, -h * .68f, th * .7f, p); cv.drawCircle(cx + h * .1f, -h * .32f, th * .7f, p); p.style = Paint.Style.STROKE }; cx += h * .26f }
                    else -> { if (lit) { p.style = Paint.Style.FILL; p.color = color; p.alpha = alpha
                        cv.drawCircle(cx + h * .1f, -th * .7f, th * .75f, p); p.style = Paint.Style.STROKE }; cx += h * .26f }
                }
            }
        }
        cv.save()
        cv.translate(x0, y)
        cv.skew(-.13f, 0f)
        if (ghost) pass(th * .8f, 0x1E, false)
        if (glow) pass(th * 2.8f, 0x33, true)
        pass(th, 255, true)
        cv.restore()
        p.style = old
        p.alpha = 255
    }

    /** Texto con contorno grueso (como los menús de pantalla de las videograbadoras). */
    private fun outlined(cv: Canvas, p: Paint, t: String, x: Float, y: Float, align: Paint.Align, fill: Int, outline: Int, ow: Float) {
        p.textAlign = align
        p.style = Paint.Style.STROKE
        p.strokeWidth = ow
        p.strokeJoin = Paint.Join.ROUND
        p.color = outline
        cv.drawText(t, x, y, p)
        p.style = Paint.Style.FILL
        p.color = fill
        cv.drawText(t, x, y, p)
    }

    /** Marca de agua centrada con diseño. */
    private fun centerMark(cv: Canvas, w: Int, h: Int, text: String, style: Int, kk: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = w / 2f; val cy = h / 2f
        when (style) {
            1 -> { /* ELEGANTE: texto espaciado entre dos filetes con rombos */
                p.typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                p.textSize = Math.max(16f, w * .04f * kk)
                p.letterSpacing = .22f
                p.textAlign = Paint.Align.CENTER
                p.setShadowLayer(p.textSize * .12f, 0f, 1f, 0xAA000000.toInt())
                p.color = 0xF2FFFFFF.toInt()
                cv.drawText(text.uppercase(), cx, cy + p.textSize * .3f, p)
                p.clearShadowLayer()
                val tw = Math.min(w * .86f, p.measureText(text.uppercase()))
                p.strokeWidth = Math.max(1.5f, w * .003f)
                p.color = 0xCCFFFFFF.toInt()
                val gap = p.textSize * .95f
                cv.drawLine(cx - tw / 2, cy - gap, cx + tw / 2, cy - gap, p)
                cv.drawLine(cx - tw / 2, cy + gap, cx + tw / 2, cy + gap, p)
                val dm = p.textSize * .16f
                for (yy in floatArrayOf(cy - gap, cy + gap)) {
                    val d = Path(); d.moveTo(cx, yy - dm); d.lineTo(cx + dm, yy); d.lineTo(cx, yy + dm); d.lineTo(cx - dm, yy); d.close()
                    p.style = Paint.Style.FILL; cv.drawPath(d, p)
                }
            }
            2 -> { /* NEÓN: tubo rosa con brillo */
                p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                p.textSize = Math.max(14f, w * .046f * kk)
                p.letterSpacing = .08f
                p.textAlign = Paint.Align.CENTER
                val y = cy + p.textSize * .33f
                for (i in 3 downTo 1) {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = p.textSize * .07f * i
                    p.color = (0x22 + 0x10 * (4 - i) shl 24) or 0xFF2FB8
                    cv.drawText(text, cx, y, p)
                }
                p.style = Paint.Style.FILL
                p.color = 0xFFFFE6F7.toInt()
                p.setShadowLayer(p.textSize * .35f, 0f, 0f, 0xFFFF2FB8.toInt())
                cv.drawText(text, cx, y, p)
                p.clearShadowLayer()
            }
            3 -> { /* TÍTULO VHS: grande, blanco con contorno y sombra azul/roja desplazada */
                p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                p.textSize = Math.max(15f, w * .056f * kk)
                p.letterSpacing = .02f
                val y = cy + p.textSize * .33f
                val o = Math.max(1.5f, w * .004f)
                p.textAlign = Paint.Align.CENTER
                p.color = 0x99FF2A2A.toInt(); cv.drawText(text, cx - o * 1.6f, y, p)
                p.color = 0x992AB8FF.toInt(); cv.drawText(text, cx + o * 1.6f, y, p)
                outlined(cv, p, text, cx, y, Paint.Align.CENTER, 0xFFF4F4F4.toInt(), 0xFF000000.toInt(), p.textSize * .16f)
            }
            else -> { /* CLÁSICO */
                p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                p.textSize = Math.max(14f, w * .038f * kk)
                p.textAlign = Paint.Align.CENTER
                p.setShadowLayer(p.textSize * .15f, 0f, 2f, 0xCC000000.toInt())
                p.color = 0xE6FFFFFF.toInt()
                cv.drawText(text, cx, cy + p.textSize * .33f, p)
                p.clearShadowLayer()
            }
        }
    }

    /** Pila de batería de videocámara. */
    private fun battery(cv: Canvas, p: Paint, right: Float, top: Float, hgt: Float, color: Int) {
        val wd = hgt * 1.9f
        val body = RectF(right - wd - hgt * .16f, top, right - hgt * .16f, top + hgt)
        p.style = Paint.Style.STROKE; p.strokeWidth = Math.max(1.5f, hgt * .14f); p.color = color
        cv.drawRoundRect(body, hgt * .12f, hgt * .12f, p)
        p.style = Paint.Style.FILL
        cv.drawRect(right - hgt * .16f, top + hgt * .3f, right, top + hgt * .7f, p)
        val seg = (wd - hgt * .5f) / 3f
        for (i in 0 until 3) cv.drawRect(body.left + hgt * .2f + i * seg, top + hgt * .22f, body.left + hgt * .2f + i * seg + seg * .78f, top + hgt * .78f, p)
    }

    private val cache = ThreadLocal<Bitmap?>()
    private val blit = ThreadLocal<Paint?>()

    /**
     * Dibuja el sello. Los textos se dibujan en una cuadrícula pequeña (la resolución de esa cámara) y se amplían
     * con suavizado y un fantasma de color: así se degradan como la imagen, no quedan "pegados" encima.
     */
    fun draw(cv: Canvas, w: Int, h: Int, cam: Cam, prefs: Prefs, forceDate: Boolean = false, video: Boolean = false) {
        if (!forceDate && !active(cam, prefs)) return
        val st = styleOf(cam, prefs)
        val lw = when (st) { 2 -> 320; 3 -> 384; 4 -> 448; 1 -> Math.min(w, Math.max(420, cam.w)); else -> w }
        if (lw >= w || w < 64 || h < 64) { inner(cv, w, h, cam, prefs, forceDate, video); return }
        val lh = Math.max(16, Math.round(h.toFloat() * lw / w))
        var bm = cache.get()
        if (bm == null || bm.width != lw || bm.height != lh) {
            bm = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            cache.set(bm)
        }
        bm.eraseColor(0)
        inner(Canvas(bm!!), lw, lh, cam, prefs, forceDate, video)
        var bp = blit.get()
        if (bp == null) { bp = Paint(Paint.FILTER_BITMAP_FLAG); blit.set(bp) }
        val dst = android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat())
        if (st == 2 || st == 3) {
            val o = w * .004f
            bp.colorFilter = PorterDuffColorFilter(0x66FF3A48, PorterDuff.Mode.SRC_IN)
            cv.save(); cv.translate(-o, 0f); cv.drawBitmap(bm, null, dst, bp); cv.restore()
            bp.colorFilter = PorterDuffColorFilter(0x5A38D0FF, PorterDuff.Mode.SRC_IN)
            cv.save(); cv.translate(o, 0f); cv.drawBitmap(bm, null, dst, bp); cv.restore()
            bp.colorFilter = null
        }
        cv.drawBitmap(bm, null, dst, bp)
    }


    /** Pantalla de una videocámara VHS: casete + TBC arriba a la izquierda, SP y hora arriba a la derecha, fecha abajo, título al centro. */
    private fun vhsLayout(cv: Canvas, w: Int, h: Int, cam: Cam, prefs: Prefs, wm: String, showDate: Boolean, forced: Boolean) {
        val p = Paint(0)
        p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val ref = Math.min(w.toFloat(), h * 1.3333f)
        val kk = when (prefs.stampSize) { 0 -> .85f; 2 -> 1.2f; else -> 1f }
        val ts = Math.max(11f, ref * .062f * kk)
        p.textSize = ts
        p.letterSpacing = .02f
        val ow = ts * .22f
        val white = 0xFFEDEDED.toInt()
        val black = 0xFF000000.toInt()
        val c = now(prefs)
        val content = if (forced) 1 else prefs.stampContent
        val showTime = showDate && content != 0
        val showD = showDate && content != 2
        val mx = w * .085f
        val top = h * .15f
        val rx = w - mx
        if (showDate) {
            val cwid = ts * 1.5f; val chei = ts * .95f
            val box = RectF(mx, top, mx + cwid, top + chei)
            p.style = Paint.Style.FILL
            p.color = black
            cv.drawRoundRect(RectF(box.left - ow * .5f, box.top - ow * .5f, box.right + ow * .5f, box.bottom + ow * .5f), 3f, 3f, p)
            p.color = white
            cv.drawRoundRect(box, 2f, 2f, p)
            p.color = 0xFF1A1A1A.toInt()
            cv.drawRect(box.left + cwid * .12f, box.top + chei * .22f, box.right - cwid * .12f, box.bottom - chei * .22f, p)
            p.color = white
            cv.drawCircle(box.left + cwid * .32f, box.centerY(), chei * .17f, p)
            cv.drawCircle(box.right - cwid * .32f, box.centerY(), chei * .17f, p)
            outlined(cv, p, "TBC", mx - ts * .02f, top + chei + ts * 1.15f, Paint.Align.LEFT, 0xFF22D02A.toInt(), black, ow)
            outlined(cv, p, "SP", rx, top + ts * .9f, Paint.Align.RIGHT, white, black, ow)
            if (showTime) outlined(cv, p, timeStr(c, 3), rx, top + ts * 2.1f, Paint.Align.RIGHT, white, black, ow)
        }
        if (showD) {
            val y = if (prefs.eraDate && !prefs.customDate) cam.yr else c.get(Calendar.YEAR)
            val t = MES_EN[c.get(Calendar.MONTH)] + " " + two(c.get(Calendar.DAY_OF_MONTH)) + "." + two(y % 100)
            outlined(cv, p, t, rx, h * .87f, Paint.Align.RIGHT, white, black, ow)
        }
        if (wm.isNotEmpty()) centerMark(cv, w, h, wm, 3, kk)
    }

    private fun inner(cv: Canvas, w: Int, h: Int, cam: Cam, prefs: Prefs, forceDate: Boolean, video: Boolean) {
        val wm = prefs.watermark
        val forced = forced(cam, prefs)
        val showDate = prefs.dateStamp || forceDate || forced
        if (wm.isEmpty() && !showDate) return
        val st = styleOf(cam, prefs)
        if (st == 2) { vhsLayout(cv, w, h, cam, prefs, wm, showDate, forced); return }
        val p = Paint(if (st == 2) 0 else Paint.ANTI_ALIAS_FLAG)
        p.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val k = when (prefs.stampSize) { 0 -> .034f; 2 -> .054f; else -> .042f }
        val size = Math.max(13f, w * k)
        val m = Math.max(12f, w * .035f)
        val off = Math.max(1f, w * (if (st == 2) .004f else .002f))
        val main = when (st) { 2 -> 0xFFF2F2F2.toInt(); 3 -> 0xFFFFFFFF.toInt(); 4 -> 0xFFFFB347.toInt(); 5 -> 0xF2FFFFFF.toInt(); else -> cam.tsColor }
        val shade = when (st) { 2, 3 -> 0xFF000000.toInt(); 4 -> 0x00000000; 5 -> 0x99000000.toInt(); else -> cam.tsShadow }

        fun put(t: String, x: Float, y: Float, align: Paint.Align, color: Int = main) {
            p.textAlign = align
            if (st == 2) {
                /* videograbadora: letras gruesas con contorno oscuro y un fantasma de color */
                p.color = 0x55FF4040; p.style = Paint.Style.FILL
                cv.drawText(t, x - off * .8f, y, p)
                outlined(cv, p, t, x, y, align, color, 0xFF000000.toInt(), size * .2f)
                p.style = Paint.Style.FILL
                return
            }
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

        /** Una línea de fecha/hora: 7 segmentos en las de rollo y LCD, tipografía de pantalla en el resto. */
        fun dline(t: String, x: Float, y: Float, al: Paint.Align) {
            if ((st == 1 || st == 4) && isSegText(t)) segDraw(cv, p, t, x, y, size * 1.05f, al, if (st == 4) 0xFFFFB347.toInt() else cam.tsColor, true, st == 4)
            else put(t, x, y, al)
        }

        var dateAlignRight = true
        if (showDate) {
            p.textSize = size
            if (st == 2) p.letterSpacing = .06f
            val c = now(prefs)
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
            val lh = size * 1.3f
            if (bottom) {
                var y = h - m
                for (i in lines.indices.reversed()) { dline(lines[i], x, y, al); y -= lh }
            } else {
                var y = m + size
                for (ln in lines) { dline(ln, x, y, al); y += lh }
            }
            p.letterSpacing = 0f
        }
        /* adornos de la pantalla de la videograbadora / videocámara, en el borde contrario a la fecha */
        val decorTop = !(showDate && prefs.stampPos >= 2)
        val dy = if (decorTop) m + size else h - m
        if (st == 2 && wm.isEmpty()) {
            p.textSize = size * 1.1f
            p.letterSpacing = .06f
            put("PLAY ▶", m, dy, Paint.Align.LEFT)
            put("SP", w - m, dy, Paint.Align.RIGHT)
            p.letterSpacing = 0f
        }
        if (st == 3 && video && wm.isEmpty()) {
            p.textSize = size
            put("● REC", m, dy, Paint.Align.LEFT, 0xFFFF3B30.toInt())
            battery(cv, p, w - m, dy - size * .85f, size * .85f, 0xFFFFFFFF.toInt())
        }
        if (wm.isNotEmpty()) {
            if (prefs.wmPos == 1) {
                centerMark(cv, w, h, wm, prefs.wmStyle, when (prefs.stampSize) { 0 -> .8f; 2 -> 1.3f; else -> 1f })
            } else {
                p.textSize = Math.max(13f, w * .034f)
                val onLeft = !(showDate && !dateAlignRight)
                val x = if (onLeft) m else w - m
                p.style = Paint.Style.FILL
                put(wm, x, h - m, if (onLeft) Paint.Align.LEFT else Paint.Align.RIGHT)
            }
        }
    }
}
