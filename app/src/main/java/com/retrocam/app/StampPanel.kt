package com.retrocam.app

import android.content.Context
import android.content.res.ColorStateList
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

/** Panel de fecha, hora y marca de agua. Lo usan la cámara (hoja baja con vista en vivo) y el editor (pestaña FECHA). */
object StampPanel {
    private const val SOFT = 0xFFC9D1DE.toInt()

    private fun block(ctx: Context, c: LinearLayout): LinearLayout {
        c.background = glass(ctx, 16)
        c.setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
        c.layoutParams = lp(MATCH, WRAP, 0, 0, 0, ctx.dp(8))
        return c
    }

    private fun paint(ctx: Context, c: TextView, sel: Boolean) {
        c.background = if (sel) roundBg(SOFT, 100, ctx, SOFT, 1) else roundBg(C_GLASS, 100, ctx, C_LINE, 1)
        c.setTextColor(if (sel) 0xFF0B0B0E.toInt() else C_DIM)
    }

    private fun choice(ctx: Context, title: String, labels: List<String>, current: Int, onPick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.addView(label(ctx, title, 13.5f), lp(WRAP, WRAP, 0, 0, 0, ctx.dp(8)))
        val r = hRow(ctx)
        val chips = ArrayList<TextView>()
        for ((i, t) in labels.withIndex()) {
            val c = chip(ctx, t, i == current, SOFT) { }
            c.setPadding(ctx.dp(3), ctx.dp(8), ctx.dp(3), ctx.dp(8))
            c.setSingleLine(true)
            if (labels.size >= 5) c.textSize = 10f
            chips.add(c)
            r.addView(c, lp(0, WRAP, 0, 0, ctx.dp(5), 0).also { it.weight = 1f })
        }
        for ((i, c) in chips.withIndex()) c.setOnClickListener {
            onPick(i)
            for ((j, o) in chips.withIndex()) paint(ctx, o, j == i)
        }
        box.addView(r, lp(MATCH, WRAP))
        return block(ctx, box)
    }

