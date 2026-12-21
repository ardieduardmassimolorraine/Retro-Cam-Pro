package com.retrocam.app

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/*
 * Emulación de audio por cámara (Kotlin puro). Cada cámara tiene su propia "voz": respuesta del micrófono
 * (filtros), reducción de muestreo y bits, ecualización característica, saturación, control automático de
 * ganancia (AGC) con bombeo y siseo que sube en los silencios, compresor, sala, viento, zumbido de red,
 * chasquidos de película y caídas de cinta. Procesa PCM de 16 bits mono, en bloques.
 */

/** Carácter de una cámara. Todos los valores en 0 = sin efecto. */
class Voice(
    val lowDb: Float = 0f, val lowHz: Float = 200f,          // repisa de graves
    val peakHz: Float = 1500f, val peakDb: Float = 0f, val peakQ: Float = 1f,   // resonancia del micrófono
    val highDb: Float = 0f, val highHz: Float = 4500f,       // repisa de agudos (aire / apagado)
    val clip: Float = 0f,        // 0 = saturación suave, 1 = recorte duro
    val agc: Float = .5f,        // 0..1 control automático de ganancia
    val agcRelease: Float = 1.2f, // segundos: corto = bombeo evidente
    val hissPre: Boolean = false, // el siseo entra antes del AGC (sube en los silencios)
    val gate: Float = 0f,        // puerta de ruido (corta los silencios, estilo webcam)
    val verb: Float = 0f, val verbDecay: Float = .5f,        // sala
    val wind: Float = 0f,        // ráfagas de viento graves
    val crackle: Float = 0f,     // chasquidos (película / placa)
    val dropout: Float = 0f,     // caídas de cinta por segundo
    val level: Float = 1f,       // volumen final
    val pitch: Float = 1f,       // 1 = normal; <1 baja el tono de forma estable (voz poseída)
    val dream: Boolean = false   // cadena de ensueño: lejano, difuso, flotando
)

object Voices {
    private val m = HashMap<String, Voice>()
    private val dflt = Voice()

