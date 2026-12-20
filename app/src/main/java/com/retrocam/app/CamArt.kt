package com.retrocam.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** Ilustración de cada cámara (dibujada a mano con formas): se ve en las tarjetas y en el editor. */
object CamArt {
    fun kind(c: Cam): String = when (c.id) {
        "nokia", "phone05", "cyber", "flip06", "droid10" -> "phone"
        "minidv", "hi8", "vhs", "vhsreal", "found", "backrooms", "cursed", "infernal", "lost" -> "camcorder"
        "film8", "bnfilm", "noir", "techni" -> "cine"
        "kodak65" -> "slr"
        "daguerre", "brownie", "seance" -> "box"
        "instant" -> "instant"
        "cctv", "night", "sotano" -> "security"
        "gb" -> "gameboy"
        "webcam", "poseida" -> "webcam"
        "fisheye", "mini" -> "fisheye"
        else -> "compact"
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    private fun rr(c: Canvas, l: Float, t: Float, rt: Float, b: Float, rad: Float, c1: Int, c2: Int) {
        r.set(l, t, rt, b)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, t, 0f, b, c1, c2, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, p)
        p.shader = null
    }

    private fun circ(c: Canvas, x: Float, y: Float, rad: Float, col: Int) {
        p.style = Paint.Style.FILL; p.shader = null; p.color = col
        c.drawCircle(x, y, rad, p)
    }

