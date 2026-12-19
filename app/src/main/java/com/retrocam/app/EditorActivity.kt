package com.retrocam.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Editor de fotos: pasa cualquier foto por cualquiera de las 36 cámaras, con los mismos ajustes. */
class EditorActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var preview: ImageView
    private lateinit var camRow: LinearLayout
    private lateinit var status: TextView
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val pipe = Pipeline()
    private val fx = Fx()
    private var cam: Cam = Cams.all[0]
    private var src: Bitmap? = null
    private var srcPx: IntArray? = null
    @Volatile private var pending = false
    @Volatile private var busy = false

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        T.en = prefs.lang == "en"
        fx.level = prefs.level
        fx.ev = prefs.ev
        fx.adj.set(prefs.loadAdj())
        fx.extraNoise = prefs.extraNoise
        cam = Cams.byId(prefs.camId)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundColor(C_BG)

        val head = hRow(this)
        head.setPadding(dp(8), dp(8), dp(10), dp(6))
        val back = label(this, "←", 24f, C_TEXT, true)
        back.setPadding(dp(10), 0, dp(14), 0)
        back.setOnClickListener { finish() }
        head.addView(back)
        head.addView(label(this, T.t("EDITOR RETRO", "RETRO EDITOR"), 17f, C_TEXT, true), lp(0, WRAP).also { it.weight = 1f })
        head.addView(chip(this, T.t("IMPORTAR", "IMPORT"), false) { picker.launch("image/*") }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        head.addView(chip(this, T.t("GUARDAR", "SAVE"), true) { save() })
        col.addView(head, lp(MATCH, WRAP))

        val frame = FrameLayout(this)
        preview = ImageView(this)
        preview.scaleType = ImageView.ScaleType.FIT_CENTER
        frame.addView(preview, FrameLayout.LayoutParams(MATCH, MATCH))
        status = label(this, T.t("Importa una foto con el botón de arriba", "Import a photo with the button above"), 14f, C_DIM)
        status.gravity = android.view.Gravity.CENTER
        frame.addView(status, FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(frame, lp(MATCH, 0).also { it.weight = 1f })

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setBackgroundColor(C_PANEL)
        bottom.setPadding(dp(10), dp(8), dp(10), dp(8))
        val row1 = hRow(this)
        row1.addView(chip(this, T.t("AJUSTAR", "ADJUST"), false) {
            showSheet(this, AdjustPanel(this, prefs, fx) { render() }.root)
        })
        bottom.addView(row1, lp(MATCH, WRAP, 0, 0, 0, dp(6)))
        camRow = hRow(this)
        bottom.addView(hScroll(this, camRow), lp(MATCH, WRAP))
        col.addView(bottom, lp(MATCH, WRAP))
        setContentView(col)
        buildCams()

        val data = intent?.data
        if (data != null) loadImage(data)
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    private fun buildCams() {
        camRow.removeAllViews()
        for (c in Cams.all) {
            val t = chip(this, "● " + (if (T.en) c.nameEn else c.name), c.id == cam.id, c.sw) {
                cam = c
                prefs.camId = c.id
                buildCams()
                render()
            }
            if (c.id != cam.id) {
                val s = android.text.SpannableString(t.text)
                s.setSpan(android.text.style.ForegroundColorSpan(c.sw), 0, 1, 0)
                t.text = s
            }
            camRow.addView(t, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        }
    }

    private fun loadImage(uri: Uri) {
        status.text = T.t("Cargando…", "Loading…")
        status.visibility = android.view.View.VISIBLE
        io.execute {
            var bmp: Bitmap? = null
            try {
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var sample = 1
                while (o.outWidth / sample > 1800 || o.outHeight / sample > 1800) sample *= 2
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = sample
                bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
                if (bmp != null) {
                    var deg = 0
                    try {
                        contentResolver.openInputStream(uri)?.use {
                            val ex = android.media.ExifInterface(it)
                            deg = when (ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                                6 -> 90
                                3 -> 180
                                8 -> 270
                                else -> 0
                            }
                        }
                    } catch (e: Exception) { }
                    if (deg != 0) {
                        val m = Matrix()
                        m.postRotate(deg.toFloat())
                        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                    }
                }
            } catch (e: Throwable) {
                bmp = null
            }
            val b = bmp
            if (b != null) {
                val px = IntArray(b.width * b.height)
                b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                src = b
                srcPx = px
                ui.post { status.visibility = android.view.View.GONE; render() }
            } else {
                ui.post { status.text = T.t("No se pudo abrir esa foto", "Could not open that photo") }
            }
        }
    }

    /** Procesa la foto con la cámara elegida; si llegan cambios mientras trabaja, repite al terminar. */
    private fun render() {
        if (srcPx == null) return
        if (busy) { pending = true; return }
        busy = true
        io.execute {
            do {
                pending = false
                val b = src
                val px = srcPx
                if (b == null || px == null) break
                val land = b.width > b.height
                val d = Pipeline.dims(cam, land, fx.level)
                val out = IntArray(d[0] * d[1])
                pipe.aeM = 1f
                pipe.frame(px, b.width, b.height, 0, false, 1f, cam, land, fx, false, out)
                val bm = Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888)
                bm.setPixels(out, 0, d[0], 0, 0, d[0], d[1])
                val pix = cam.pix
                ui.post {
                    /* los pixeles de la Game Boy se ven cuadrados, no suavizados */
                    preview.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, bm).also { it.isFilterBitmap = !pix })
                }
            } while (pending)
            busy = false
        }
    }

    private fun save() {
        val b = src
        if (b == null) { Toast.makeText(this, T.t("Primero importa una foto", "Import a photo first"), Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(this, T.t("Guardando…", "Saving…"), Toast.LENGTH_SHORT).show()
        val c = cam
        io.execute {
            val px = srcPx
            if (px == null) return@execute
            val land = b.width > b.height
            val d = Pipeline.dims(c, land, fx.level)
            val out = IntArray(d[0] * d[1])
            val p2 = Pipeline()
            p2.frame(px, b.width, b.height, 0, false, 1f, c, land, fx, false, out)
            val sm = Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888)
            sm.setPixels(out, 0, d[0], 0, 0, d[0], d[1])
            val uri = CameraEngine.exportBitmap(sm, c, land, fx, p2, prefs, this)
            ui.post {
                Toast.makeText(
                    this,
                    if (uri != null) T.t("Foto guardada en RetroCam", "Photo saved to RetroCam") else T.t("No se pudo guardar", "Could not save"),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
