package com.retrocam.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Traducción mínima ES/EN: t("texto en español", "english text"). */
object T {
    @Volatile var en = false
    fun t(es: String, e: String): String = if (en) e else es
}

class Preset(val name: String, val adj: Adj, val ev: Float)

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("retrocam", Context.MODE_PRIVATE)

    var lang: String
        get() = sp.getString("lang", null) ?: (if (Locale.getDefault().language == "es") "es" else "en")
        set(v) { sp.edit().putString("lang", v).apply() }
    var camId: String
        get() = sp.getString("cam", "digicam") ?: "digicam"
        set(v) { sp.edit().putString("cam", v).apply() }
    var level: Int
        get() = sp.getInt("level", 2)
        set(v) { sp.edit().putInt("level", v).apply() }
    var ev: Float
        get() = sp.getFloat("ev", 0f)
        set(v) { sp.edit().putFloat("ev", v).apply() }
    var sound: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) { sp.edit().putBoolean("sound", v).apply() }
    var osd: Boolean
        get() = sp.getBoolean("osd", true)
        set(v) { sp.edit().putBoolean("osd", v).apply() }
    var eraDate: Boolean
        get() = sp.getBoolean("eraDate", true)
        set(v) { sp.edit().putBoolean("eraDate", v).apply() }
    /** Contenido del sello: 0 fecha, 1 fecha y hora, 2 solo hora. */
    var stampContent: Int
        get() = sp.getInt("stampContent", 0)
        set(v) { sp.edit().putInt("stampContent", v).apply() }
    /** Estilo: 0 AUTO, 1 DIGITAL, 2 VHS, 3 CAM (REC), 4 LCD, 5 LIMPIO. */
    var stampStyle: Int
        get() = sp.getInt("stampStyle", 0)
        set(v) { sp.edit().putInt("stampStyle", v).apply() }
    /** Posición: 0 abajo der., 1 abajo izq., 2 arriba der., 3 arriba izq. */
    var stampPos: Int
        get() = sp.getInt("stampPos", 0)
        set(v) { sp.edit().putInt("stampPos", v).apply() }
    /** Formato de fecha: 0 DD MM AAAA, 1 'AA MM DD, 2 MES DD AAAA, 3 DD/MM/AAAA, 4 AAAA.MM.DD. */
    var stampFmt: Int
        get() = sp.getInt("stampFmt", 0)
        set(v) { sp.edit().putInt("stampFmt", v).apply() }
    /** Tamaño: 0 pequeño, 1 normal, 2 grande. */
    var stampSize: Int
        get() = sp.getInt("stampSize", 1)
        set(v) { sp.edit().putInt("stampSize", v).apply() }
    var dateStamp: Boolean
        get() = sp.getBoolean("dateStamp", false)
        set(v) { sp.edit().putBoolean("dateStamp", v).apply() }
    /** Errores de video antiguo: cada uno se activa por separado (apagados por defecto) y comparten una intensidad. */
    var errTear: Boolean
        get() = sp.getBoolean("errTear", false)
        set(v) { sp.edit().putBoolean("errTear", v).apply() }
    var errDust: Boolean
        get() = sp.getBoolean("errDust", false)
        set(v) { sp.edit().putBoolean("errDust", v).apply() }
    var errFlick: Boolean
        get() = sp.getBoolean("errFlick", false)
        set(v) { sp.edit().putBoolean("errFlick", v).apply() }
    /** 0..100 */
    var errAmt: Int
        get() = sp.getInt("errAmt", 60)
        set(v) { sp.edit().putInt("errAmt", v).apply() }
    var grid: Boolean
        get() = sp.getBoolean("grid", false)
        set(v) { sp.edit().putBoolean("grid", v).apply() }
    /** true = conservar el audio original del teléfono (sin el sonido de la cámara). */
    var origAudio: Boolean
        get() = sp.getBoolean("origAudio", false)
        set(v) { sp.edit().putBoolean("origAudio", v).apply() }

    /** Secciones de Ajustes que el usuario dejó abiertas. */
    var openSecs: Set<String>
        get() = sp.getStringSet("openSecs", emptySet()) ?: emptySet()
        set(v) { sp.edit().putStringSet("openSecs", HashSet(v)).apply() }

    /** Pantalla de la cámara VHS REAL (TBC, SP, hora y fecha): se puede encender o apagar. */
    var vhsOsd: Boolean
        get() = sp.getBoolean("vhsOsd", true)
        set(v) { sp.edit().putBoolean("vhsOsd", v).apply() }

    /** Fecha y hora propias para el sello (en vez de las de hoy). */
    var customDate: Boolean
        get() = sp.getBoolean("customDate", false)
        set(v) { sp.edit().putBoolean("customDate", v).apply() }
    var cdD: Int get() = sp.getInt("cdD", 0); set(v) { sp.edit().putInt("cdD", v).apply() }
    var cdM: Int get() = sp.getInt("cdM", 0); set(v) { sp.edit().putInt("cdM", v).apply() }
    var cdY: Int get() = sp.getInt("cdY", 0); set(v) { sp.edit().putInt("cdY", v).apply() }
    var customTime: Boolean
        get() = sp.getBoolean("customTime", false)
        set(v) { sp.edit().putBoolean("customTime", v).apply() }
    var ctH: Int get() = sp.getInt("ctH", -1); set(v) { sp.edit().putInt("ctH", v).apply() }
    var ctM: Int get() = sp.getInt("ctM", -1); set(v) { sp.edit().putInt("ctM", v).apply() }

    var realSize: Boolean
        get() = sp.getBoolean("realSize", false)
        set(v) { sp.edit().putBoolean("realSize", v).apply() }
    var extraNoise: Boolean
        get() = sp.getBoolean("extraNoise", false)
        set(v) { sp.edit().putBoolean("extraNoise", v).apply() }
    var mirror: Boolean
        get() = sp.getBoolean("mirror", true)
        set(v) { sp.edit().putBoolean("mirror", v).apply() }
    /** Marca de agua: 0 = abajo, 1 = centro con diseño. */
    var wmPos: Int
        get() = sp.getInt("wmPos", 0)
        set(v) { sp.edit().putInt("wmPos", v).apply() }
    /** Diseño de la marca de agua centrada: 0 clásico, 1 elegante, 2 neón, 3 título VHS. */
    var wmStyle: Int
        get() = sp.getInt("wmStyle", 1)
        set(v) { sp.edit().putInt("wmStyle", v).apply() }

    var watermark: String
        get() = sp.getString("watermark", "") ?: ""
        set(v) { sp.edit().putString("watermark", v).apply() }
    var png: Boolean
        get() = sp.getBoolean("png", false)
        set(v) { sp.edit().putBoolean("png", v).apply() }
    var timer: Int
        get() = sp.getInt("timer", 0)
        set(v) { sp.edit().putInt("timer", v).apply() }
    /** Cámaras favoritas (ids separados por coma). */
    var favs: Set<String>
        get() = (sp.getString("favs", "") ?: "").split(",").filter { it.isNotEmpty() }.toSet()
        set(v) { sp.edit().putString("favs", v.joinToString(",")).apply() }
    fun toggleFav(id: String): Boolean {
        val s = favs.toMutableSet()
        val on = if (s.contains(id)) { s.remove(id); false } else { s.add(id); true }
        favs = s
        return on
    }
    /** Fotos seguidas por disparo: 0 = una sola; 3, 5, 8, 10, 20. */
    var burst: Int
        get() = sp.getInt("burst", 0)
        set(v) { sp.edit().putInt("burst", v).apply() }
    /** 0 = OFF, 1 = AUTO, 2 = ON */
    var flash: Int
        get() = sp.getInt("flash", 0)
        set(v) { sp.edit().putInt("flash", v).apply() }
    var front: Boolean
        get() = sp.getBoolean("front", false)
        set(v) { sp.edit().putBoolean("front", v).apply() }

    fun loadAdj(): Adj = Adj(
        sp.getFloat("adj_b", 1f), sp.getFloat("adj_c", 1f), sp.getFloat("adj_s", 1f),
        sp.getFloat("adj_t", 0f), sp.getFloat("adj_sh", 0f)
    )
    fun saveAdj(a: Adj) {
        sp.edit().putFloat("adj_b", a.b).putFloat("adj_c", a.c).putFloat("adj_s", a.s)
            .putFloat("adj_t", a.t).putFloat("adj_sh", a.sh).apply()
    }

    fun loadPresets(): MutableList<Preset> {
        val out = ArrayList<Preset>()
        try {
            val arr = JSONArray(sp.getString("presets", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Preset(o.getString("n"),
                    Adj(o.getDouble("b").toFloat(), o.getDouble("c").toFloat(), o.getDouble("s").toFloat(),
                        o.getDouble("t").toFloat(), o.getDouble("sh").toFloat()),
                    o.getDouble("ev").toFloat()))
            }
        } catch (e: Exception) { }
        return out
    }
    fun savePresets(l: List<Preset>) {
        val arr = JSONArray()
        for (p in l) {
            val o = JSONObject()
            o.put("n", p.name); o.put("b", p.adj.b.toDouble()); o.put("c", p.adj.c.toDouble()); o.put("s", p.adj.s.toDouble())
            o.put("t", p.adj.t.toDouble()); o.put("sh", p.adj.sh.toDouble()); o.put("ev", p.ev.toDouble())
            arr.put(o)
        }
        sp.edit().putString("presets", arr.toString()).apply()
    }
}