    init {
        /* celulares y juguetes: estrechos, nasales, saturados */
        m["nokia"] = Voice(peakHz = 1900f, peakDb = 7f, peakQ = 1.3f, highDb = -6f, clip = .75f, agc = .95f, agcRelease = .25f, gate = .02f, level = 1.1f)
        m["flip06"] = Voice(peakHz = 2100f, peakDb = 6f, peakQ = 1.1f, highDb = -7f, lowDb = -4f, lowHz = 300f, clip = .6f, agc = 1f, agcRelease = .3f, gate = .015f, level = 1.05f)
        m["droid10"] = Voice(peakHz = 1500f, peakDb = 3f, peakQ = .9f, highDb = -3f, lowDb = -2f, lowHz = 200f, clip = .8f, agc = .9f, agcRelease = .35f, gate = .01f, level = 1.1f)
        m["toycam"] = Voice(peakHz = 2000f, peakDb = 8f, peakQ = 1.4f, highDb = -8f, lowDb = -6f, lowHz = 400f, clip = .85f, agc = 1f, agcRelease = .25f, gate = .02f, level = 1.0f)
        m["dream"] = Voice(lowDb = -2f, lowHz = 180f, highDb = -9f, highHz = 2800f, agc = .55f, agcRelease = 1.6f, level = .95f, dream = true)
        m["phone05"] = Voice(peakHz = 2300f, peakDb = 8f, peakQ = 1.2f, highDb = -5f, clip = .6f, agc = 1f, agcRelease = .3f, gate = .015f, level = 1.1f)
        m["mini"] = Voice(peakHz = 2600f, peakDb = 9f, peakQ = 1.5f, clip = 1f, agc = 1f, agcRelease = .2f, level = 1.15f)
        m["fisheye"] = Voice(lowDb = 5f, lowHz = 320f, peakHz = 1400f, peakDb = 5f, highDb = -7f, clip = .4f, agc = .9f, agcRelease = .35f, verb = .08f, verbDecay = .2f)
        m["webcam"] = Voice(lowDb = 4f, lowHz = 400f, peakHz = 900f, peakDb = 4f, highDb = -4f, agc = .9f, agcRelease = .4f, gate = .05f, verb = .14f, verbDecay = .25f)
        m["flip"] = Voice(peakHz = 2800f, peakDb = 4f, highDb = -1f, clip = .2f, agc = .85f, agcRelease = .7f)
        /* digitales compactas: más vivas y limpias */
        m["digicam"] = Voice(highDb = 4f, highHz = 5000f, peakHz = 3200f, peakDb = 2f, agc = .5f, agcRelease = 1f, level = 1.05f)
        m["school"] = Voice(highDb = 5f, highHz = 4500f, peakHz = 2800f, peakDb = 3f, clip = .35f, agc = .75f, agcRelease = .6f, wind = .12f)
        m["street"] = Voice(lowDb = 3f, lowHz = 150f, peakHz = 2400f, peakDb = 3f, clip = .5f, agc = .85f, agcRelease = .45f, wind = .55f)
        m["cyber"] = Voice(highDb = 3f, peakHz = 3000f, peakDb = 4f, clip = .3f, agc = .8f, agcRelease = .5f)
        m["easy"] = Voice(highDb = 2f, peakHz = 2500f, peakDb = 2f, agc = .6f, agcRelease = .9f)
        m["newcam"] = Voice(highDb = 6f, highHz = 4000f, lowDb = 1f, peakHz = 3500f, peakDb = 2f, agc = .25f, agcRelease = 1.5f, verb = .07f, verbDecay = .3f, level = 1.05f)
        m["ccd"] = Voice(peakHz = 2200f, peakDb = 5f, highDb = -2f, clip = .3f, agc = .8f, agcRelease = .6f, hissPre = true)
        m["ccdz"] = Voice(peakHz = 2600f, peakDb = 4f, highDb = 3f, highHz = 5000f, clip = .2f, agc = .7f, agcRelease = .7f)
        m["lowcon"] = Voice(lowDb = 2f, peakHz = 1600f, peakDb = -2f, highDb = -3f, agc = .4f, agcRelease = 1.2f)
        /* camcorders de cinta: cálidos, con siseo que respira */
        m["minidv"] = Voice(highDb = 3f, highHz = 5000f, lowDb = 1f, agc = .7f, agcRelease = .9f, hissPre = true)
        m["hi8"] = Voice(lowDb = 3f, lowHz = 220f, highDb = -3f, highHz = 4500f, agc = .85f, agcRelease = .8f, hissPre = true, dropout = .05f)
        m["vhs"] = Voice(lowDb = 3f, lowHz = 200f, peakHz = 1100f, peakDb = 2f, highDb = -6f, highHz = 4500f, clip = .15f, agc = .95f, agcRelease = .6f, hissPre = true, dropout = .22f, verb = .05f, verbDecay = .2f)
        m["vhsreal"] = Voice(lowDb = 4f, lowHz = 180f, peakHz = 1300f, peakDb = 2f, highDb = -5f, highHz = 5000f, agc = .95f, agcRelease = .5f, hissPre = true, dropout = .08f, wind = .1f)
        m["found"] = Voice(lowDb = 4f, lowHz = 160f, peakHz = 1800f, peakDb = 3f, highDb = -5f, clip = .6f, agc = 1f, agcRelease = .3f, hissPre = true, dropout = .18f, wind = .3f, verb = .12f, verbDecay = .35f)
        m["lost"] = Voice(level = .78f, lowDb = 2f, highDb = -10f, highHz = 3000f, agc = .8f, agcRelease = .8f, verb = .3f, verbDecay = .6f, hissPre = true)
        m["backrooms"] = Voice(lowDb = 6f, lowHz = 120f, highDb = -6f, highHz = 3500f, agc = .6f, agcRelease = 1.5f, verb = .42f, verbDecay = .85f, hissPre = true)
        m["night"] = Voice(peakHz = 1000f, peakDb = 5f, highDb = -4f, clip = .3f, agc = .95f, agcRelease = .35f, hissPre = true, gate = .03f)
        m["broken"] = Voice(peakHz = 2000f, peakDb = 6f, clip = 1f, agc = 1f, agcRelease = .15f, crackle = .5f, dropout = .6f, level = 1.15f)
        m["cctv"] = Voice(lowDb = -4f, peakHz = 2600f, peakDb = 6f, highDb = -3f, clip = .3f, agc = 1f, agcRelease = .2f, gate = .04f, hissPre = true)
        /* película y época: mate, con chasquidos y wow */
        m["film8"] = Voice(lowDb = 4f, lowHz = 230f, highDb = -8f, highHz = 3500f, agc = 0f, crackle = .5f, level = 1.1f)
        m["bnfilm"] = Voice(lowDb = 3f, lowHz = 230f, highDb = -6f, highHz = 4000f, agc = 0f, crackle = .35f)
        m["daguerre"] = Voice(peakHz = 1500f, peakDb = 7f, peakQ = 1.4f, highDb = -10f, agc = .6f, crackle = 1f, dropout = .15f, level = 1.15f)
        m["brownie"] = Voice(peakHz = 1600f, peakDb = 6f, peakQ = 1.3f, highDb = -9f, agc = .6f, crackle = .85f, dropout = .12f, level = 1.15f)
        m["newsreel"] = Voice(peakHz = 1500f, peakDb = 8f, peakQ = 1.2f, highDb = -9f, clip = .4f, agc = .8f, agcRelease = .4f, crackle = .8f, level = 1.1f)
        m["noir"] = Voice(lowDb = 2f, peakHz = 1200f, peakDb = 4f, highDb = -6f, agc = .7f, crackle = .45f, verb = .1f, verbDecay = .3f)
        m["techni"] = Voice(lowDb = 3f, highDb = 2f, highHz = 4500f, agc = .5f, crackle = .3f, verb = .1f, verbDecay = .35f)
        m["kodak65"] = Voice(lowDb = 3f, highDb = -4f, agc = .5f, crackle = .2f)
        /* oscuras: apagadas, atmosféricas */
        m["moody"] = Voice(level = .85f, lowDb = 4f, lowHz = 180f, highDb = -8f, highHz = 3500f, agc = .5f, agcRelease = 1.5f, verb = .3f, verbDecay = .65f)
        m["ember"] = Voice(lowDb = 5f, lowHz = 200f, highDb = -6f, agc = .5f, verb = .22f, verbDecay = .55f)
        m["midnight"] = Voice(level = .85f, lowDb = 3f, highDb = -9f, highHz = 3200f, agc = .6f, verb = .32f, verbDecay = .7f)
        /* instantáneas y varios */
        m["instant"] = Voice(peakHz = 2200f, peakDb = 3f, highDb = -2f, agc = .6f)
        m["dispo"] = Voice(peakHz = 2400f, peakDb = 6f, highDb = -4f, clip = .5f, agc = .8f, agcRelease = .5f, crackle = .12f, level = 1.1f)
        m["gb"] = Voice(peakHz = 2800f, peakDb = 7f, peakQ = 1.5f, clip = 1f, agc = 1f, agcRelease = .2f, level = 1.1f)
        /* terror */
        m["infernal"] = Voice(lowDb = 9f, lowHz = 110f, peakHz = 700f, peakDb = 4f, highDb = -8f, highHz = 3500f, clip = .8f, agc = 1f, agcRelease = 2.2f, hissPre = true, dropout = .3f, verb = .5f, verbDecay = .9f, wind = .35f, crackle = .15f)
        m["cursed"] = Voice(lowDb = 5f, peakHz = 1200f, peakDb = 4f, highDb = -7f, clip = .55f, agc = 1f, agcRelease = 1.6f, hissPre = true, dropout = .6f, verb = .3f, verbDecay = .7f, crackle = .15f)
        m["sotano"] = Voice(lowDb = 6f, lowHz = 100f, peakHz = 900f, peakDb = 3f, highDb = -9f, highHz = 3000f, agc = 1f, agcRelease = 2f, hissPre = true, gate = .02f, verb = .45f, verbDecay = .85f, wind = .25f)
        m["poseida"] = Voice(lowDb = 3f, lowHz = 160f, peakHz = 1800f, peakDb = 4f, highDb = -5f, clip = .5f, agc = .9f, agcRelease = 1.1f, verb = .28f, verbDecay = .65f, pitch = .8f)
        m["seance"] = Voice(peakHz = 1400f, peakDb = 7f, peakQ = 1.3f, highDb = -10f, agc = .7f, agcRelease = 1.4f, crackle = 1f, dropout = .25f, verb = .35f, verbDecay = .75f, wind = .15f)
    }

