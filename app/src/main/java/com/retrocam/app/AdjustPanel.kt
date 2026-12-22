package com.retrocam.app

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/** Panel de ajustes: ajustes rápidos, presets propios, niveles de degradación, EV/brillo/contraste/etc. */
class AdjustPanel(
    private val ctx: Context,
    private val prefs: Prefs,
    private val fx: Fx,
    private val compact: Boolean = false,
    private val onChange: () -> Unit
) {
    val root = LinearLayout(ctx)

    init {
        root.orientation = LinearLayout.VERTICAL
        if (compact) root.setPadding(0, 0, 0, ctx.dp(8)) else root.setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(14))
        build()
    }

    private fun persist() {
        prefs.saveAdj(fx.adj)
        prefs.ev = fx.ev
        prefs.level = fx.level
        onChange()
    }

    private fun apply(a: Adj, ev: Float) {
        fx.adj.set(a)
        fx.ev = ev
        persist()
        build()
    }

    private fun build() {
        root.removeAllViews()
        if (!compact) root.addView(label(ctx, T.t("AJUSTES RÁPIDOS", "QUICK ADJUST"), 12f, C_TEXT, true))

        val rowP = hRow(ctx)
        for (p in BuiltinPresets.all) {
            rowP.addView(chip(ctx, T.t(p.es, p.en), same(p.adj, p.ev)) { apply(p.adj, p.ev) }, lp(WRAP, WRAP, 0, 0, ctx.dp(6), 0))
        }
        root.addView(hScroll(ctx, rowP), lp(MATCH, WRAP, 0, ctx.dp(6), 0, ctx.dp(4)))

        /* presets propios: valen para TODAS las cámaras */
        val mine = prefs.loadPresets()
        val rowM = hRow(ctx)
        rowM.addView(chip(ctx, T.t("+ GUARDAR AJUSTE", "+ SAVE PRESET"), true) { askName() }, lp(WRAP, WRAP, 0, 0, ctx.dp(6), 0))
        for ((i, p) in mine.withIndex()) {
            val c = chip(ctx, p.name, same(p.adj, p.ev)) { apply(p.adj, p.ev) }
            c.setOnLongClickListener {
                AlertDialog.Builder(ctx)
                    .setMessage(T.t("¿Borrar \"${p.name}\"?", "Delete \"${p.name}\"?"))
                    .setPositiveButton(T.t("Borrar", "Delete")) { _, _ ->
                        val l = prefs.loadPresets(); if (i < l.size) l.removeAt(i); prefs.savePresets(l); build()
                    }
                    .setNegativeButton(T.t("Cancelar", "Cancel"), null).show()
                true
            }
            rowM.addView(c, lp(WRAP, WRAP, 0, 0, ctx.dp(6), 0))
        }
        root.addView(hScroll(ctx, rowM), lp(MATCH, WRAP, 0, 0, 0, ctx.dp(6)))
        if (mine.isNotEmpty()) root.addView(label(ctx, T.t("Mantén pulsado un ajuste propio para borrarlo", "Long-press your own preset to delete it"), 10f, C_DIM))

        if (!compact) {
            root.addView(label(ctx, T.t("DEGRADACIÓN", "DEGRADATION"), 11f, C_DIM, true), lp(WRAP, WRAP, 0, ctx.dp(8), 0, ctx.dp(4)))
            val lv = hRow(ctx)
            val names = listOf(T.t("SUAVE", "SOFT"), T.t("MEDIO", "MEDIUM"), T.t("FUERTE", "STRONG"))
            for (i in 1..3) {
                lv.addView(chip(ctx, names[i - 1], fx.level == i) { fx.level = i; persist(); build() }, lp(0, WRAP, 0, 0, ctx.dp(6), 0).also { it.weight = 1f })
            }
            root.addView(lv, lp(MATCH, WRAP))
            root.addView(ErrorsPanel.build(ctx, prefs, fx, C_ACC) { onChange() }, lp(MATCH, WRAP, 0, ctx.dp(12), 0, ctx.dp(4)))
        }

        val a = fx.adj
        root.addView(slider(ctx, "EV", -2f, 2f, .25f, fx.ev, { String.format("%+.2f", it) }) { fx.ev = it; persist() })
        root.addView(slider(ctx, T.t("BRILLO", "BRIGHTNESS"), .6f, 1.4f, .02f, a.b, { String.format("%.2f", it) }) { a.b = it; persist() })
        root.addView(slider(ctx, T.t("CONTRASTE", "CONTRAST"), .6f, 1.5f, .02f, a.c, { String.format("%.2f", it) }) { a.c = it; persist() })
        root.addView(slider(ctx, T.t("SATURACIÓN", "SATURATION"), 0f, 2f, .05f, a.s, { String.format("%.2f", it) }) { a.s = it; persist() })
        root.addView(slider(ctx, T.t("TEMPERATURA", "TEMPERATURE"), -1f, 1f, .05f, a.t, { String.format("%+.2f", it) }) { a.t = it; persist() })
        root.addView(slider(ctx, T.t("SOMBRAS", "SHADOWS"), -1f, 1f, .05f, a.sh, { String.format("%+.2f", it) }) { a.sh = it; persist() })
    }

    private fun same(a: Adj, ev: Float): Boolean {
        val c = fx.adj
        return Math.abs(a.b - c.b) < .005f && Math.abs(a.c - c.c) < .005f && Math.abs(a.s - c.s) < .005f &&
            Math.abs(a.t - c.t) < .005f && Math.abs(a.sh - c.sh) < .005f && Math.abs(ev - fx.ev) < .005f
    }

    private fun askName() {
        val et = EditText(ctx)
        et.hint = T.t("Nombre del ajuste", "Preset name")
        et.setSingleLine(true)
        AlertDialog.Builder(ctx)
            .setTitle(T.t("Guardar ajuste actual", "Save current adjustment"))
            .setView(et)
            .setPositiveButton(T.t("Guardar", "Save")) { _, _ ->
                val n = et.text.toString().trim().ifEmpty { T.t("Mi ajuste", "My preset") }
                val l = prefs.loadPresets()
                l.add(Preset(n, fx.adj.copy(), fx.ev))
                prefs.savePresets(l)
                Toast.makeText(ctx, T.t("Ajuste guardado: ", "Preset saved: ") + n, Toast.LENGTH_SHORT).show()
                build()
            }
            .setNegativeButton(T.t("Cancelar", "Cancel"), null)
            .show()
    }
}

/** Hoja inferior con fondo redondeado que contiene cualquier vista. */
fun showSheet(ctx: Context, content: android.view.View, heightFraction: Float = 0f, dim: Float = .45f): Dialog {
    val d = Dialog(ctx)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val sv = ScrollView(ctx)
    sv.background = roundBg(C_PANEL, 18, ctx)
    sv.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
    d.setContentView(sv)
    d.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setGravity(Gravity.BOTTOM)
        val h = if (heightFraction > 0f) (ctx.resources.displayMetrics.heightPixels * heightFraction).toInt() else WindowManager.LayoutParams.WRAP_CONTENT
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, h)
        w.setDimAmount(dim)
        if (dim <= 0f) w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }
    d.show()
    return d
}
