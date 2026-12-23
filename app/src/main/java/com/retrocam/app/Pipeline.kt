package com.retrocam.app

import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/*
 * Motor de imagen de RetroCam (Kotlin puro, sin dependencias de Android).
 * Es el port directo de sensorPass() del HTML: tono, saturación, tinte, ganancia, negro levantado,
 * virado de color, ajustes del usuario, grano de película, escaneo, fugas de luz, viñeteo,
 * aberración cromática, ojo de pez, exposición automática lenta, nitidez de fábrica,
 * compresión por bloques YCbCr, ruido, paleta Game Boy y resplandor de lente.
 * Los píxeles son ARGB (Int), como los de Bitmap.getPixels().
 */

class Adj(var b: Float = 1f, var c: Float = 1f, var s: Float = 1f, var t: Float = 0f, var sh: Float = 0f) {
    fun isDefault() = b == 1f && c == 1f && s == 1f && t == 0f && sh == 0f
    fun set(o: Adj) { b = o.b; c = o.c; s = o.s; t = o.t; sh = o.sh }
    fun copy() = Adj(b, c, s, t, sh)
}

/** Parámetros que el usuario puede cambiar en vivo. */
class Fx(
    var level: Int = 2,
    var ev: Float = 0f,
    val adj: Adj = Adj(),
    var extraNoise: Boolean = false,
    var flashLive: Boolean = false,
    /** Errores de video antiguo (todos apagados por defecto): cortes/desplazamientos, manchitas/rayas, parpadeos. */
    var errTear: Boolean = false,
    var errDust: Boolean = false,
    var errFlick: Boolean = false,
    /** Intensidad de los errores activados, 0..1. */
    var errAmt: Float = .6f
) {
    /** Nivel (0..3) que usa el audio para sus caídas y chasquidos: 0 si no hay ningún error activado. */
    fun audioErr(): Int = if (!(errTear || errDust || errFlick)) 0 else if (errAmt < .34f) 1 else if (errAmt < .67f) 2 else 3
}

object Lvl {
    fun res(l: Int) = when (l) { 1 -> 1.4f; 3 -> .66f; else -> 1.12f }
    fun blk(l: Int) = when (l) { 1 -> .3f; 3 -> 1.9f; else -> .85f }
    fun noise(l: Int) = when (l) { 1 -> .14f; 3 -> .95f; else -> .38f }
}

private val GB_BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
private val GB_PAL = arrayOf(intArrayOf(15, 56, 15), intArrayOf(48, 98, 48), intArrayOf(139, 172, 15), intArrayOf(155, 188, 15))

private class Speck(val x: Int, val y: Int, val w: Int, val h: Int, val a: Float, val dark: Boolean)

class Pipeline {
    private val rnd = Random()
    private val nt = FloatArray(65536).also { for (i in it.indices) it[i] = rnd.nextFloat() - .5f }

    private var vigKey = ""
    private var vigLUT = FloatArray(0)
    private var fishKey = ""
    private var fishLUT = IntArray(0)
    private var specks: List<Speck> = emptyList()
    private var specksKey = ""

    private var tmp = IntArray(0)
    private var ghostBuf = IntArray(0)
    private var copyBuf = IntArray(0)
    private var sharpBuf = IntArray(0)
    private var bloomA = IntArray(0)

    /** Multiplicador de exposición automática (lento, con rebote). */
    var aeM = 1f

    private var evtK = 1f
    var evtGlitch = false
        private set
    private var evtUntil = 0L
    private var evtNext = 0L

    companion object {
        fun dims(cam: Cam, land: Boolean, level: Int): IntArray {
            val k = if (cam.pix) 1f else Lvl.res(level)
            val w = max(64, Math.round(cam.w * k / 2f) * 2)
            val h = max(64, Math.round(cam.h * k / 2f) * 2)
            return if (land) intArrayOf(h, w) else intArrayOf(w, h)
        }

        /** Opción "tamaño real": las fotos salen con los megapíxeles reales de cada cámara (Nokia 0.3 MP, etc.). */
        @Volatile var realSize = false

        private fun realMp(cam: Cam): Float? =
            Regex("([0-9]+(?:[.,][0-9]+)?)\\s*MP").find(cam.mp)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()

        /** Tamaño final de la foto guardada. */
        fun outSize(cam: Cam, land: Boolean): IntArray {
            var pw = cam.outW
            var ph = Math.round(cam.outW.toFloat() * cam.h / cam.w)
            val mp = if (realSize) realMp(cam) else null
            if (mp != null) {
                val area = mp.coerceIn(.1f, 12f) * 1_000_000f
                val w = Math.sqrt((area * cam.w / cam.h).toDouble()).toFloat()
                pw = Math.round(w / 2f) * 2
                ph = Math.round(w * cam.h / cam.w / 2f) * 2
            }
            return if (land) intArrayOf(ph, pw) else intArrayOf(pw, ph)
        }

        /** Tamaño del video: como las cámaras reales (lado corto ~ vs px). */
        fun vidSize(cam: Cam, land: Boolean): IntArray {
            val o = outSize(cam, land)
            val k = min(1f, cam.vs.toFloat() / min(o[0], o[1]))
            return intArrayOf(Math.round(o[0] * k / 2f) * 2, Math.round(o[1] * k / 2f) * 2)
        }

        fun dateText(cam: Cam, eraDate: Boolean, d: Int, m: Int, y: Int): String {
            val yr = if (eraDate) cam.yr else y
            return String.format("%02d %02d %d", d, m, yr)
        }
    }

