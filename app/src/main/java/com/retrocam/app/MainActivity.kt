package com.retrocam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity(), CameraEngine.Listener {

    private lateinit var prefs: Prefs
    private lateinit var engine: CameraEngine
    private lateinit var sfx: Sfx
    private lateinit var vf: ViewfinderView
    private lateinit var shutter: ShutterView
    private lateinit var camName: TextView
    private lateinit var camTag: TextView
    private lateinit var hud: TextView
    private lateinit var infoTxt: TextView
    private lateinit var countTxt: TextView
    private lateinit var flashBtn: TextView
    private lateinit var timerBtn: TextView
    private lateinit var gridBtn: TextView
    private lateinit var photoMode: TextView
    private lateinit var videoMode: TextView
    private lateinit var catRow: LinearLayout
    private lateinit var camRow: LinearLayout
    private lateinit var camScroll: android.widget.HorizontalScrollView
    private lateinit var thumb: ImageView
    private lateinit var whiteFlash: View
    private lateinit var permBox: LinearLayout

    private val ui = Handler(Looper.getMainLooper())
    private var videoMode_ = false
    private var cat = "all"
    private var recSeconds = 0
    private var counting = false
    private var cameraStarted = false
    private var hasFlash = true

    private val recTick = object : Runnable {
        override fun run() {
            if (!engine.isRecording) return
            recSeconds++
            infoTxt.text = "● REC " + fmtTime(recSeconds)
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        T.en = prefs.lang == "en"
        sfx = Sfx(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = CameraEngine(this, prefs)
        engine.listener = this
        engine.fx.level = prefs.level
        engine.fx.ev = prefs.ev
        engine.fx.adj.set(prefs.loadAdj())
        engine.fx.extraNoise = prefs.extraNoise
        buildUi()
        applyCam(engine.cam, false)
        refreshTopButtons()
        requestPerms()
    }

    override fun onResume() {
        super.onResume()
        if (hasCameraPerm()) startCamera()
        else permBox.visibility = View.VISIBLE
    }

    override fun onPause() {
        super.onPause()
        if (engine.isRecording) stopVideo()
        engine.stop()
        cameraStarted = false
    }

    override fun onDestroy() {
        super.onDestroy()
        engine.shutdown()
        sfx.release()
    }

    /* ---------------------------------------------------------------- */
    /* Permisos                                                          */
    /* ---------------------------------------------------------------- */
    private fun hasCameraPerm() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun hasMicPerm() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestPerms() {
        val need = ArrayList<String>()
        if (!hasCameraPerm()) need.add(Manifest.permission.CAMERA)
        if (!hasMicPerm()) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            need.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (need.isNotEmpty()) ActivityCompat.requestPermissions(this, need.toTypedArray(), 77)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasCameraPerm()) {
            permBox.visibility = View.GONE
            startCamera()
        } else {
            permBox.visibility = View.VISIBLE
        }
    }

    private fun startCamera() {
        permBox.visibility = View.GONE
        if (cameraStarted) return
        cameraStarted = true
        engine.start()
    }

    /* ---------------------------------------------------------------- */
    /* Listener de la cámara (hilo de cámara)                            */
    /* ---------------------------------------------------------------- */
    override fun onFrame(bmp: Bitmap, land: Boolean) {
        vf.bmp = bmp
        vf.postInvalidate()
    }

    override fun onCameraState(ok: Boolean, hasFlash: Boolean, msg: String?) {
        runOnUiThread {
            this.hasFlash = hasFlash
            if (!ok) {
                Toast.makeText(this, T.t("No se pudo abrir la cámara", "Could not open the camera") + (if (msg != null) ": $msg" else ""), Toast.LENGTH_LONG).show()
                cameraStarted = false
            }
            refreshTopButtons()
        }
    }

    /* ---------------------------------------------------------------- */
    /* Interfaz                                                          */
    /* ---------------------------------------------------------------- */
    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(C_BG)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        /* barra superior */
        val top = hRow(this)
        top.setPadding(dp(12), dp(6), dp(8), dp(6))
        val names = LinearLayout(this)
        names.orientation = LinearLayout.VERTICAL
        camName = label(this, "", 17f, C_ACC, true)
        camTag = label(this, "", 11f, C_DIM)
        names.addView(camName)
        names.addView(camTag)
        top.addView(names, lp(0, WRAP).also { it.weight = 1f })
        flashBtn = chip(this, "", false) { cycleFlash() }
        timerBtn = chip(this, "", false) { cycleTimer() }
        gridBtn = chip(this, "▦", false) { prefs.grid = !prefs.grid; refreshTopButtons() }
        val setBtn = chip(this, "⚙", false) { openSettings() }
        top.addView(flashBtn, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        top.addView(timerBtn, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        top.addView(gridBtn, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        top.addView(setBtn)
        col.addView(top, lp(MATCH, WRAP))

        /* visor */
        val vfBox = FrameLayout(this)
        vf = ViewfinderView(this)
        vfBox.addView(vf, FrameLayout.LayoutParams(MATCH, MATCH))
        hud = label(this, "", 12f, Color.WHITE, true)
        hud.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        hud.setPadding(dp(12), dp(8), dp(12), 0)
        vfBox.addView(hud, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START))
        infoTxt = label(this, "", 13f, Color.WHITE, true)
        infoTxt.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        infoTxt.setPadding(dp(12), dp(8), dp(12), 0)
        vfBox.addView(infoTxt, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END))
        countTxt = label(this, "", 96f, Color.WHITE, true)
        countTxt.visibility = View.GONE
        vfBox.addView(countTxt, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        whiteFlash = View(this)
        whiteFlash.setBackgroundColor(Color.WHITE)
        whiteFlash.visibility = View.GONE
        vfBox.addView(whiteFlash, FrameLayout.LayoutParams(MATCH, MATCH))

        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                engine.zoom = (engine.zoom * d.scaleFactor).coerceIn(1f, 4f)
                if (!engine.isRecording) infoTxt.text = String.format("ZOOM %.1f×", engine.zoom)
                return true
            }
        })
        vf.setOnTouchListener { _, ev ->
            scale.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP && !engine.isRecording) {
                ui.postDelayed({ if (!engine.isRecording) infoTxt.text = "" }, 1200)
            }
            true
        }
        col.addView(vfBox, lp(MATCH, 0).also { it.weight = 1f })

        /* panel inferior */
        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setBackgroundColor(C_PANEL)
        bottom.setPadding(dp(10), dp(8), dp(10), dp(8))

        val modeRow = hRow(this)
        photoMode = chip(this, T.t("FOTO", "PHOTO"), true) { setVideoMode(false) }
        videoMode = chip(this, "VIDEO", false) { setVideoMode(true) }
        modeRow.addView(photoMode, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        modeRow.addView(videoMode, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        modeRow.addView(View(this), lp(0, 1).also { it.weight = 1f })
        modeRow.addView(chip(this, T.t("AJUSTAR", "ADJUST"), false) { openAdjust() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        modeRow.addView(chip(this, T.t("EDITOR", "EDITOR"), false) { startActivity(Intent(this, EditorActivity::class.java)) })
        bottom.addView(modeRow, lp(MATCH, WRAP, 0, 0, 0, dp(6)))

        catRow = hRow(this)
        bottom.addView(hScroll(this, catRow), lp(MATCH, WRAP, 0, 0, 0, dp(6)))
        camRow = hRow(this)
        camScroll = hScroll(this, camRow)
        bottom.addView(camScroll, lp(MATCH, WRAP, 0, 0, 0, dp(8)))

        val ctl = hRow(this)
        ctl.gravity = Gravity.CENTER
        thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = roundBg(C_CHIP, 10, this, C_DIM, 1)
        thumb.clipToOutline = true
        thumb.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        val thumbBox = FrameLayout(this)
        thumbBox.addView(thumb, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
        val galGlyph = label(this, "🖼", 22f)
        galGlyph.gravity = Gravity.CENTER
        thumbBox.addView(galGlyph, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
        galGlyph.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        ctl.addView(thumbBox, lp(0, dp(64)).also { it.weight = 1f })
        shutter = ShutterView(this)
        shutter.setOnClickListener { onShutter() }
        ctl.addView(shutter, lp(dp(76), dp(76), dp(8), 0, dp(8), 0))
        val flip = label(this, "🔄", 26f)
        flip.gravity = Gravity.CENTER
        flip.setOnClickListener { if (!engine.isRecording && !counting) { engine.switchCamera(); engine.resetGhost(); refreshTopButtons() } }
        ctl.addView(flip, lp(0, dp(64)).also { it.weight = 1f })
        bottom.addView(ctl, lp(MATCH, WRAP))
        col.addView(bottom, lp(MATCH, WRAP))

        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        /* pantalla de permisos */
        permBox = LinearLayout(this)
        permBox.orientation = LinearLayout.VERTICAL
        permBox.gravity = Gravity.CENTER
        permBox.setBackgroundColor(C_BG)
        permBox.setPadding(dp(30), dp(30), dp(30), dp(30))
        permBox.visibility = View.GONE
        val pt = label(this, T.t("RetroCam necesita la cámara y el micrófono", "RetroCam needs the camera and microphone"), 17f, C_TEXT, true)
        pt.gravity = Gravity.CENTER
        permBox.addView(pt, lp(MATCH, WRAP, 0, 0, 0, dp(10)))
        val ps = label(this, T.t("Para el visor en vivo, tus fotos y el sonido de tus videos.", "For the live viewfinder, your photos and the sound of your videos."), 13f, C_DIM)
        ps.gravity = Gravity.CENTER
        permBox.addView(ps, lp(MATCH, WRAP, 0, 0, 0, dp(18)))
        permBox.addView(chip(this, T.t("PERMITIR", "ALLOW"), true) { requestPerms() }, lp(WRAP, WRAP, 0, 0, 0, dp(10)))
        permBox.addView(chip(this, T.t("ABRIR AJUSTES DEL TELÉFONO", "OPEN PHONE SETTINGS"), false) {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            i.data = Uri.fromParts("package", packageName, null)
            startActivity(i)
        })
        root.addView(permBox, FrameLayout.LayoutParams(MATCH, MATCH))

        setContentView(root)
        buildCatRow()
        buildCamRow()
    }

    private fun buildCatRow() {
        catRow.removeAllViews()
        for ((k, v) in CATS) {
            catRow.addView(chip(this, T.t(v.first, v.second), cat == k) { cat = k; buildCatRow(); buildCamRow() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        }
    }

    private fun buildCamRow() {
        camRow.removeAllViews()
        val list = Cams.all.filter { cat == "all" || it.cat == cat }
        for (c in list) {
            val sel = c.id == engine.cam.id
            val t = chip(this, "● " + (if (T.en) c.nameEn else c.name), sel, c.sw) { if (!engine.isRecording && !counting) applyCam(c, true) }
            if (!sel) {
                val s = android.text.SpannableString(t.text)
                s.setSpan(android.text.style.ForegroundColorSpan(c.sw), 0, 1, 0)
                t.text = s
            }
            t.tag = c.id
            camRow.addView(t, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        }
    }

    private fun applyCam(c: Cam, rebuild: Boolean) {
        engine.cam = c
        prefs.camId = c.id
        engine.resetGhost()
        engine.pipelineAeReset()
        vf.pix = c.pix
        vf.stampColor = c.tsColor
        vf.stampShadow = c.tsShadow
        camName.text = if (T.en) c.nameEn else c.name
        camName.setTextColor(c.sw)
        camTag.text = (if (T.en) c.tagEn else c.tag) + "  ·  " + c.mp
        hud.text = if (prefs.osd) c.hud else ""
        hud.setTextColor(c.tsColor)
        vf.stampText = if (prefs.dateStamp) Stamp.text(c, prefs.eraDate) else null
        if (rebuild) {
            buildCamRow()
            camScroll.post {
                for (i in 0 until camRow.childCount) {
                    val v = camRow.getChildAt(i)
                    if (v.tag == c.id) { camScroll.smoothScrollTo(Math.max(0, v.left - dp(60)), 0); break }
                }
            }
        }
    }

    private fun refreshTopButtons() {
        flashBtn.text = "⚡ " + when (prefs.flash) { 2 -> "ON"; 1 -> "AUTO"; else -> "OFF" }
        flashBtn.background = roundBg(if (prefs.flash != 0) C_ACC else C_CHIP, 16, this)
        flashBtn.setTextColor(if (prefs.flash != 0) Color.BLACK else C_TEXT)
        timerBtn.text = "⏱ " + (if (prefs.timer == 0) "OFF" else "${prefs.timer}s")
        timerBtn.background = roundBg(if (prefs.timer != 0) C_ACC else C_CHIP, 16, this)
        timerBtn.setTextColor(if (prefs.timer != 0) Color.BLACK else C_TEXT)
        gridBtn.background = roundBg(if (prefs.grid) C_ACC else C_CHIP, 16, this)
        gridBtn.setTextColor(if (prefs.grid) Color.BLACK else C_TEXT)
        vf.grid = prefs.grid
        vf.invalidate()
    }

    private fun cycleFlash() {
        prefs.flash = (prefs.flash + 1) % 3
        refreshTopButtons()
        val s = when (prefs.flash) { 2 -> T.t("Flash: ACTIVADO", "Flash: ON"); 1 -> T.t("Flash: AUTO", "Flash: AUTO"); else -> T.t("Flash: APAGADO", "Flash: OFF") }
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    private fun cycleTimer() {
        prefs.timer = when (prefs.timer) { 0 -> 3; 3 -> 10; else -> 0 }
        refreshTopButtons()
    }

    private fun setVideoMode(v: Boolean) {
        if (engine.isRecording) return
        videoMode_ = v
        shutter.video = v
        shutter.invalidate()
        photoMode.background = roundBg(if (!v) C_ACC else C_CHIP, 16, this)
        photoMode.setTextColor(if (!v) Color.BLACK else C_TEXT)
        videoMode.background = roundBg(if (v) C_ACC else C_CHIP, 16, this)
        videoMode.setTextColor(if (v) Color.BLACK else C_TEXT)
    }

    private fun openAdjust() {
        val panel = AdjustPanel(this, prefs, engine.fx) { }
        showSheet(this, panel.root)
    }

    private fun openSettings() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(12), dp(16), dp(16))
        box.addView(label(this, T.t("AJUSTES", "SETTINGS"), 13f, C_ACC, true), lp(WRAP, WRAP, 0, 0, 0, dp(6)))

        val lang = hRow(this)
        lang.addView(label(this, T.t("Idioma", "Language"), 14f), lp(0, WRAP).also { it.weight = 1f })
        lang.addView(chip(this, "ES", prefs.lang == "es") { changeLang("es") }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        lang.addView(chip(this, "EN", prefs.lang == "en") { changeLang("en") })
        box.addView(lang, lp(MATCH, WRAP, 0, dp(4), 0, dp(8)))

        box.addView(switchRow(T.t("Sonido del obturador", "Shutter sound"), prefs.sound) { prefs.sound = it })
        box.addView(switchRow(T.t("Texto de la pantalla (OSD)", "On-screen display text"), prefs.osd) { prefs.osd = it; hud.text = if (it) engine.cam.hud else "" })
        box.addView(switchRow(T.t("Fecha de la época de cada cámara", "Era date for each camera"), prefs.eraDate) { prefs.eraDate = it; applyCam(engine.cam, false) })
        box.addView(switchRow(T.t("Imprimir fecha en fotos y videos", "Print date on photos and videos"), prefs.dateStamp) { prefs.dateStamp = it; applyCam(engine.cam, false) })
        box.addView(switchRow(T.t("Más ruido", "Extra noise"), prefs.extraNoise) { prefs.extraNoise = it; engine.fx.extraNoise = it })
        box.addView(switchRow(T.t("Espejo en cámara frontal", "Mirror front camera"), prefs.mirror) { prefs.mirror = it })

        val fmt = hRow(this)
        fmt.addView(label(this, T.t("Formato de foto", "Photo format"), 14f), lp(0, WRAP).also { it.weight = 1f })
        val jpg = chip(this, "JPG", !prefs.png) { }
        val png = chip(this, "PNG", prefs.png) { }
        jpg.setOnClickListener { prefs.png = false; paintFmt(jpg, png) }
        png.setOnClickListener { prefs.png = true; paintFmt(jpg, png) }
        fmt.addView(jpg, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        fmt.addView(png)
        box.addView(fmt, lp(MATCH, WRAP, 0, dp(6), 0, dp(8)))

        box.addView(label(this, T.t("Marca de agua (texto)", "Watermark (text)"), 14f))
        val et = EditText(this)
        et.setText(prefs.watermark)
        et.setSingleLine(true)
        et.setTextColor(C_TEXT)
        et.setHintTextColor(C_DIM)
        et.hint = T.t("vacío = sin marca", "empty = none")
        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { prefs.watermark = s?.toString() ?: "" }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        box.addView(et, lp(MATCH, WRAP))
        box.addView(label(this, "RetroCam 11.0 · Kotlin nativo", 11f, C_DIM), lp(WRAP, WRAP, 0, dp(12), 0, 0))
        showSheet(this, box)
    }

    private fun paintFmt(jpg: TextView, png: TextView) {
        jpg.background = roundBg(if (!prefs.png) C_ACC else C_CHIP, 16, this); jpg.setTextColor(if (!prefs.png) Color.BLACK else C_TEXT)
        png.background = roundBg(if (prefs.png) C_ACC else C_CHIP, 16, this); png.setTextColor(if (prefs.png) Color.BLACK else C_TEXT)
    }

    private fun switchRow(text: String, value: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val r = hRow(this)
        r.addView(label(this, text, 14f), lp(0, WRAP).also { it.weight = 1f })
        val s = SwitchCompat(this)
        s.isChecked = value
        s.setOnCheckedChangeListener { _, b -> onChange(b) }
        r.addView(s)
        r.setPadding(0, dp(4), 0, dp(4))
        return r
    }

    private fun changeLang(l: String) {
        if (prefs.lang == l) return
        prefs.lang = l
        recreate()
    }

    /* ---------------------------------------------------------------- */
    /* Disparador                                                        */
    /* ---------------------------------------------------------------- */
    private fun onShutter() {
        if (counting) return
        if (videoMode_) {
            if (engine.isRecording) stopVideo() else startVideoWithTimer()
        } else {
            startPhotoWithTimer()
        }
    }

    private fun runTimer(then: () -> Unit) {
        val t = prefs.timer
        if (t <= 0) { then(); return }
        counting = true
        var n = t
        countTxt.visibility = View.VISIBLE
        val step = object : Runnable {
            override fun run() {
                if (n <= 0) {
                    countTxt.visibility = View.GONE
                    counting = false
                    then()
                    return
                }
                countTxt.text = n.toString()
                n--
                ui.postDelayed(this, 1000)
            }
        }
        step.run()
    }

    private fun startPhotoWithTimer() { runTimer { takePhoto() } }

    private fun frontFlashWanted(): Boolean = engine.front && prefs.flash == 2

    private fun takePhoto() {
        val screenFlash = frontFlashWanted()
        if (screenFlash) {
            whiteFlash.visibility = View.VISIBLE
            whiteFlash.alpha = 1f
            engine.fx.flashLive = true
        }
        val delay = if (screenFlash) 350L else 0L
        ui.postDelayed({
            if (prefs.sound) sfx.play(engine.cam.snd)
            engine.takePhoto { res ->
                engine.fx.flashLive = false
                if (screenFlash) whiteFlash.visibility = View.GONE
                if (res.uri != null) {
                    if (res.thumb != null) thumb.setImageBitmap(res.thumb)
                    Toast.makeText(this, T.t("Foto guardada en RetroCam", "Photo saved to RetroCam"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, T.t("No se pudo guardar la foto", "Could not save the photo"), Toast.LENGTH_LONG).show()
                }
            }
            blink()
        }, delay)
    }

    private fun blink() {
        if (engine.front && prefs.flash == 2) return
        whiteFlash.visibility = View.VISIBLE
        whiteFlash.alpha = .55f
        whiteFlash.animate().alpha(0f).setDuration(160).withEndAction { whiteFlash.visibility = View.GONE }.start()
    }

    private fun startVideoWithTimer() { runTimer { startVideo() } }

    private fun startVideo() {
        if (prefs.sound) sfx.play("recOn")
        /* se espera a que termine el pitido para que no se grabe */
        ui.postDelayed({
            val ok = engine.startRecording(hasMicPerm())
            if (!ok) {
                Toast.makeText(this, T.t("No se pudo iniciar la grabación", "Could not start recording"), Toast.LENGTH_LONG).show()
                return@postDelayed
            }
            if (!engine.front && prefs.flash == 2) engine.setTorch(true)
            if (engine.front && prefs.flash == 2) engine.fx.flashLive = true
            vf.recording = true
            shutter.rec = true
            shutter.invalidate()
            recSeconds = 0
            infoTxt.text = "● REC 00:00"
            ui.postDelayed(recTick, 1000)
            if (!hasMicPerm()) Toast.makeText(this, T.t("Sin permiso de micrófono: video sin sonido", "No microphone permission: video without sound"), Toast.LENGTH_LONG).show()
        }, if (prefs.sound) 300L else 0L)
    }

    private fun stopVideo() {
        ui.removeCallbacks(recTick)
        engine.setTorch(false)
        engine.fx.flashLive = false
        vf.recording = false
        shutter.rec = false
        shutter.invalidate()
        infoTxt.text = T.t("Guardando…", "Saving…")
        engine.stopRecording { uri ->
            infoTxt.text = ""
            if (prefs.sound) sfx.play("recOff")
            if (uri != null) {
                Toast.makeText(this, T.t("Video guardado en RetroCam", "Video saved to RetroCam"), Toast.LENGTH_SHORT).show()
                try {
                    val bmp = vf.bmp
                    if (bmp != null) thumb.setImageBitmap(bmp.copy(Bitmap.Config.ARGB_8888, false))
                } catch (e: Exception) { }
            } else {
                Toast.makeText(this, T.t("No se pudo guardar el video", "Could not save the video"), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun fmtTime(s: Int): String = String.format("%02d:%02d", s / 60, s % 60)

    /* ---------------------------------------------------------------- */
    /** Botón de disparo: anillo + círculo (foto) o círculo rojo / cuadrado (video). */
    private class ShutterView(ctx: android.content.Context) : View(ctx) {
        var video = false
        var rec = false
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE; it.color = Color.WHITE; it.strokeWidth = 6f }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = Math.min(width, height) / 2f - 5f
            c.drawCircle(cx, cy, r, ring)
            fill.color = if (video) C_REC else Color.WHITE
            if (rec) {
                val s = r * .5f
                c.drawRoundRect(cx - s, cy - s, cx + s, cy + s, 8f, 8f, fill)
            } else {
                c.drawCircle(cx, cy, r - 12f, fill)
            }
        }
    }
}