    private fun toggle(ctx: Context, title: String, value: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val r = hRow(ctx)
        r.addView(label(ctx, title, 13.5f), lp(0, WRAP).also { it.weight = 1f })
        val s = SwitchCompat(ctx)
        s.isChecked = value
        s.thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(SOFT, 0xFFCCCCCC.toInt()))
        s.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf((SOFT and 0x00FFFFFF) or 0x66000000, 0x33FFFFFF))
        s.setOnCheckedChangeListener { _, b -> onChange(b) }
        r.addView(s)
        return block(ctx, r)
    }

    private fun fields(ctx: Context, defs: List<Triple<String, String, Int>>, onVal: (Int, Int) -> Unit): LinearLayout {
        val r = hRow(ctx)
        for ((i, d) in defs.withIndex()) {
            val col = LinearLayout(ctx)
            col.orientation = LinearLayout.VERTICAL
            col.addView(label(ctx, d.first, 10.5f, C_DIM, true))
            val et = EditText(ctx)
            et.setText(d.second)
            et.setSingleLine(true)
            et.inputType = android.text.InputType.TYPE_CLASS_NUMBER
            et.filters = arrayOf(android.text.InputFilter.LengthFilter(d.third))
            et.setTextColor(C_TEXT)
            et.gravity = android.view.Gravity.CENTER
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    val v = s?.toString()?.toIntOrNull() ?: return
                    onVal(i, v)
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            col.addView(et, lp(MATCH, WRAP))
            r.addView(col, lp(0, WRAP, 0, 0, ctx.dp(8), 0).also { it.weight = 1f })
        }
        return block(ctx, r)
    }

    fun build(ctx: Context, prefs: Prefs, onChange: () -> Unit): LinearLayout {
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(ctx.dp(18), ctx.dp(14), ctx.dp(18), ctx.dp(20))
        col.addView(label(ctx, T.t("FECHA Y MARCA DE AGUA", "DATE AND WATERMARK"), 12f, C_DIM, true), lp(WRAP, WRAP, 0, 0, 0, ctx.dp(10)))
        col.addView(toggle(ctx, T.t("Pantalla de la cámara VHS REAL (TBC, SP, hora y fecha)", "REAL VHS camera screen (TBC, SP, time and date)"), prefs.vhsOsd) { prefs.vhsOsd = it; onChange() })
        col.addView(toggle(ctx, T.t("Imprimir fecha y hora", "Print date and time"), prefs.dateStamp) { prefs.dateStamp = it; onChange() })
        col.addView(choice(ctx, T.t("Qué imprimir", "What to print"), listOf(T.t("FECHA", "DATE"), T.t("FECHA Y HORA", "DATE + TIME"), T.t("HORA", "TIME")), prefs.stampContent) { prefs.stampContent = it; onChange() })
        col.addView(choice(ctx, T.t("Estilo", "Style"), listOf("AUTO", T.t("ROLLO", "FILM"), "VHS", "REC", "LCD", T.t("LIMPIO", "CLEAN")), prefs.stampStyle) { prefs.stampStyle = it; onChange() })
        col.addView(choice(ctx, T.t("Formato de fecha", "Date format"), listOf("D M A", "A M D", T.t("MES", "MON"), "D/M/A", "A.M.D"), prefs.stampFmt) { prefs.stampFmt = it; onChange() })
        col.addView(choice(ctx, T.t("Posición de la fecha", "Date position"), listOf("↘", "↙", "↗", "↖"), prefs.stampPos) { prefs.stampPos = it; onChange() })
        col.addView(choice(ctx, T.t("Tamaño", "Size"), listOf(T.t("PEQUEÑO", "SMALL"), "NORMAL", T.t("GRANDE", "LARGE")), prefs.stampSize) { prefs.stampSize = it; onChange() })
        col.addView(toggle(ctx, T.t("Año de época de la cámara (ej. 2004)", "Camera-era year (e.g. 2004)"), prefs.eraDate) { prefs.eraDate = it; onChange() })

        col.addView(toggle(ctx, T.t("Poner mi propia fecha (ej. 1985, 1900…)", "Use my own date (e.g. 1985, 1900…)"), prefs.customDate) {
            if (it && prefs.cdY <= 0) { val n = java.util.Calendar.getInstance(); prefs.cdD = n.get(java.util.Calendar.DAY_OF_MONTH); prefs.cdM = n.get(java.util.Calendar.MONTH) + 1; prefs.cdY = n.get(java.util.Calendar.YEAR) }
            prefs.customDate = it; onChange()
        })
        col.addView(fields(ctx, listOf(
            Triple(T.t("DÍA", "DAY"), if (prefs.cdD > 0) prefs.cdD.toString() else "", 2),
            Triple(T.t("MES", "MONTH"), if (prefs.cdM > 0) prefs.cdM.toString() else "", 2),
            Triple(T.t("AÑO", "YEAR"), if (prefs.cdY > 0) prefs.cdY.toString() else "", 4))) { i, v ->
            when (i) { 0 -> prefs.cdD = v; 1 -> prefs.cdM = v; else -> prefs.cdY = v }
            if (prefs.cdY > 0) { prefs.customDate = true }
            onChange()
        })
        col.addView(toggle(ctx, T.t("Poner mi propia hora", "Use my own time"), prefs.customTime) { prefs.customTime = it; if (it && prefs.ctH < 0) { prefs.ctH = 12; prefs.ctM = 0 }; onChange() })
        col.addView(fields(ctx, listOf(
            Triple(T.t("HORA", "HOUR"), if (prefs.ctH >= 0) prefs.ctH.toString() else "", 2),
            Triple(T.t("MIN", "MIN"), if (prefs.ctM >= 0) prefs.ctM.toString() else "", 2))) { i, v ->
            if (i == 0) prefs.ctH = v else prefs.ctM = v
            if (prefs.ctH >= 0) prefs.customTime = true
            onChange()
        })

        val wm = LinearLayout(ctx)
        wm.orientation = LinearLayout.VERTICAL
        wm.addView(label(ctx, T.t("Marca de agua (texto)", "Watermark (text)"), 13.5f))
        val et = EditText(ctx)
        et.setText(prefs.watermark)
        et.setSingleLine(true)
        et.setTextColor(C_TEXT)
        et.setHintTextColor(C_DIM)
        et.hint = T.t("vacío = sin marca", "empty = none")
        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { prefs.watermark = s?.toString() ?: ""; onChange() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        wm.addView(et, lp(MATCH, WRAP))
        col.addView(block(ctx, wm))
        col.addView(choice(ctx, T.t("Dónde va la marca", "Watermark position"), listOf(T.t("ABAJO", "BOTTOM"), T.t("CENTRO", "CENTER")), prefs.wmPos) { prefs.wmPos = it; onChange() })
        col.addView(choice(ctx, T.t("Diseño (en el centro)", "Design (centered)"), listOf(T.t("CLÁSICO", "CLASSIC"), T.t("ELEGANTE", "ELEGANT"), T.t("NEÓN", "NEON"), "VHS"), prefs.wmStyle) { prefs.wmStyle = it; onChange() })
        return col
    }
}

/** Capa que dibuja el sello sobre la imagen que muestra el editor (vista previa en vivo). */
class StampOverlay(ctx: Context, private val target: android.widget.ImageView, private val prefs: Prefs) : android.view.View(ctx) {
    var cam: Cam? = null
    var show = true

    override fun onDraw(c: android.graphics.Canvas) {
        val cm = cam ?: return
        if (!show || !Stamp.active(cm, prefs)) return
        val dr = target.drawable ?: return
        val iw = dr.intrinsicWidth; val ih = dr.intrinsicHeight
        if (iw <= 0 || ih <= 0 || width <= 0 || height <= 0) return
        val k = Math.min(width.toFloat() / iw, height.toFloat() / ih)
        val w = (iw * k).toInt(); val h = (ih * k).toInt()
        c.save()
        c.translate((width - w) / 2f, (height - h) / 2f)
        c.clipRect(0f, 0f, w.toFloat(), h.toFloat())
        Stamp.draw(c, w, h, cm, prefs, false, false)
        c.restore()
    }
}