    private fun lens(c: Canvas, x: Float, y: Float, rad: Float, tint: Int) {
        circ(c, x, y, rad * 1.1f, 0xFF0B0B0E.toInt())
        p.shader = LinearGradient(x - rad, y - rad, x + rad, y + rad, intArrayOf(0xFFF2F2EF.toInt(), 0xFF8A8A86.toInt(), 0xFF3A3A38.toInt()), null, Shader.TileMode.CLAMP)
        p.style = Paint.Style.FILL
        c.drawCircle(x, y, rad, p)
        p.shader = null
        circ(c, x, y, rad * .8f, 0xFF0A0A0C.toInt())
        p.shader = RadialGradient(x - rad * .25f, y - rad * .3f, rad * .8f, intArrayOf(mix(tint, 0xFFFFFFFF.toInt(), .55f), mix(tint, 0xFF000000.toInt(), .55f), 0xFF06070A.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, rad * .66f, p)
        p.shader = null
        circ(c, x, y, rad * .28f, 0xCC05060A.toInt())
        circ(c, x - rad * .26f, y - rad * .3f, rad * .13f, 0xDDFFFFFF.toInt())
    }

    /** Dibuja la cámara en un espacio de 100 × 70. */
    private fun art(c: Canvas, cam: Cam) {
        val acc = cam.sw
        val dark = mix(acc, 0xFF000000.toInt(), .62f)
        val mid = mix(acc, 0xFF000000.toInt(), .3f)
        val light = mix(acc, 0xFFFFFFFF.toInt(), .38f)
        val metal1 = 0xFFE7E5DF.toInt(); val metal2 = 0xFF8D8B85.toInt()
        val red = 0xFFE5392D.toInt()
        when (kind(cam)) {
            "camcorder" -> {
                rr(c, 22f, 12f, 50f, 22f, 3f, mid, dark)
                rr(c, 10f, 22f, 76f, 58f, 7f, light, dark)
                rr(c, 16f, 30f, 46f, 52f, 4f, 0xFF1A1A1C.toInt(), 0xFF0C0C0E.toInt())
                rr(c, 60f, 26f, 94f, 54f, 5f, mid, dark)
                lens(c, 78f, 40f, 11f, acc)
                circ(c, 21f, 28f, 2.2f, red)
                rr(c, 50f, 25f, 56f, 29f, 1f, metal1, metal2)
            }
            "compact" -> {
                rr(c, 8f, 20f, 92f, 58f, 8f, light, mid)
                rr(c, 8f, 44f, 92f, 58f, 8f, mid, dark)
                rr(c, 64f, 11f, 76f, 20f, 2f, metal1, metal2)
                rr(c, 62f, 26f, 80f, 34f, 2f, 0xFFFFF4C8.toInt(), 0xFFD8C88A.toInt())
                rr(c, 82f, 26f, 87f, 32f, 1f, 0xFF15151A.toInt(), 0xFF000000.toInt())
                lens(c, 34f, 40f, 15f, acc)
                circ(c, 86f, 50f, 1.8f, red)
            }
            "phone" -> {
                rr(c, 30f, 4f, 70f, 66f, 9f, light, dark)
                rr(c, 35f, 16f, 65f, 34f, 3f, 0xFF1C2A3C.toInt(), 0xFF0B121C.toInt())
                rr(c, 37f, 18f, 63f, 24f, 2f, 0x33FFFFFF, 0x0DFFFFFF)
                lens(c, 50f, 10f, 4.2f, acc)
                for (i in 0 until 3) for (j in 0 until 3) circ(c, 41f + i * 9f, 42f + j * 7.5f, 2.6f, 0xCC111114.toInt())
                circ(c, 50f, 62f, 2f, 0x99FFFFFF.toInt())
            }
            "cine" -> {
                circ(c, 34f, 16f, 12f, dark); circ(c, 34f, 16f, 9.5f, mid)
                circ(c, 62f, 16f, 12f, dark); circ(c, 62f, 16f, 9.5f, mid)
                for (k in 0 until 3) { circ(c, 34f + (k - 1) * 5f, 16f, 2f, 0xFF0A0A0C.toInt()); circ(c, 62f + (k - 1) * 5f, 16f, 2f, 0xFF0A0A0C.toInt()) }
                rr(c, 16f, 26f, 78f, 60f, 5f, light, dark)
                rr(c, 22f, 34f, 40f, 54f, 3f, 0xFF16161A.toInt(), 0xFF08080A.toInt())
                rr(c, 76f, 34f, 84f, 52f, 2f, metal1, metal2)
                lens(c, 88f, 43f, 9f, acc)
                rr(c, 80f, 60f, 90f, 64f, 2f, metal1, metal2)
            }
            "slr" -> {
                rr(c, 36f, 8f, 64f, 22f, 6f, metal1, metal2)
                rr(c, 8f, 18f, 92f, 28f, 3f, metal1, metal2)
                rr(c, 8f, 26f, 92f, 58f, 5f, 0xFF2A2A2D.toInt(), 0xFF0E0E10.toInt())
                lens(c, 50f, 42f, 17f, acc)
                circ(c, 82f, 22f, 2.5f, red)
            }
            "box" -> {
                rr(c, 24f, 14f, 76f, 58f, 3f, mix(0xFF9C6B3A.toInt(), acc, .25f), 0xFF3B2412.toInt())
                rr(c, 24f, 14f, 76f, 20f, 3f, 0xFF4A2D16.toInt(), 0xFF2A180A.toInt())
                lens(c, 50f, 38f, 11f, acc)
                circ(c, 50f, 38f, 13.5f, 0x00000000)
                rr(c, 40f, 8f, 60f, 14f, 2f, metal1, metal2)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f; p.color = 0xFF2A180A.toInt()
                c.drawLine(40f, 58f, 28f, 69f, p); c.drawLine(60f, 58f, 72f, 69f, p); c.drawLine(50f, 58f, 50f, 69f, p)
            }
            "instant" -> {
                rr(c, 8f, 16f, 92f, 60f, 9f, 0xFFEFE6D4.toInt(), 0xFFB9AC92.toInt())
                rr(c, 8f, 16f, 92f, 34f, 9f, 0xFF2A2A2D.toInt(), 0xFF141416.toInt())
                val st = intArrayOf(0xFFE5392D.toInt(), 0xFFF2A33A.toInt(), 0xFF5FB36A.toInt(), 0xFF4C86C8.toInt())
                for (i in 0 until 4) rr(c, 8f, 38f + i * 2.4f, 92f, 40.2f + i * 2.4f, 0f, st[i], st[i])
                lens(c, 50f, 33f, 15f, acc)
                rr(c, 70f, 20f, 84f, 27f, 2f, 0xFFFFF4C8.toInt(), 0xFFD8C88A.toInt())
            }
            "security" -> {
                rr(c, 22f, 54f, 40f, 62f, 2f, metal1, metal2)
                p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = metal2
                c.drawLine(31f, 54f, 31f, 44f, p)
                rr(c, 12f, 22f, 80f, 46f, 5f, light, mid)
                rr(c, 64f, 17f, 92f, 52f, 4f, mid, dark)
                lens(c, 82f, 34f, 8f, acc)
                circ(c, 20f, 29f, 2f, red)
            }
            "gameboy" -> {
                rr(c, 26f, 3f, 74f, 67f, 6f, 0xFFC9C6BA.toInt(), 0xFF8E8B80.toInt())
                rr(c, 31f, 9f, 69f, 36f, 3f, 0xFF4A4C58.toInt(), 0xFF2D2E38.toInt())
                rr(c, 34f, 12f, 66f, 33f, 2f, 0xFF9BBC0F.toInt(), 0xFF6B8E10.toInt())
                circ(c, 56f, 2f, 5f, 0xFF3A3A3A.toInt()); circ(c, 56f, 2f, 3f, acc)
                rr(c, 33f, 52f, 45f, 55f, 1f, 0xFF2A2A2E.toInt(), 0xFF111114.toInt())
                rr(c, 37.5f, 47.5f, 40.5f, 59.5f, 1f, 0xFF2A2A2E.toInt(), 0xFF111114.toInt())
                circ(c, 58f, 55f, 3f, 0xFF9C2040.toInt()); circ(c, 65f, 51f, 3f, 0xFF9C2040.toInt())
            }
            "webcam" -> {
                rr(c, 34f, 56f, 66f, 62f, 3f, metal1, metal2)
                rr(c, 46f, 44f, 54f, 57f, 1f, metal2, 0xFF55554F.toInt())
                circ(c, 50f, 28f, 20f, mid)
                p.shader = LinearGradient(30f, 8f, 70f, 48f, light, dark, Shader.TileMode.CLAMP)
                c.drawCircle(50f, 28f, 20f, p); p.shader = null
                lens(c, 50f, 28f, 11f, acc)
                circ(c, 50f, 11f, 1.6f, red)
            }
            else -> { // fisheye / mini
                rr(c, 22f, 52f, 78f, 62f, 3f, mid, dark)
                circ(c, 50f, 32f, 28f, dark)
                p.shader = LinearGradient(22f, 4f, 78f, 60f, light, dark, Shader.TileMode.CLAMP)
                c.drawCircle(50f, 32f, 27f, p); p.shader = null
                lens(c, 50f, 32f, 20f, acc)
                circ(c, 82f, 12f, 3f, 0xFFFFF4C8.toInt())
            }
        }
    }

    fun draw(cv: Canvas, cam: Cam, w: Float, h: Float, d: Float, bgRadius: Float) {
        val acc = cam.sw
        val horror = cam.cat == "terror"
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, w, h, intArrayOf(mix(acc, 0xFF000000.toInt(), if (horror) .8f else .5f), mix(acc, 0xFF000000.toInt(), if (horror) .92f else .8f)), null, Shader.TileMode.CLAMP)
        r.set(0f, 0f, w, h)
        cv.drawRoundRect(r, bgRadius, bgRadius, p)
        p.shader = RadialGradient(w * .5f, h * .45f, Math.max(w, h) * .65f, intArrayOf(mix(acc, 0xFF000000.toInt(), .15f) and 0x00FFFFFF or 0x66000000, 0x00000000), null, Shader.TileMode.CLAMP)
        cv.drawRoundRect(r, bgRadius, bgRadius, p)
        p.shader = null
        val s = Math.min(w / 100f, h / 70f) * .86f
        cv.save()
        cv.translate((w - 100f * s) / 2f, (h - 70f * s) / 2f)
        cv.scale(s, s)
        art(cv, cam)
        cv.restore()
        if (horror) {
            p.color = 0x55000000
            cv.drawRoundRect(r, bgRadius, bgRadius, p)
            p.color = 0x33FF2020
            cv.drawCircle(w * .8f, h * .15f, Math.min(w, h) * .12f, p)
        }
    }
}

class CamArtView(ctx: Context, private val cam: Cam, private val radiusDp: Int = 12) : View(ctx) {
    var selectedArt = false
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val rad = radiusDp * d
        CamArt.draw(c, cam, width.toFloat(), height.toFloat(), d, rad)
        stroke.strokeWidth = (if (selectedArt) 2.5f else 1f) * d
        stroke.color = if (selectedArt) 0xFFF4F3EF.toInt() else 0x33FFFFFF
        val h = stroke.strokeWidth / 2f
        c.drawRoundRect(h, h, width - h, height - h, rad, rad, stroke)
    }
}