    private fun cl(v: Float): Int = if (v < 0f) 0 else if (v > 255f) 255 else (v + .5f).toInt()

    /* ------------------------------------------------------------------ */
    /* Muestreo de la imagen fuente → resolución de la cámara emulada      */
    /* ------------------------------------------------------------------ */
    /**
     * src: ARGB de tamaño sw×sh. rot: grados horarios para dejar la imagen derecha (0/90/180/270).
     * Recorte tipo "cover" con zoom y espejo opcional. Supermuestreo de 4 puntos.
     */
    fun sample(src: IntArray, sw: Int, sh: Int, rot: Int, mirror: Boolean, zoom: Float, W: Int, H: Int, out: IntArray) {
        val side = rot == 90 || rot == 270
        val ew = (if (side) sh else sw).toFloat()
        val eh = (if (side) sw else sh).toFloat()
        val scale = max(W / ew, H / eh) * max(1f, zoom)
        val inv = 1f / scale
        val o = .25f * inv
        val hx = W / 2f
        val hy = H / 2f
        val offX = ew / 2f
        val offY = eh / 2f
        val maxX = sw - 1
        val maxY = sh - 1
        Par.rows(H) { y0, y1 ->
        for (y in y0 until y1) {
            val vBase = (y + .5f - hy) * inv + offY
            for (x in 0 until W) {
                var uBase = (x + .5f - hx) * inv + offX
                if (mirror) uBase = ew - uBase
                var ar = 0; var ag = 0; var ab = 0
                for (k in 0 until 4) {
                    val du = if ((k and 1) == 0) -o else o
                    val dv = if ((k and 2) == 0) -o else o
                    val u = uBase + du
                    val v = vBase + dv
                    var sx: Float
                    var sy: Float
                    when (rot) {
                        90 -> { sx = v; sy = sh - u }
                        180 -> { sx = sw - u; sy = sh - v }
                        270 -> { sx = sw - v; sy = u }
                        else -> { sx = u; sy = v }
                    }
                    var ix = sx.toInt(); var iy = sy.toInt()
                    if (sx < 0f) ix = 0
                    if (sy < 0f) iy = 0
                    if (ix > maxX) ix = maxX
                    if (iy > maxY) iy = maxY
                    val p = src[iy * sw + ix]
                    ar += (p shr 16) and 255; ag += (p shr 8) and 255; ab += p and 255
                }
                out[y * W + x] = (255 shl 24) or ((ar shr 2) shl 16) or ((ag shr 2) shl 8) or (ab shr 2)
            }
        }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Cuadro completo: muestreo → ghost → sensorPass → polvo/flash/glitch */
    /* ------------------------------------------------------------------ */
    fun frame(
        src: IntArray, sw: Int, sh: Int, rot: Int, mirror: Boolean, zoom: Float,
        cam: Cam, land: Boolean, fx: Fx, live: Boolean, out: IntArray
    ): IntArray {
        val d = dims(cam, land, fx.level)
        val W = d[0]; val H = d[1]
        if (tmp.size != W * H) tmp = IntArray(W * H)
        sample(src, sw, sh, rot, mirror, zoom, W, H, tmp)
        return finish(tmp, W, H, cam, fx, live, out)
    }

    /** Aplica el aspecto de la cámara a un cuadro ya en la resolución emulada (W×H). */
    fun finish(px: IntArray, W: Int, H: Int, cam: Cam, fx: Fx, live: Boolean, out: IntArray): IntArray {
        if (live && cam.ghost > 0f) {
            if (ghostBuf.size != W * H) {
                ghostBuf = px.copyOf(W * H)
            } else {
                val g = cam.ghost
                val ig = 1f - g
                for (i in 0 until W * H) {
                    val a = px[i]; val b = ghostBuf[i]
                    val r = (((a shr 16) and 255) * ig + ((b shr 16) and 255) * g).toInt()
                    val gg = (((a shr 8) and 255) * ig + ((b shr 8) and 255) * g).toInt()
                    val bb = ((a and 255) * ig + (b and 255) * g).toInt()
                    ghostBuf[i] = (255 shl 24) or (r shl 16) or (gg shl 8) or bb
                }
            }
            System.arraycopy(ghostBuf, 0, out, 0, W * H)
        } else {
            System.arraycopy(px, 0, out, 0, W * H)
        }
        val now = System.currentTimeMillis()
        if (live) updateEvents(cam, now, fx) else { evtK = 1f; evtGlitch = false }
        val noiseMult = (if (fx.extraNoise) 1.6f else 1f) * Lvl.noise(fx.level)
        sensorPass(out, W, H, cam, fx, noiseMult, true, live)
        if (cam.dust && fx.errDust) drawDust(out, W, H, fx.errAmt)
        if (cam.flashfx > 0f) drawFlashFx(out, W, H, cam.flashfx)
        if (live && fx.errTear && (cam.vhs || evtGlitch)) glitch(out, W, H, cam, fx.errAmt)
        return out
    }

    fun resetGhost() { ghostBuf = IntArray(0) }

    private fun updateEvents(cam: Cam, n: Long, fx: Fx) {
        val t = cam.events
        if (t == null) { evtK = 1f; evtGlitch = false; return }
        if (n > evtNext) {
            evtUntil = n + 120 + (rnd.nextFloat() * 380).toLong()
            evtNext = n + 3500 + (rnd.nextFloat() * 7500).toLong()
        }
        if (n < evtUntil) {
            evtK = if (t == "flicker" && fx.errFlick) 1f - (1f - (.65f + rnd.nextFloat() * .6f)) * (.4f + .6f * fx.errAmt) else 1f
            evtGlitch = fx.errTear
        } else { evtK = 1f; evtGlitch = false }
    }

    /* ------------------------------------------------------------------ */
    private fun buildVig(W: Int, H: Int) {
        vigKey = "${W}x$H"
        vigLUT = FloatArray(W * H)
        val cx = (W - 1) / 2f
        val cy = (H - 1) / 2f
        for (y in 0 until H) for (x in 0 until W) {
            val nx = (x - cx) / cx
            val ny = (y - cy) / cy
            var t = (sqrt(nx * nx + ny * ny) / 1.4142f - .42f) / .58f
            t = if (t < 0f) 0f else if (t > 1f) 1f else t
            vigLUT[y * W + x] = t * t * (3 - 2 * t)
        }
    }

    private fun buildFish(W: Int, H: Int) {
        fishKey = "${W}x$H"
        fishLUT = IntArray(W * H)
        val cx = W / 2f
        val cy = H / 2f
        val maxR = sqrt(cx * cx + cy * cy)
        for (y in 0 until H) for (x in 0 until W) {
            val dx = x - cx
            val dy = y - cy
            val r = sqrt(dx * dx + dy * dy) / maxR
            val f = 1f - .38f * r * r
            var sx = Math.round(cx + dx * f)
            var sy = Math.round(cy + dy * f)
            if (sx < 0) sx = 0
            if (sx > W - 1) sx = W - 1
            if (sy < 0) sy = 0
            if (sy > H - 1) sy = H - 1
            fishLUT[y * W + x] = sy * W + sx
        }
    }

    /* ------------------------------------------------------------------ */
    /* sensorPass                                                          */
    /* ------------------------------------------------------------------ */
    /**
     * Señal de VHS de verdad: la luminancia conserva el detalle con halos (realce de bordes), y el color
     * tiene poco ancho de banda: se difumina en horizontal y llega un poco retrasado.
     */
    private var vhsT = 0

    private fun hsh(a: Int, b: Int, c: Int): Int {
        var h = a * 73856093 xor b * 19349663 xor c * 83492791
        h = h xor (h ushr 13); h *= 1274126177; h = h xor (h ushr 16)
        return h and 0x7fffffff
    }

    private fun vhsPass(d: IntArray, W: Int, H: Int) {
        val t = vhsT++
        val sc = W / 300f
        val k = Math.max(3, W / 30)
        val shift = Math.max(2, W / 80)
        val headY = (H * .935f).toInt()
        val src = d.copyOf(W * H)
        Par.rows(H) { y0, y1 ->
            val yy = FloatArray(W); val uu = FloatArray(W); val vv = FloatArray(W)
            val py = FloatArray(W + 1); val pu = FloatArray(W + 1); val pv = FloatArray(W + 1)
            val ys = FloatArray(W)
            for (y in y0 until y1) {
                val o = y * W
                /* sin corrector de base de tiempo: las líneas se desplazan un poco, más abajo (cabezales) mucho más */
                var off = 1.3f * Math.sin(y * .11 + t * .35).toFloat() + .9f * Math.sin(y * .037 - t * .2).toFloat()
                val hr = hsh(y, t, 1)
                if (hr % 6 == 0) off += (if ((hr shr 8) and 1 == 0) 1.6f else -1.6f)
                if (y >= headY) {
                    val f = (y - headY).toFloat() / Math.max(1, H - headY)
                    off += W * .05f * f * f * (.4f + .6f * Math.sin(t * .9 + y * .5).toFloat()) + ((hsh(y, t, 2) % 9) - 4) * f * sc * 1.5f
                }
                val offI = Math.round(off * sc)
                for (x in 0 until W) {
                    val c = src[o + min(W - 1, max(0, x - offI))]
                    val r = ((c shr 16) and 255).toFloat(); val g = ((c shr 8) and 255).toFloat(); val b = (c and 255).toFloat()
                    val l = .299f * r + .587f * g + .114f * b
                    yy[x] = l; uu[x] = (b - l) * .564f; vv[x] = (r - l) * .713f
                }
                for (x in 0 until W) { ys[x] = (yy[max(0, x - 1)] + 2f * yy[x] + yy[min(W - 1, x + 1)]) * .25f }
                for (x in 0 until W) { py[x + 1] = py[x] + ys[x]; pu[x + 1] = pu[x] + uu[x]; pv[x + 1] = pv[x] + vv[x] }
                val inBand = y >= headY
                val dash = inBand && hsh(y, t, 3) % 4 == 0
                val dx0 = if (dash) hsh(y, t, 4) % W else 0
                val dl = if (dash) W / 30 + hsh(y, t, 5) % (W / 14) else 0
                for (x in 0 until W) {
                    val lo = max(0, x - 3); val hi = min(W - 1, x + 3)
                    val yb = (py[hi + 1] - py[lo]) / (hi - lo + 1)
                    var yo = ys[x] + 1.1f * (ys[x] - yb)
                    val clo = max(0, x - shift - k); val chi = max(clo, min(W - 1, x - shift + k))
                    val cc = (chi - clo + 1).toFloat()
                    var u2 = (pu[chi + 1] - pu[clo]) / cc
                    var v2 = (pv[chi + 1] - pv[clo]) / cc
                    /* ruido de color a franjas, como en las cintas gastadas */
                    val nn = hsh(y, x / 3, t + 7)
                    u2 += ((nn and 255) - 128) * .09f
                    v2 += (((nn shr 8) and 255) - 128) * .09f
                    if (dash && x >= dx0 && x < dx0 + dl) { yo = 232f; u2 *= .2f; v2 *= .2f }
                    var r = yo + v2 / .713f
                    var b = yo + u2 / .564f
                    var g = (yo - .299f * r - .114f * b) / .587f
                    /* bordes laterales oscuros de la cinta */
                    val ex = x.toFloat() / W
                    if (ex < .012f) { val q = .18f + ex / .012f * .82f; r *= q; g *= q; b *= q }
                    else if (ex > .984f) { val q = .1f; r *= q; g *= q; b *= q }
                    else if (ex > .978f) { r += 70f; g += 70f; b += 75f }
                    if (y >= H - 2) { r = 215f + (nn and 31); g = r; b = r }
                    d[o + x] = (255 shl 24) or (cl(r) shl 16) or (cl(g) shl 8) or cl(b)
                }
            }
        }
    }

    private fun sensorPass(d: IntArray, W: Int, H: Int, emu: Cam, fx: Fx, noiseMult: Float, useAe: Boolean, updateAe: Boolean) {
        if (emu.id == "vhsreal") vhsPass(d, W, H)
        val n = W * H
        val needCopy = emu.chroma != 0 || emu.fisheye || emu.bleed != 0
        if (needCopy) {
            if (copyBuf.size != n) copyBuf = IntArray(n)
            System.arraycopy(d, 0, copyBuf, 0, n)
        }
        val copy = copyBuf
        if (emu.fisheye && fishKey != "${W}x$H") buildFish(W, H)

        val A = fx.adj
        val adjOn = !A.isDefault()
        val noiseAmp = emu.noise * noiseMult * 255f
        val sat = emu.sat; val con = emu.con
        val t0 = emu.tint[0]; val t1 = emu.tint[1]; val t2 = emu.tint[2]
        val gain = emu.gain
        val lift = emu.lift
        val liftK = 1f - lift / 255f
        val interlace = emu.scan
        val ev = 2.0.pow((fx.ev / 2f).toDouble()).toFloat() * (if (fx.flashLive) 1.18f else 1f) * (if (useAe) aeM else 1f) * evtK
        val vigK = emu.vig * .8f
        if (vigK > 0f && vigKey != "${W}x$H") buildVig(W, H)
        val vl: FloatArray? = if (vigK > 0f) vigLUT else null
        val leak = emu.leak
        val split = emu.split
        var lsum = 0f
        var lcnt = 0
        val lock = Any()
        val off = rnd.nextInt(65535)
        val film = emu.film; val bw = emu.bw; val bleed = emu.bleed; val chromaS = emu.chroma; val fish = emu.fisheye
        val hasCopy = needCopy

        Par.rows(H) { y0, y1 ->
        var ls = 0f
        var lc = 0
        for (y in y0 until y1) {
            val rowEven = (y and 1) == 0
            for (x in 0 until W) {
                val p = y * W + x
                var r: Float; var g: Float; var b: Float
                if (fish) {
                    val c = copy[fishLUT[p]]
                    r = ((c shr 16) and 255).toFloat(); g = ((c shr 8) and 255).toFloat(); b = (c and 255).toFloat()
                } else if (hasCopy) {
                    if (bleed != 0) {
                        val lx = max(0, x - bleed)
                        val c0 = copy[p]; val c1 = copy[y * W + lx]
                        r = (((c0 shr 16) and 255) + ((c1 shr 16) and 255)) * .5f
                        g = (((c0 shr 8) and 255) + ((c1 shr 8) and 255)) * .5f
                        b = ((c0 and 255) + (c1 and 255)) * .5f
                    } else {
                        val xs = max(0, min(W - 1, x + chromaS))
                        val xb = max(0, min(W - 1, x - chromaS))
                        r = ((copy[y * W + xs] shr 16) and 255).toFloat()
                        g = ((d[p] shr 8) and 255).toFloat()
                        b = (copy[y * W + xb] and 255).toFloat()
                    }
                    if (bleed != 0 && chromaS != 0) {
                        val xs2 = min(W - 1, x + chromaS)
                        r = (r + ((copy[y * W + xs2] shr 16) and 255)) * .5f
                    }
                } else {
                    val c = d[p]
                    r = ((c shr 16) and 255).toFloat(); g = ((c shr 8) and 255).toFloat(); b = (c and 255).toFloat()
                }
                var l = .3f * r + .59f * g + .11f * b
                if ((p and 7) == 0) { ls += l; lc++ }
                r = l + (r - l) * sat; g = l + (g - l) * sat; b = l + (b - l) * sat
                if (bw) { r = l; g = l; b = l }
                r = ((r * ev - 128f) * con + 128f) * t0 * gain
                g = ((g * ev - 128f) * con + 128f) * t1 * gain
                b = ((b * ev - 128f) * con + 128f) * t2 * gain
                if (lift != 0f) { r = r * liftK + lift; g = g * liftK + lift; b = b * liftK + lift }
                if (split != null) {
                    var lw = (.3f * r + .59f * g + .11f * b) / 255f
                    lw = if (lw < 0f) 0f else if (lw > 1f) 1f else lw
                    val sw2 = 1f - lw
                    r += split[0] * sw2 + split[3] * lw
                    g += split[1] * sw2 + split[4] * lw
                    b += split[2] * sw2 + split[5] * lw
                }
                if (adjOn) {
                    r *= A.b; g *= A.b; b *= A.b
                    r = (r - 128f) * A.c + 128f; g = (g - 128f) * A.c + 128f; b = (b - 128f) * A.c + 128f
                    val l2 = .3f * r + .59f * g + .11f * b
                    r = l2 + (r - l2) * A.s; g = l2 + (g - l2) * A.s; b = l2 + (b - l2) * A.s
                    if (A.t != 0f) { r += A.t * 26f; b -= A.t * 26f }
                    if (A.sh != 0f) {
                        val w2 = 1f - min(1f, l2 / 140f)
                        val add = A.sh * 80f * w2
                        r += add; g += add; b += add
                    }
                }
                if (film) {
                    if (nt[(off + p * 13) and 65535] < -.4999f) { r += 55f; g += 50f; b += 40f }
                    if (rowEven) { r *= .98f; g *= .98f; b *= .98f }
                }
                if (interlace && rowEven) { r *= .8f; g *= .8f; b *= .8f }
                if (leak) {
                    val nx = x.toFloat() / W
                    val ny = y.toFloat() / H
                    var tt1 = 1f - sqrt((nx - .08f) * (nx - .08f) + (ny - .12f) * (ny - .12f)) / .5f
                    if (tt1 > 0f) { tt1 *= tt1; r += 95f * tt1; g += 42f * tt1; b += 10f * tt1 }
                    var tt2 = 1f - sqrt((nx - .94f) * (nx - .94f) + (ny - .85f) * (ny - .85f)) / .45f
                    if (tt2 > 0f) { tt2 *= tt2; r += 80f * tt2; g += 18f * tt2; b += 34f * tt2 }
                }
                if (vl != null) { val f = 1f - vigK * vl[p]; r *= f; g *= f; b *= f }
                d[p] = (255 shl 24) or (cl(r) shl 16) or (cl(g) shl 8) or cl(b)
            }
        }
        synchronized(lock) { lsum += ls; lcnt += lc }
        }

        /* Exposición automática lenta */
        if (updateAe && lcnt > 0) {
            val mean = lsum / lcnt
            var want = 118f / max(24f, mean)
            want = if (want < .62f) .62f else if (want > 1.55f) 1.55f else want
            want = 1f + (want - 1f) * emu.aeK
            aeM += (want - aeM) * .07f
        }

        /* Nitidez de fábrica */
        if (emu.sharp > 0f) {
            if (sharpBuf.size != n) sharpBuf = IntArray(n)
            System.arraycopy(d, 0, sharpBuf, 0, n)
            val s = sharpBuf
            val sk = emu.sharp
            Par.rows(H) { y0, y1 ->
            for (y in Math.max(1, y0) until Math.min(H - 1, y1)) {
                for (x in 1 until W - 1) {
                    val i = y * W + x
                    val c = s[i]; val cl2 = s[i - 1]; val cr = s[i + 1]; val cu = s[i - W]; val cd = s[i + W]
                    val r = ((c shr 16) and 255).toFloat(); val g = ((c shr 8) and 255).toFloat(); val b = (c and 255).toFloat()
                    val rr = r + sk * (4f * r - ((cl2 shr 16) and 255) - ((cr shr 16) and 255) - ((cu shr 16) and 255) - ((cd shr 16) and 255))
                    val gg = g + sk * (4f * g - ((cl2 shr 8) and 255) - ((cr shr 8) and 255) - ((cu shr 8) and 255) - ((cd shr 8) and 255))
                    val bb = b + sk * (4f * b - (cl2 and 255) - (cr and 255) - (cu and 255) - (cd and 255))
                    d[i] = (255 shl 24) or (cl(rr) shl 16) or (cl(gg) shl 8) or cl(bb)
                }
            }
            }
        }

        /* Compresión por bloques: la luminancia se conserva y el color se promedia (YCbCr) */
        if (emu.blocky) {
            val B = emu.B
            Par.rows((H + B - 1) / B) { b0, b1 ->
            var by = b0 * B
            val yEnd = min(H, b1 * B)
            while (by < yEnd) {
                var bx = 0
                while (bx < W) {
                    val xe = min(W, bx + B); val ye = min(H, by + B)
                    var cb = 0f; var cr = 0f; var cnt = 0
                    for (yy in by until ye) for (xx in bx until xe) {
                        val c = d[yy * W + xx]
                        val R = ((c shr 16) and 255).toFloat(); val G = ((c shr 8) and 255).toFloat(); val Bc = (c and 255).toFloat()
                        cb += -.169f * R - .331f * G + .5f * Bc
                        cr += .5f * R - .419f * G - .081f * Bc
                        cnt++
                    }
                    cb /= cnt; cr /= cnt
                    for (yy in by until ye) for (xx in bx until xe) {
                        val c = d[yy * W + xx]
                        val R = ((c shr 16) and 255).toFloat(); val G = ((c shr 8) and 255).toFloat(); val Bc = (c and 255).toFloat()
                        val Y = .299f * R + .587f * G + .114f * Bc
                        d[yy * W + xx] = (255 shl 24) or (cl(Y + 1.402f * cr) shl 16) or (cl(Y - .344f * cb - .714f * cr) shl 8) or cl(Y + 1.772f * cb)
                    }
                    bx += B
                }
                by += B
            }
            }
            if (emu.blk > 0f) {
                val BL = 8
                val k = emu.blk * Lvl.blk(fx.level)
                Par.rows((H + BL - 1) / BL) { b0, b1 ->
                var by = b0 * BL
                val yEnd = min(H, b1 * BL)
                while (by < yEnd) {
                    var bx = 0
                    while (bx < W) {
                        val xe = min(W, bx + BL); val ye = min(H, by + BL)
                        var m = 0f; var cnt = 0
                        for (yy in by until ye) for (xx in bx until xe) {
                            val c = d[yy * W + xx]
                            m += ((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255); cnt += 3
                        }
                        m /= cnt
                        for (yy in by until ye) for (xx in bx until xe) {
                            val c = d[yy * W + xx]
                            val R = (c shr 16) and 255; val G = (c shr 8) and 255; val Bc = c and 255
                            val dv = (m - (R + G + Bc) / 3f) * k
                            d[yy * W + xx] = (255 shl 24) or (cl(R + dv) shl 16) or (cl(G + dv) shl 8) or cl(Bc + dv)
                        }
                        bx += BL
                    }
                    by += BL
                }
                }
            }
        }

        /* Grano fino de luminancia */
        if (noiseAmp > 0f) {
            Par.rows(H) { y0, y1 ->
            for (p in y0 * W until y1 * W) {
                val c = d[p]
                val R = (c shr 16) and 255; val G = (c shr 8) and 255; val Bc = c and 255
                val lm = .3f * R + .59f * G + .11f * Bc
                val nz = nt[(off + p * 31) and 65535] * noiseAmp * (1f + (1f - lm / 255f) * .7f)
                d[p] = (255 shl 24) or (cl(R + nz) shl 16) or (cl(G + nz) shl 8) or cl(Bc + nz)
            }
            }
        }

        /* Game Boy: 4 tonos con tramado */
        if (emu.gb) {
            for (y in 0 until H) for (x in 0 until W) {
                val i = y * W + x
                val c = d[i]
                var v = (.299f * ((c shr 16) and 255) + .587f * ((c shr 8) and 255) + .114f * (c and 255)) / 255f
                v = (v - .5f) * 1.25f + .5f
                val t = v * 3f + (GB_BAYER[((y and 3) shl 2) or (x and 3)] / 16f - .47f) * .95f
                val pal = GB_PAL[if (t < .5f) 0 else if (t < 1.5f) 1 else if (t < 2.5f) 2 else 3]
                d[i] = (255 shl 24) or (pal[0] shl 16) or (pal[1] shl 8) or pal[2]
            }
        }

        if (emu.bloom > 0f) bloom(d, W, H, emu.bloom)
    }

    /* Resplandor de lente: los brillos sangran suave (solo cuentan las luces fuertes) */
    private fun bloom(d: IntArray, W: Int, H: Int, amount: Float) {
        val bw = max(16, W shr 2)
        val bh = max(16, H shr 2)
        if (bloomA.size != bw * bh) bloomA = IntArray(bw * bh)
        val fx = W.toFloat() / bw
        val fy = H.toFloat() / bh
        /* reducción por promedio de cajas */
        for (by in 0 until bh) {
            val y0 = (by * fy).toInt(); val y1 = min(H, max(y0 + 1, ((by + 1) * fy).toInt()))
            for (bx in 0 until bw) {
                val x0 = (bx * fx).toInt(); val x1 = min(W, max(x0 + 1, ((bx + 1) * fx).toInt()))
                var r = 0; var g = 0; var b = 0; var c = 0
                for (yy in y0 until y1) for (xx in x0 until x1) {
                    val p = d[yy * W + xx]
                    r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255; c++
                }
                var rr = r / c; var gg = g / c; var bb = b / c
                /* multiply sobre sí mismo dos veces → solo los brillos fuertes pasan */
                rr = rr * rr / 255; gg = gg * gg / 255; bb = bb * bb / 255
                rr = rr * rr / 255; gg = gg * gg / 255; bb = bb * bb / 255
                bloomA[by * bw + bx] = (rr shl 16) or (gg shl 8) or bb
            }
        }
        val alpha = min(1f, amount * 2.2f)
        Par.rows(H) { y0, y1 ->
        for (y in y0 until y1) {
            var sy = (y + .5f) / fy - .5f
            if (sy < 0f) sy = 0f
            val y0 = min(bh - 1, sy.toInt())
            val y1 = min(bh - 1, y0 + 1)
            val wy = sy - y0
            for (x in 0 until W) {
                var sx = (x + .5f) / fx - .5f
                if (sx < 0f) sx = 0f
                val x0 = min(bw - 1, sx.toInt())
                val x1 = min(bw - 1, x0 + 1)
                val wx = sx - x0
                val a = bloomA[y0 * bw + x0]; val b = bloomA[y0 * bw + x1]
                val c = bloomA[y1 * bw + x0]; val dd = bloomA[y1 * bw + x1]
                val w00 = (1 - wx) * (1 - wy); val w10 = wx * (1 - wy); val w01 = (1 - wx) * wy; val w11 = wx * wy
                val sr = (((a shr 16) and 255) * w00 + ((b shr 16) and 255) * w10 + ((c shr 16) and 255) * w01 + ((dd shr 16) and 255) * w11)
                val sg = (((a shr 8) and 255) * w00 + ((b shr 8) and 255) * w10 + ((c shr 8) and 255) * w01 + ((dd shr 8) and 255) * w11)
                val sb = ((a and 255) * w00 + (b and 255) * w10 + (c and 255) * w01 + (dd and 255) * w11)
                val p = d[y * W + x]
                val R = ((p shr 16) and 255).toFloat(); val G = ((p shr 8) and 255).toFloat(); val Bc = (p and 255).toFloat()
                /* screen: 255 - (255-d)(255-s)/255, mezclado con alpha */
                val scR = 255f - (255f - R) * (255f - sr) / 255f
                val scG = 255f - (255f - G) * (255f - sg) / 255f
                val scB = 255f - (255f - Bc) * (255f - sb) / 255f
                d[y * W + x] = (255 shl 24) or (cl(R + (scR - R) * alpha) shl 16) or (cl(G + (scG - G) * alpha) shl 8) or cl(Bc + (scB - Bc) * alpha)
            }
        }
        }
    }

    /* ------------------------------------------------------------------ */
    private fun blendPx(d: IntArray, i: Int, cr: Int, cg: Int, cb: Int, a: Float) {
        val p = d[i]
        val ia = 1f - a
        val r = (((p shr 16) and 255) * ia + cr * a).toInt()
        val g = (((p shr 8) and 255) * ia + cg * a).toInt()
        val b = ((p and 255) * ia + cb * a).toInt()
        d[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun drawDust(d: IntArray, W: Int, H: Int, amt: Float) {
        if (specksKey != "${W}x$H") {
            specksKey = "${W}x$H"
            val l = ArrayList<Speck>()
            for (i in 0 until 34) {
                val hair = rnd.nextFloat() < .2f
                val rr = .7f + rnd.nextFloat() * 1.6f
                val sz = max(1, Math.round(rr))
                l.add(Speck(
                    (rnd.nextFloat() * W).toInt(), (rnd.nextFloat() * H).toInt(),
                    if (hair) 1 else sz, if (hair) (4 + rnd.nextFloat() * 14).toInt() else sz,
                    .25f + rnd.nextFloat() * .45f, rnd.nextFloat() < .35f
                ))
            }
            specks = l
        }
        val nShow = Math.round(6 + amt * 28f).coerceIn(1, specks.size)
        for ((si, s) in specks.withIndex()) {
            if (si >= nShow) break
            val cr = if (s.dark) 0x14 else 0xf2
            val cg = if (s.dark) 0x10 else 0xec
            val cb = if (s.dark) 0x0a else 0xd8
            for (yy in s.y until min(H, s.y + s.h)) for (xx in s.x until min(W, s.x + s.w)) blendPx(d, yy * W + xx, cr, cg, cb, s.a * (.4f + .7f * amt))
        }
        if (rnd.nextFloat() < .08f * amt) {
            val x = (rnd.nextFloat() * W).toInt()
            if (x in 0 until W) for (y in 0 until H) blendPx(d, y * W + x, 0xf2, 0xec, 0xd8, .35f)
        }
    }

    private fun drawFlashFx(d: IntArray, W: Int, H: Int, k: Float) {
        val cx = W / 2f
        val cy = H * .46f
        val R = hypot(W.toFloat(), H.toFloat())
        val r1 = R * .25f
        val r0 = min(W, H) * .22f
        val r2 = R * .6f
        for (y in 0 until H) for (x in 0 until W) {
            val dist = hypot(x - cx, y - cy)
            val i = y * W + x
            if (dist < r1) {
                val a = .32f * k * (1f - dist / r1)
                val p = d[i]
                val rr = ((p shr 16) and 255).toFloat(); val gg = ((p shr 8) and 255).toFloat(); val bb = (p and 255).toFloat()
                val sr = 255f - (255f - rr) * (255f - 255f * a) / 255f
                val sg = 255f - (255f - gg) * (255f - 244f * a) / 255f
                val sb = 255f - (255f - bb) * (255f - 225f * a) / 255f
                d[i] = (255 shl 24) or (cl(sr) shl 16) or (cl(sg) shl 8) or cl(sb)
            }
            if (dist > r0) {
                val t = min(1f, (dist - r0) / (r2 - r0))
                blendPx(d, i, 24, 8, 0, .62f * k * t)
            }
        }
    }

    private fun glitch(d: IntArray, W: Int, H: Int, cam: Cam, amt: Float) {
        val g = evtGlitch
        val kp = .15f + .85f * amt
        val ka = .2f + .8f * amt
        if (rnd.nextFloat() >= (if (g) .9f else .3f) * kp) return
        val bands = Math.max(1, Math.round(((if (g) 3 else 1) + (rnd.nextFloat() * 2).toInt()) * (.4f + .6f * amt)))
        val amp = (if (g) 40f else 10f) * W / 320f * ka
        val row = IntArray(W)
        for (k in 0 until bands) {
            val by = (rnd.nextFloat() * H).toInt()
            val bh = ((6f + rnd.nextFloat() * (if (g) 46f else 20f)) * H / 420f).toInt().coerceAtLeast(2)
            val offs = (rnd.nextFloat() * amp - amp / 2f).toInt()
            val inv = amt > .75f && cam.glitch && g && rnd.nextFloat() < .4f
            for (y in by until min(H, by + bh)) {
                val base = y * W
                for (x in 0 until W) {
                    var sx = x - offs
                    if (sx < 0) sx = 0
                    if (sx > W - 1) sx = W - 1
                    row[x] = d[base + sx]
                }
                for (x in 0 until W) {
                    var p = row[x]
                    if (inv) p = (255 shl 24) or ((255 - ((p shr 16) and 255)) shl 16) or ((255 - ((p shr 8) and 255)) shl 8) or (255 - (p and 255))
                    d[base + x] = p
                }
            }
        }
    }

    /** Grano horneado en la foto final (amp = noise * 22). */
    fun bakedNoise(px: IntArray, amp: Float) {
        for (i in px.indices) {
            val nz = (rnd.nextFloat() - .5f) * amp
            val c = px[i]
            px[i] = (255 shl 24) or (cl(((c shr 16) and 255) + nz) shl 16) or (cl(((c shr 8) and 255) + nz) shl 8) or cl((c and 255) + nz)
        }
    }
}


/** Reparte filas de una imagen entre varios hilos (el teléfono tiene 8 núcleos). */
object Par {
    val n: Int = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors() - 2))
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, n - 1)) { r ->
        Thread(r).also { it.isDaemon = true; it.priority = Thread.NORM_PRIORITY }
    }

    fun rows(h: Int, body: (Int, Int) -> Unit) {
        if (n <= 1 || h < 8) { body(0, h); return }
        val step = (h + n - 1) / n
        val latch = java.util.concurrent.CountDownLatch(n - 1)
        for (i in 1 until n) {
            val y0 = i * step
            val y1 = Math.min(h, y0 + step)
            if (y0 >= h) { latch.countDown(); continue }
            pool.execute {
                try { body(y0, y1) } catch (e: Throwable) { } finally { latch.countDown() }
            }
        }
        body(0, Math.min(h, step))
        latch.await()
    }
}
