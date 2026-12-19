package com.retrocam.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

const val C_BG = 0xFF0B0B0E.toInt()
const val C_PANEL = 0xF70E0E12.toInt()
const val C_CHIP = 0x14FFFFFF
const val C_TEXT = 0xFFF4F3EF.toInt()
const val C_DIM = 0xFF9BA0AA.toInt()
const val C_ACC = 0xFF9CB4D8.toInt()
const val C_REC = 0xFFFF4B4B.toInt()
const val C_GLASS = 0x0FFFFFFF
const val C_GLASS2 = 0x1FFFFFFF
const val C_LINE = 0x17FFFFFF
const val C_LINE2 = 0x2EFFFFFF
const val C_GREEN = 0xFF5FD08A.toInt()

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + .5f).toInt()

fun roundBg(color: Int, radiusDp: Int, ctx: Context, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable {
    val g = GradientDrawable()
    g.setColor(color)
    g.cornerRadius = ctx.dp(radiusDp).toFloat()
    if (strokeDp > 0) g.setStroke(ctx.dp(strokeDp), strokeColor)
    return g
}

fun label(ctx: Context, text: String, sp: Float = 13f, color: Int = C_TEXT, bold: Boolean = false): TextView {
    val t = TextView(ctx)
    t.text = text
    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    t.setTextColor(color)
    if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    return t
}

/** Botón-píldora de texto (estilo cristal de la versión web). Seleccionado: fondo claro o color de la cámara. */
fun chip(ctx: Context, text: String, selected: Boolean, accent: Int = C_TEXT, onClick: () -> Unit): TextView {
    val t = label(ctx, text, 11f, if (selected) 0xFF0B0B0E.toInt() else C_DIM, true)
    t.letterSpacing = .05f
    t.gravity = Gravity.CENTER
    t.setPadding(ctx.dp(13), ctx.dp(8), ctx.dp(13), ctx.dp(8))
    t.background = if (selected) roundBg(accent, 100, ctx, accent, 1) else roundBg(C_GLASS, 100, ctx, C_LINE, 1)
    t.setOnClickListener { onClick() }
    return t
}

/** Fondo de cristal redondeado. */
fun glass(ctx: Context, radiusDp: Int = 100, fill: Int = C_GLASS, stroke: Int = C_LINE): GradientDrawable =
    roundBg(fill, radiusDp, ctx, stroke, 1)

fun icon(ctx: Context, res: Int, sizeDp: Int = 20, color: Int = C_TEXT): android.widget.ImageView {
    val v = android.widget.ImageView(ctx)
    v.setImageResource(res)
    v.setColorFilter(color)
    v.layoutParams = ViewGroup.LayoutParams(ctx.dp(sizeDp), ctx.dp(sizeDp))
    return v
}

fun lp(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): LinearLayout.LayoutParams {
    val p = LinearLayout.LayoutParams(w, h)
    p.setMargins(l, t, r, b)
    return p
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun hScroll(ctx: Context, row: LinearLayout): HorizontalScrollView {
    val s = HorizontalScrollView(ctx)
    s.isHorizontalScrollBarEnabled = false
    s.addView(row, ViewGroup.LayoutParams(WRAP, WRAP))
    return s
}

fun hRow(ctx: Context): LinearLayout {
    val r = LinearLayout(ctx)
    r.orientation = LinearLayout.HORIZONTAL
    r.gravity = Gravity.CENTER_VERTICAL
    return r
}

/** Barra deslizante con etiqueta y valor; valores en pasos enteros mapeados a [min,max]. */
fun slider(
    ctx: Context, name: String, min: Float, max: Float, step: Float, value: Float,
    fmt: (Float) -> String, onChange: (Float) -> Unit
): LinearLayout {
    val box = LinearLayout(ctx)
    box.orientation = LinearLayout.VERTICAL
    box.setPadding(0, ctx.dp(4), 0, ctx.dp(2))
    val top = hRow(ctx)
    val n = label(ctx, name, 11f, C_DIM, true)
    val v = label(ctx, fmt(value), 11f, C_ACC, true)
    top.addView(n, lp(0, WRAP).also { it.weight = 1f })
    top.addView(v)
    val sb = SeekBar(ctx)
    val steps = Math.round((max - min) / step)
    sb.max = steps
    sb.progress = Math.round((value - min) / step).coerceIn(0, steps)
    sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            val x = min + p * step
            v.text = fmt(x)
            if (fromUser) onChange(x)
        }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
    box.addView(top, lp(MATCH, WRAP))
    box.addView(sb, lp(MATCH, WRAP))
    box.tag = sb
    return box
}

fun View.setSliderValue(min: Float, step: Float, value: Float) {
    val sb = this.tag as? SeekBar ?: return
    sb.progress = Math.round((value - min) / step).coerceIn(0, sb.max)
}