    fun get(id: String): Voice = m[id] ?: dflt
}

private class Biquad(type: Int, fc: Double, sr: Double, q: Double, gainDb: Double = 0.0) {
    private val b0: Double; private val b1: Double; private val b2: Double
    private val a1: Double; private val a2: Double
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

    /* type: 0 pasa-altos, 1 pasa-bajos, 2 pico, 3 repisa graves, 4 repisa agudos */
    init {
        val f = min(fc, sr * .45)
        val w0 = 2.0 * PI * f / sr
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val A = 10.0.pow(gainDb / 40.0)
        var nb0: Double; var nb1: Double; var nb2: Double; var na0: Double; var na1: Double; var na2: Double
        when (type) {
            0 -> { nb0 = (1 + cw) / 2; nb1 = -(1 + cw); nb2 = (1 + cw) / 2; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha }
            1 -> { nb0 = (1 - cw) / 2; nb1 = 1 - cw; nb2 = (1 - cw) / 2; na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha }
            2 -> { nb0 = 1 + alpha * A; nb1 = -2 * cw; nb2 = 1 - alpha * A; na0 = 1 + alpha / A; na1 = -2 * cw; na2 = 1 - alpha / A }
            3 -> {
                val s = 2 * sqrt(A) * alpha
                nb0 = A * ((A + 1) - (A - 1) * cw + s); nb1 = 2 * A * ((A - 1) - (A + 1) * cw); nb2 = A * ((A + 1) - (A - 1) * cw - s)
                na0 = (A + 1) + (A - 1) * cw + s; na1 = -2 * ((A - 1) + (A + 1) * cw); na2 = (A + 1) + (A - 1) * cw - s
            }
            else -> {
                val s = 2 * sqrt(A) * alpha
                nb0 = A * ((A + 1) + (A - 1) * cw + s); nb1 = -2 * A * ((A - 1) + (A + 1) * cw); nb2 = A * ((A + 1) + (A - 1) * cw - s)
                na0 = (A + 1) - (A - 1) * cw + s; na1 = 2 * ((A - 1) - (A + 1) * cw); na2 = (A + 1) - (A - 1) * cw - s
            }
        }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
    }

