package com.retrocam.app

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/*
 * Degradación de audio por cámara (Kotlin puro): pasa-altos, pasa-bajos, reducción de frecuencia
 * de muestreo + bits (aliasing real), saturación, compresor/AGC, siseo, zumbido de red y "wow" de cinta.
 * Procesa PCM de 16 bits mono, en bloques.
 */
private class Biquad(lowpass: Boolean, fc: Double, sr: Double, q: Double) {
    private val b0: Double; private val b1: Double; private val b2: Double
    private val a1: Double; private val a2: Double
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

    init {
        val f = min(fc, sr * .45)
        val w0 = 2.0 * PI * f / sr
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha
        if (lowpass) {
            b0 = (1.0 - cw) / 2.0 / a0; b1 = (1.0 - cw) / a0; b2 = (1.0 - cw) / 2.0 / a0
        } else {
            b0 = (1.0 + cw) / 2.0 / a0; b1 = -(1.0 + cw) / a0; b2 = (1.0 + cw) / 2.0 / a0
        }
        a1 = -2.0 * cw / a0
        a2 = (1.0 - alpha) / a0
    }

    fun p(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

class AudioFx(private val prof: AudioProfile, level: Int, private val sr: Int) {
    private val rnd = Random()
    private val rate: Double
    private val bits: Int
    private val hp: Biquad
    private val lp: Biquad
    private val post: Biquad
    private val drive: Double
    private val norm: Double
    private val step: Double
    private val lv: Double

    private var holdPhase = 1.0
    private var held = 0.0
    private var env = 0.0
    private var t = 0L

    private val wowBuf = DoubleArray(4096)
    private var wowW = 0

    init {
        val kf: Double; val kb: Int; val kd: Double; val kr: Double
        when (level) {
            1 -> { kf = 1.3; kb = 2; kd = .7; kr = 1.4 }
            3 -> { kf = 1.0; kb = 0; kd = 1.0; kr = 1.0 }
            else -> { kf = 1.15; kb = 1; kd = .8; kr = 1.2 }
        }
        rate = max(6000.0, min(sr.toDouble(), prof.rate * kr))
        bits = max(8, min(16, prof.bits + kb))
        val lpF = min(prof.lp * kf, rate / 2.1)
        hp = Biquad(false, prof.hp.toDouble(), sr.toDouble(), .7)
        lp = Biquad(true, lpF, sr.toDouble(), .7)
        post = Biquad(true, min(lpF * 1.05, rate / 2.1), sr.toDouble(), .7)
        drive = max(.3, prof.drive * kd)
        norm = tanh(drive)
        step = min(1.0, rate / sr)
        lv = Math.pow(2.0, (bits - 1).toDouble())
    }

    /** Procesa n muestras en sitio. */
    fun process(buf: ShortArray, n: Int) {
        val thDb = if (prof.agc) -24.0 else -12.0
        val kneeW = if (prof.agc) 30.0 else 20.0
        val slope = if (prof.agc) 1.0 / 3.0 else 1.0 / 2.0
        val linT = Math.pow(10.0, thDb / 20.0)
        val kneeDb = thDb + kneeW
        val kneeT = Math.pow(10.0, kneeDb / 20.0)
        val kK = -Math.log(slope) / (kneeT - linT)
        val yKneeDb = 20.0 * Math.log10(linT + (1.0 - Math.exp(-kK * (kneeT - linT))) / kK)
        val makeup = if (prof.agc) 1.152 else 1.051
        val attack = 1.0 - Math.exp(-1.0 / (.01 * sr))
        val release = Math.exp(-1.0 / (.3 * sr))
        val wow = prof.wow.toDouble()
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
            /* saturación */
            x = tanh(x * drive) / norm
            /* compresor: misma curva de saturación exponencial que el compresor del navegador (web) */
            val ax = abs(x)
            env = if (ax > env) env + (ax - env) * attack else env * release
            if (env > linT) {
                val sat = if (env < kneeT) linT + (1.0 - Math.exp(-kK * (env - linT))) / kK
                          else Math.pow(10.0, (yKneeDb + slope * (20.0 * Math.log10(env) - kneeDb)) / 20.0)
                x *= sat / env
            }
            x *= makeup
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
            if (prof.hiss > 0f) x += (rnd.nextDouble() * 2 - 1) * prof.hiss
            if (prof.hum > 0f) {
                val ph = 2.0 * PI * t / sr
                x += prof.hum * (sin(ph * 60) + .5 * sin(ph * 120) + .25 * sin(ph * 180))
            }
            t++
            val o = Math.round(x * 32767.0).coerceIn(-32768L, 32767L)
            buf[i] = o.toInt().toShort()
        }
    }
}
