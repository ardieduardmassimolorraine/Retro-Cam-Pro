package com.retrocam.app

import android.content.Context
import android.content.res.ColorStateList
import android.widget.LinearLayout
import androidx.appcompat.widget.SwitchCompat

/** Copia los errores guardados en las preferencias al motor de imagen. */
fun Fx.loadErrors(p: Prefs) {
    errTear = p.errTear
    errDust = p.errDust
    errFlick = p.errFlick
    errAmt = p.errAmt / 100f
}

fun Prefs.audioErr(): Int = if (!(errTear || errDust || errFlick)) 0 else if (errAmt < 34) 1 else if (errAmt < 67) 2 else 3

/**
 * Errores de video antiguo: tres interruptores que se pueden combinar y una barra de intensidad (como un volumen).
 * Todo apagado = imagen limpia.
 */
object ErrorsPanel {
    fun build(ctx: Context, prefs: Prefs, fx: Fx, accent: Int, onChange: () -> Unit): LinearLayout {
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.addView(label(ctx, T.t("Errores de video antiguo", "Old-video glitches"), 14.5f))
        box.addView(label(ctx, T.t("Actívalos juntos o por separado. Todo apagado = imagen limpia.", "Mix them freely. All off = clean image."), 10.5f, C_DIM), lp(WRAP, WRAP, 0, ctx.dp(2), 0, ctx.dp(6)))

        fun sw(text: String, v: Boolean, set: (Boolean) -> Unit) {
            val r = hRow(ctx)
            r.addView(label(ctx, text, 13f), lp(0, WRAP).also { it.weight = 1f })
            val s = SwitchCompat(ctx)
            s.isChecked = v
            s.thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(accent, 0xFFCCCCCC.toInt()))
            s.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf((accent and 0x00FFFFFF) or 0x66000000, 0x33FFFFFF))
            s.setOnCheckedChangeListener { _, b -> set(b); onChange() }
            r.addView(s)
            box.addView(r, lp(MATCH, WRAP, 0, ctx.dp(2), 0, ctx.dp(2)))
        }
        sw(T.t("Cortes y desplazamientos de imagen", "Image tears and shifts"), prefs.errTear) { prefs.errTear = it; fx.errTear = it }
        sw(T.t("Manchitas y rayas", "Specks and scratches"), prefs.errDust) { prefs.errDust = it; fx.errDust = it }
        sw(T.t("Parpadeos de luz", "Light flicker"), prefs.errFlick) { prefs.errFlick = it; fx.errFlick = it }
        box.addView(slider(ctx, T.t("Intensidad", "Intensity"), 0f, 100f, 5f, prefs.errAmt.toFloat(), { "${it.toInt()}%" }) {
            prefs.errAmt = it.toInt()
            fx.errAmt = it / 100f
            onChange()
        }, lp(MATCH, WRAP, 0, ctx.dp(4), 0, 0))
        return box
    }
}