    fun p(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

/** Comb con amortiguación (para la sala). */
private class Comb(val len: Int, val g: Double, val damp: Double) {
    val buf = DoubleArray(len); var i = 0; var lp = 0.0
    fun p(x: Double): Double {
        val y = buf[i]
        lp = y * (1 - damp) + lp * damp
        buf[i] = x + lp * g
        i++; if (i >= len) i = 0
        return y
    }
}

private class AllPass(val len: Int, val g: Double) {
    val buf = DoubleArray(len); var i = 0
    fun p(x: Double): Double {
        val b = buf[i]
        val y = -x + b
        buf[i] = x + b * g
        i++; if (i >= len) i = 0
        return y
    }
}


/** Ensueño: sonido lejano y difuso (pre-retardo + cola larga muy oscura + coro lento), no una simple reverb seca. */
private class DreamFx(sr: Int) {
    private val s = sr / 44100.0
    private val pre = DoubleArray((.045 * sr).toInt() + 2); private var pw = 0
    private val combs = arrayOf(
        Comb((1687 * s).toInt(), .89, .62), Comb((1931 * s).toInt(), .89, .62), Comb((2113 * s).toInt(), .88, .62),
        Comb((2371 * s).toInt(), .88, .62), Comb((2617 * s).toInt(), .87, .62), Comb((2903 * s).toInt(), .87, .62))
    private val aps = arrayOf(AllPass((556 * s).toInt(), .55), AllPass((441 * s).toInt(), .55), AllPass((341 * s).toInt(), .55), AllPass((225 * s).toInt(), .55))
    private val wetLp = Biquad(1, 2300.0, sr.toDouble(), .7)
    private val wetHp = Biquad(0, 220.0, sr.toDouble(), .7)
    private val ch = DoubleArray(4096); private var cw = 0
    private val sr_ = sr
    private var t = 0L
    fun p(x: Double): Double {
        /* coro/vibrato muy lento: la voz flota */
        ch[cw] = x
        val d = (.011 + .0045 * sin(2.0 * PI * .27 * t / sr_) + .002 * sin(2.0 * PI * .61 * t / sr_)) * sr_
        var rp = cw - d
        while (rp < 0) rp += ch.size
        val i0 = rp.toInt() % ch.size; val i1 = (i0 + 1) % ch.size
        val fr = rp - Math.floor(rp)
        val dry = ch[i0] * (1 - fr) + ch[i1] * fr
        cw = (cw + 1) % ch.size
        t++
        /* pre-retardo y cola */
        pre[pw] = dry
        val pr = (pw + 1) % pre.size
        val xin = pre[pr]
        pw = (pw + 1) % pre.size
        var w = 0.0
        for (c in combs) w += c.p(xin)
        w *= .13
        for (a in aps) w = a.p(w)
        w = wetHp.p(wetLp.p(w))
        return tanh(dry * .5 + w * 1.7)
    }
}

/** Cambio de tono estable con dos cabezas y fundido (sin saltos): ratio < 1 baja el tono. */
private class PitchShift(private val ratio: Double, sr: Int) {
    private val size = 8192
    private val mask = size - 1
    private val buf = DoubleArray(size)
    private val win = min(3000.0, sr * .06)
    private var w = 0
    private var phase = 0.0

    private fun read(d: Double): Double {
        var rp = w - d
        while (rp < 0) rp += size
        val i0 = rp.toInt() and mask
        val i1 = (i0 + 1) and mask
        val fr = rp - Math.floor(rp)
        return buf[i0] * (1 - fr) + buf[i1] * fr
    }

    fun p(x: Double): Double {
        buf[w] = x
        val dA = phase
        var dB = phase + win / 2
        if (dB >= win) dB -= win
        val sA = sin(PI * dA / win); val sB = sin(PI * dB / win)
        val y = read(dA + 2) * sA * sA + read(dB + 2) * sB * sB
        phase += (1.0 - ratio)
        if (phase >= win) phase -= win
        if (phase < 0) phase += win
        w = (w + 1) and mask
        return y
    }
}

class AudioFx(cam: Cam, level: Int, private val sr: Int, private val err: Int = 0) {
    private val prof = cam.audio
    private val v = Voices.get(cam.id)
    private val rnd = Random(System.nanoTime())
    private val rate: Double
    private val bits: Int
    private val hp: Biquad
    private val lp: Biquad
    private val post: Biquad
    private val eqLow: Biquad?
    private val eqPeak: Biquad?
    private val eqHigh: Biquad?
    private val windLp = Biquad(1, 180.0, sr.toDouble(), .7)
    private val dreamFx: DreamFx? = if (v.dream) DreamFx(sr) else null
    private val shifter: PitchShift? = if (v.pitch != 1f) PitchShift(v.pitch.toDouble(), sr) else null
    private val drive: Double
    private val norm: Double
    private val step: Double
    private val lv: Double
    private val hissK: Double
    private val fxK: Double

    private var holdPhase = 1.0
    private var held = 0.0
    private var env = 0.0
    private var rms = 0.0
    private var agcG = 1.0
    private var gateG = 1.0
    private var t = 0L
    private var crk = 0.0
    private var dropLeft = 0
    private var dropTotal = 1

    private val wowBuf = DoubleArray(4096)
    private var wowW = 0

    private val combs: Array<Comb>
    private val aps: Array<AllPass>

    init {
        val kf: Double; val kb: Int; val kd: Double; val kr: Double
        when (level) {
            1 -> { kf = 1.7; kb = 3; kd = .5; kr = 1.9; hissK = .45; fxK = .55 }
            3 -> { kf = .78; kb = -2; kd = 1.45; kr = .72; hissK = 2.0; fxK = 1.7 }
            else -> { kf = 1.15; kb = 1; kd = .85; kr = 1.2; hissK = 1.0; fxK = 1.0 }
        }
        rate = max(5500.0, min(sr.toDouble(), prof.rate * kr))
        bits = max(7, min(16, prof.bits + kb))
        val lpF = min(prof.lp * kf, rate / 2.1)
        hp = Biquad(0, prof.hp.toDouble(), sr.toDouble(), .7)
        lp = Biquad(1, lpF, sr.toDouble(), .7)
        post = Biquad(1, min(lpF * 1.05, rate / 2.1), sr.toDouble(), .7)
        /* el carácter de cada micrófono se exagera para que se note al instante al cambiar de cámara */
        val eqK = 1.7f
        fun gdb(x: Float): Double = (x * eqK).coerceIn(-16f, 16f).toDouble()
        eqLow = if (v.lowDb != 0f) Biquad(3, v.lowHz.toDouble(), sr.toDouble(), .8, gdb(v.lowDb)) else null
        eqPeak = if (v.peakDb != 0f) Biquad(2, v.peakHz.toDouble(), sr.toDouble(), v.peakQ.toDouble(), gdb(v.peakDb)) else null
        eqHigh = if (v.highDb != 0f) Biquad(4, min(v.highHz.toDouble(), lpF * .9), sr.toDouble(), .8, gdb(v.highDb)) else null
        drive = max(.3, (prof.drive + v.clip * .6) * kd)
        norm = tanh(drive)
        step = min(1.0, rate / sr)
        lv = 2.0.pow((bits - 1).toDouble())
        val s = sr / 44100.0
        val dec = v.verbDecay.toDouble()
        val g = .62 + .33 * dec
        combs = arrayOf(Comb((1557 * s).toInt(), g, .35), Comb((1617 * s).toInt(), g, .35), Comb((1491 * s).toInt(), g, .35), Comb((1422 * s).toInt(), g, .35))
        aps = arrayOf(AllPass((225 * s).toInt(), .5), AllPass((556 * s).toInt(), .5))
    }

    /** Procesa n muestras en sitio. */
    fun process(buf: ShortArray, n: Int) {
        val thDb = if (prof.agc) -24.0 else -12.0
        val kneeW = if (prof.agc) 30.0 else 20.0
        val slope = if (prof.agc) 1.0 / 3.0 else 1.0 / 2.0
        val linT = 10.0.pow(thDb / 20.0)
        val kneeDb = thDb + kneeW
        val kneeT = 10.0.pow(kneeDb / 20.0)
        val kK = -Math.log(slope) / (kneeT - linT)
        val yKneeDb = 20.0 * Math.log10(linT + (1.0 - Math.exp(-kK * (kneeT - linT))) / kK)
        val makeup = if (prof.agc) 1.152 else 1.051
        val attack = 1.0 - Math.exp(-1.0 / (.01 * sr))
        val release = Math.exp(-1.0 / (.3 * sr))
        val wow = prof.wow.toDouble() * (if (fxK > 1.0) 1.3 else if (fxK < 1.0) .6 else 1.0)
        val hiss = prof.hiss.toDouble() * hissK * .5
        val rmsA = 1.0 - Math.exp(-1.0 / (.06 * sr))
        val agcAtk = Math.exp(-1.0 / (.04 * sr))
        val agcRel = Math.exp(-1.0 / (max(.05, v.agcRelease.toDouble()) * sr))
        val agcMix = v.agc.toDouble()
        val target = .16
        val maxG = 5.0 + 7.0 * agcMix
        val verbMix = (v.verb * (if (fxK > 1.0) 1.15 else if (fxK < 1.0) .6 else 1.0)).toDouble()
        val windAmp = v.wind.toDouble() * fxK
        val crackP = v.crackle.toDouble() * fxK * 0.00012 * (when (err) { 0 -> .3; 1 -> .5; 2 -> .8; else -> 1.0 })
        val dropRate = v.dropout.toDouble() * fxK / sr * (when (err) { 0 -> 0.0; 1 -> .3; 2 -> .6; else -> 1.0 })
        val gate = v.gate.toDouble()
        for (i in 0 until n) {
            var x = buf[i] / 32768.0
            x = hp.p(x)
            x = lp.p(x)
            /* reducción de muestreo (retención) + bits */
            holdPhase += step
            if (holdPhase >= 1.0) {
                holdPhase -= 1.0
                held = Math.round(x * lv) / lv
            }
            x = post.p(held)
            /* respuesta característica del micrófono */
            if (eqLow != null) x = eqLow.p(x)
            if (eqPeak != null) x = eqPeak.p(x)
            if (eqHigh != null) x = eqHigh.p(x)
            /* saturación: suave o recorte duro */
            val sat = tanh(x * drive) / norm
            x = if (v.clip > 0f) { val hard = (x * drive).coerceIn(-1.0, 1.0); sat * (1 - v.clip * .8) + hard * (v.clip * .8) } else sat
            /* siseo previo al AGC: sube en los silencios, como en las camcorders de cinta */
            if (v.hissPre && hiss > 0.0) x += (rnd.nextDouble() * 2 - 1) * hiss
            /* control automático de ganancia */
            val a2 = x * x
            rms += (a2 - rms) * rmsA
            if (agcMix > 0.0) {
                val cur = max(sqrt(rms), .03) + 1e-5
                val want = (target / cur).coerceIn(.35, maxG)
                agcG = if (want < agcG) want + (agcG - want) * agcAtk else want + (agcG - want) * agcRel
                x *= 1.0 + (agcG - 1.0) * agcMix
            }
            /* puerta de ruido */
            if (gate > 0.0) {
                val open = if (sqrt(rms) > gate * .5) 1.0 else .12
                gateG += (open - gateG) * (if (open > gateG) .01 else .0006)
                x *= gateG
            }
            /* compresor: misma curva de saturación exponencial que el compresor del navegador (web) */
            val ax = abs(x)
            env = if (ax > env) env + (ax - env) * attack else env * release
            if (env > linT) {
                val s2 = if (env < kneeT) linT + (1.0 - Math.exp(-kK * (env - linT))) / kK
                         else 10.0.pow((yKneeDb + slope * (20.0 * Math.log10(env) - kneeDb)) / 20.0)
                x *= s2 / env
            }
            x *= makeup
            /* sala */
            if (verbMix > 0.0) {
                var w = 0.0
                for (c in combs) w += c.p(x)
                w *= .25
                for (ap in aps) w = ap.p(w)
                x += w * verbMix * 2.2
            }
            if (dreamFx != null) x = dreamFx.p(x)
            /* tono bajo estable */
            if (shifter != null) x = shifter.p(x)
            /* wow: retardo modulado */
            if (wow > 0.0) {
                wowBuf[wowW] = x
                val d = (.01 + wow * sin(2.0 * PI * .5 * t / sr)) * sr
                var rp = wowW - d
                while (rp < 0) rp += wowBuf.size
                val i0 = rp.toInt() % wowBuf.size
                val i1 = (i0 + 1) % wowBuf.size
                val fr = rp - Math.floor(rp)
                x = wowBuf[i0] * (1 - fr) + wowBuf[i1] * fr
                wowW = (wowW + 1) % wowBuf.size
            }
            /* viento: ráfagas graves */
            if (windAmp > 0.0) {
                val gust = .5 + .5 * sin(2.0 * PI * (.23 * t / sr) + 1.3 * sin(2.0 * PI * .07 * t / sr))
                x += windLp.p((rnd.nextDouble() * 2 - 1) * 1.6) * windAmp * .35 * gust * gust
            }
            /* chasquidos de película / placa */
            if (crackP > 0.0) {
                if (rnd.nextDouble() < crackP) crk = (rnd.nextDouble() * 2 - 1) * (.12 + rnd.nextDouble() * .35)
                x += crk
                crk *= .62
            }
            /* caídas de cinta */
            if (dropRate > 0.0) {
                if (dropLeft <= 0 && rnd.nextDouble() < dropRate) { dropTotal = (sr * (.02 + rnd.nextDouble() * .09)).toInt(); dropLeft = dropTotal }
                if (dropLeft > 0) {
                    val ph = dropLeft.toDouble() / dropTotal
                    val depth = sin(PI * ph)
                    x = x * (1 - .85 * depth) + (rnd.nextDouble() * 2 - 1) * .05 * depth
                    dropLeft--
                }
            }
            if (!v.hissPre && hiss > 0.0) x += (rnd.nextDouble() * 2 - 1) * hiss
            if (prof.hum > 0f) {
                val ph = 2.0 * PI * t / sr
                x += prof.hum * hissK * (sin(ph * 60) + .5 * sin(ph * 120) + .25 * sin(ph * 180))
            }
            x *= v.level
            val ax2 = abs(x)
            if (ax2 > .92) x = (if (x < 0) -1.0 else 1.0) * (.92 + .08 * tanh((ax2 - .92) / .08))
            t++
            val o = Math.round(x * 32767.0).coerceIn(-32768L, 32767L)
            buf[i] = o.toInt().toShort()
        }
    }
}