/** Ajustes rápidos integrados (los mismos que la versión web). */
object BuiltinPresets {
    class P(val es: String, val en: String, val adj: Adj, val ev: Float)
    private val base = listOf(
        P("RESTABLECER", "RESET", Adj(1f, 1f, 1f, 0f, 0f), 0f),
        P("OSCURO", "DARK", Adj(.85f, 1.12f, .85f, -.15f, -.3f), 0f),
        P("VIBRANTE", "VIVID", Adj(1.05f, 1.1f, 1.45f, .1f, 0f), 0f),
        P("FRÍO", "COOL", Adj(1f, 1f, 1.05f, -.5f, 0f), 0f),
        P("CÁLIDO", "WARM", Adj(1.03f, 1f, 1.05f, .5f, .05f), 0f),
        P("DESVANECIDO", "FADED", Adj(1.06f, .85f, .78f, 0f, .35f), 0f),
        P("HORROR", "HORROR", Adj(.82f, 1.18f, .55f, -.35f, -.2f), -.75f),
        P("BACKROOMS", "BACKROOMS", Adj(1.02f, .9f, .6f, .45f, .15f), -.25f),
        P("RECUERDO", "MEMORY", Adj(1.05f, .88f, .8f, .35f, .3f), .25f),
        P("NOCHE", "NIGHT", Adj(.9f, 1.1f, .7f, -.45f, .1f), -1f),
        P("VERANO", "SUMMER", Adj(1.08f, 1.1f, 1.3f, .3f, 0f), .25f),
        P("CINE", "CINEMA", Adj(.95f, 1.2f, .85f, -.1f, -.15f), -.25f)
    )
    /** Los ajustes se exageran un poco para que se noten bien sobre cualquier cámara. */
    val all = base.map { q ->
        if (q.es == "RESTABLECER") q else {
            fun k(v: Float, lo: Float, hi: Float) = (1f + (v - 1f) * 1.45f).coerceIn(lo, hi)
            P(q.es, q.en, Adj(k(q.adj.b, .6f, 1.4f), k(q.adj.c, .6f, 1.5f), k(q.adj.s, 0f, 2f),
                (q.adj.t * 1.45f).coerceIn(-1f, 1f), (q.adj.sh * 1.45f).coerceIn(-1f, 1f)), (q.ev * 1.3f).coerceIn(-2f, 2f))
        }
    }
}

val CATS = listOf(
    "all" to ("TODAS" to "ALL"), "foto" to ("FOTO" to "PHOTO"), "video" to ("VIDEO" to "VIDEO"),
    "cel" to ("CELULAR" to "PHONE"), "old" to ("ANTIGUAS" to "VINTAGE"), "found" to ("ENCONTRADAS" to "FOUND"),
    "film" to ("PELÍCULA" to "FILM"), "terror" to ("TERROR" to "HORROR"), "fav" to ("FAVORITAS" to "FAVORITES")
)

/** Cámaras de una sección (TODAS / una categoría / FAVORITAS). */
fun camsIn(cat: String, favs: Set<String>): List<Cam> =
    Cams.all.filter { cat == "all" || (cat == "fav" && it.id in favs) || it.cat == cat }

/** Nombre con estrella si es favorita. */
fun camTitle(c: Cam, favs: Set<String>): String = (if (c.id in favs) "★ " else "") + (if (T.en) c.nameEn else c.name)
