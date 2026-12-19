package com.retrocam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

class MainActivity : AppCompatActivity(), CameraEngine.Listener {

    private lateinit var prefs: Prefs
    private lateinit var engine: CameraEngine
    private lateinit var sfx: Sfx
    private val vf: ViewfinderView by lazy { ViewfinderView(this) }
    private var land = false
    private var lastThumb: Bitmap? = null
    private lateinit var shutter: ShutterView

    private lateinit var emuDot: View
    private lateinit var emuLabel: TextView
    private lateinit var mpChip: TextView
    private lateinit var flashLabel: TextView
    private lateinit var flashChip: LinearLayout
    private lateinit var zoomChip: TextView
    private lateinit var soundIcon: ImageView
    private lateinit var hudLeft: TextView
    private lateinit var hudClock: TextView
    private lateinit var hudBL: TextView
    private lateinit var flashBadge: TextView
    private lateinit var recPill: TextView
    private lateinit var zoomHud: TextView
    private lateinit var countTxt: TextView
    private lateinit var whiteFlash: View
    private lateinit var qsDot: View
    private lateinit var qsTitle: TextView
    private lateinit var qsSub: TextView
    private lateinit var drawerBtn: FrameLayout
    private lateinit var photoMode: TextView
    private lateinit var videoModeTv: TextView
    private lateinit var thumb: ImageView
    private lateinit var permBox: LinearLayout
    private lateinit var glow: View

    /* panel que sube desde abajo */
    private lateinit var drawer: LinearLayout
    private lateinit var grab: View
    private lateinit var tuneBox: LinearLayout
    private lateinit var emuBox: LinearLayout
    private lateinit var tuneParams: LinearLayout
    private lateinit var tuneSlider: SeekBar
    private lateinit var tuneVal: TextView
    private lateinit var tunePresets: LinearLayout
    private lateinit var catRow: LinearLayout
    private lateinit var emuRow: LinearLayout
    private lateinit var emuScroll: HorizontalScrollView
    private var drawerOpen = false
    private var drawerMode = "tune"
    private var tuneKey = "ev"
    private var cat = "all"

    private val ui = Handler(Looper.getMainLooper())
    private var videoMode = false
    private var recSeconds = 0
    private var counting = false
    private var cameraStarted = false

    private val recTick = object : Runnable {
        override fun run() {
            if (!engine.isRecording) return
            recSeconds++
            recPill.text = "●  " + fmtTime(recSeconds)
            ui.postDelayed(this, 1000)
        }
    }
    private val clockTick = object : Runnable {
        override fun run() {
            val c = Calendar.getInstance()
            hudClock.text = String.format("%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
            ui.postDelayed(this, 15000)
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
        refreshTop()
        requestPerms()
        clockTick.run()
    }

    override fun onResume() {
        super.onResume()
        if (hasCameraPerm()) startCamera() else permBox.visibility = View.VISIBLE
    }

    override fun onPause() {
        super.onPause()
        if (engine.isRecording) stopVideo()
        engine.stop()
        cameraStarted = false
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        engine.shutdown()
        sfx.release()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val wasLand = land
        val nowLand = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (wasLand == nowLand) return
        drawerOpen = false
        buildUi()
        applyCam(engine.cam, false)
        refreshTop()
        if (engine.isRecording) {
            shutter.rec = true
            recPill.text = "●  " + fmtTime(recSeconds)
            recPill.visibility = View.VISIBLE
        }
    }

    override fun onBackPressed() {
        if (drawerOpen) setDrawer(false) else super.onBackPressed()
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
        if (hasCameraPerm()) { permBox.visibility = View.GONE; startCamera() } else permBox.visibility = View.VISIBLE
    }

    private fun startCamera() {
        permBox.visibility = View.GONE
        if (cameraStarted) return
        cameraStarted = true
        engine.start()
    }

    /* ---------------------------------------------------------------- */
    override fun onFrame(bmp: Bitmap, land: Boolean) {
        vf.bmp = bmp
        vf.postInvalidate()
    }

    override fun onCameraState(ok: Boolean, hasFlash: Boolean, msg: String?) {
        runOnUiThread {
            if (!ok) {
                Toast.makeText(this, T.t("No se pudo abrir la cámara", "Could not open the camera") + (if (msg != null) ": $msg" else ""), Toast.LENGTH_LONG).show()
                cameraStarted = false
            }
            refreshTop()
        }
    }

    /* ---------------------------------------------------------------- */
    /* Interfaz (réplica del diseño de la versión web)                   */
    /* ---------------------------------------------------------------- */
    private fun tbChip(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER
        l.setPadding(dp(11), dp(8), dp(11), dp(8))
        l.background = glass(this)
        return l
    }

    private fun mono(t: TextView, sp: Float, color: Int): TextView {
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
        t.setTextColor(color)
        t.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        t.letterSpacing = .12f
        t.setShadowLayer(3f, 0f, 1f, 0xCC000000.toInt())
        return t
    }

    private fun buildUi() {
        land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        (vf.parent as? ViewGroup)?.removeView(vf)
        val root = FrameLayout(this)
        root.setBackgroundColor(if (land) Color.BLACK else C_BG)

        buildDrawer()
        val top = buildTopBar()
        val card = buildCard()
        val qs = buildQuick(if (land) 40 else 46)
        val seg = buildModeSwitch()
        val shWrap = buildShutter(if (land) 72 else 84)
        val gal = sideBtn(R.drawable.ic_gallery, "", if (land) 44 else 52) {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
        val gInner = gal.getChildAt(0) as FrameLayout
        thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = roundBg(Color.BLACK, 26, this)
        thumb.clipToOutline = true
        thumb.visibility = View.GONE
        val tsz = if (land) 36 else 44
        gInner.addView(thumb, 0, FrameLayout.LayoutParams(dp(tsz), dp(tsz), Gravity.CENTER))
        lastThumb?.let { thumb.setImageBitmap(it); thumb.visibility = View.VISIBLE }
        val flip = sideBtn(R.drawable.ic_flip, if (land) "" else T.t("GIRO", "FLIP"), if (land) 44 else 52) {
            if (!counting) {
                engine.switchCamera()
                engine.resetGhost()
                refreshTop()
                if (engine.isRecording) ui.postDelayed({ applyTorch() }, 700)
            }
        }
        if (land) {
            (flip.getChildAt(1) as View).visibility = View.GONE
            (gal.getChildAt(1) as View).visibility = View.GONE
        }

        if (!land) {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(top, lp(MATCH, WRAP))
            col.addView(card, lp(MATCH, 0, dp(8), dp(2), dp(8), dp(2)).also { it.weight = 1f })
            col.addView(qs, lp(MATCH, WRAP))
            val modeRow = LinearLayout(this)
            modeRow.gravity = Gravity.CENTER
            modeRow.setPadding(0, dp(10), 0, 0)
            modeRow.addView(seg)
            col.addView(modeRow, lp(MATCH, WRAP))
            val ctl = hRow(this)
            ctl.setPadding(dp(24), dp(6), dp(24), dp(22))
            ctl.addView(gal, lp(WRAP, WRAP))
            ctl.addView(View(this), lp(0, 1).also { it.weight = 1f })
            ctl.addView(shWrap, lp(dp(96), dp(96)))
            ctl.addView(View(this), lp(0, 1).also { it.weight = 1f })
            ctl.addView(flip, lp(WRAP, WRAP))
            col.addView(ctl, lp(MATCH, WRAP))
            root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            root.addView(card, FrameLayout.LayoutParams(MATCH, MATCH))
            top.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x8C000000.toInt(), 0x00000000))
            top.setPadding(dp(12), dp(8), dp(12), dp(20))
            root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
            qs.background = roundBg(0x6B000000, 32, this)
            qs.setPadding(dp(6), dp(4), dp(6), dp(4))
            root.addView(qs, FrameLayout.LayoutParams(dp(340), WRAP, Gravity.BOTTOM or Gravity.START).also { it.setMargins(dp(12), 0, 0, dp(8)) })
            val side = LinearLayout(this)
            side.orientation = LinearLayout.VERTICAL
            side.gravity = Gravity.CENTER_HORIZONTAL
            side.background = roundBg(0x61000000, 44, this)
            side.setPadding(dp(8), dp(10), dp(8), dp(10))
            side.addView(seg, lp(WRAP, WRAP, 0, 0, 0, dp(10)))
            side.addView(gal, lp(WRAP, WRAP, 0, 0, 0, dp(6)))
            side.addView(shWrap, lp(dp(80), dp(80), 0, 0, 0, dp(6)))
            side.addView(flip, lp(WRAP, WRAP))
            root.addView(side, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).also { it.setMargins(0, 0, dp(10), 0) })
        }

        /* ---- permisos ---- */
        permBox = LinearLayout(this)
        permBox.orientation = LinearLayout.VERTICAL
        permBox.gravity = Gravity.CENTER
        permBox.setBackgroundColor(C_BG)
        permBox.setPadding(dp(30), dp(30), dp(30), dp(30))
        permBox.visibility = if (hasCameraPerm()) View.GONE else View.VISIBLE
        val pt = label(this, T.t("Para funcionar necesita tus permisos", "It needs your permissions to work"), 19f, C_TEXT, true)
        pt.gravity = Gravity.CENTER
        permBox.addView(pt, lp(MATCH, WRAP, 0, 0, 0, dp(10)))
        val ps = label(this, T.t("Cámara para el visor en vivo y tus fotos · Micrófono para el audio degradado de tus videos", "Camera for the live viewfinder and your photos · Microphone for the degraded audio in your videos"), 13f, C_DIM)
        ps.gravity = Gravity.CENTER
        permBox.addView(ps, lp(MATCH, WRAP, 0, 0, 0, dp(22)))
        permBox.addView(chip(this, T.t("Permitir y continuar", "Allow and continue"), true) { requestPerms() }, lp(WRAP, WRAP, 0, 0, 0, dp(10)))
        permBox.addView(chip(this, T.t("Abrir ajustes del teléfono", "Open phone settings"), false) {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            i.data = Uri.fromParts("package", packageName, null)
            startActivity(i)
        })
        root.addView(permBox, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        setVideoMode(videoMode)
    }

    private fun buildTopBar(): LinearLayout {
        val top = hRow(this)
        top.setPadding(dp(14), dp(10), dp(14), dp(10))
        val emuChip = tbChip()
        emuChip.background = glass(this, 100, 0x12FFFFFF, C_LINE2)
        emuDot = View(this)
        emuDot.background = roundBg(C_ACC, 10, this)
        emuChip.addView(emuDot, lp(dp(7), dp(7), 0, 0, dp(6), 0))
        emuLabel = label(this, "", 12.5f, C_TEXT, true)
        emuLabel.setSingleLine(true)
        emuLabel.ellipsize = android.text.TextUtils.TruncateAt.END
        emuLabel.letterSpacing = .04f
        emuChip.addView(emuLabel, lp(0, WRAP).also { it.weight = 1f })
        top.addView(emuChip, lp(0, WRAP, 0, 0, dp(6), 0).also { it.weight = 1f })

        val mpBox = tbChip()
        mpChip = label(this, "", 11f, C_TEXT, true)
        mpBox.addView(mpChip)
        top.addView(mpBox, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        flashChip = tbChip()
        flashChip.addView(icon(this, R.drawable.ic_flash, 15), lp(dp(15), dp(15), 0, 0, dp(5), 0))
        flashLabel = label(this, "OFF", 11f, C_TEXT, true)
        flashChip.addView(flashLabel)
        flashChip.setOnClickListener { cycleFlash() }
        top.addView(flashChip, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        val zoomBox = tbChip()
        zoomChip = label(this, "1.0×", 11f, C_TEXT, true)
        zoomBox.addView(zoomChip)
        zoomBox.setOnClickListener { cycleZoom() }
        top.addView(zoomBox, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        val soundBox = tbChip()
        soundIcon = icon(this, R.drawable.ic_sound, 15)
        soundBox.addView(soundIcon, lp(dp(15), dp(15)))
        soundBox.setOnClickListener { prefs.sound = !prefs.sound; refreshTop() }
        top.addView(soundBox, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        val edBox = tbChip()
        edBox.addView(icon(this, R.drawable.ic_sparkle, 15), lp(dp(15), dp(15)))
        edBox.setOnClickListener { startActivity(Intent(this, EditorActivity::class.java)) }
        top.addView(edBox, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        val setBox = tbChip()
        setBox.addView(icon(this, R.drawable.ic_settings, 15), lp(dp(15), dp(15)))
        setBox.setOnClickListener { openSettings() }
        top.addView(setBox, lp(WRAP, WRAP))
        return top
    }

    private fun buildCard(): FrameLayout {
        val card = FrameLayout(this)
        if (land) {
            card.setBackgroundColor(Color.BLACK)
        } else {
            card.background = roundBg(Color.BLACK, 22, this, 0x1FFFFFFF, 1)
            card.clipToOutline = true
        }
        card.addView(vf, FrameLayout.LayoutParams(MATCH, MATCH))
        card.addView(BezelView(this), FrameLayout.LayoutParams(MATCH, MATCH))

        val topM = if (land) 56 else 14
        hudLeft = mono(TextView(this), 9f, 0xBFFFFFFF.toInt())
        hudLeft.setLineSpacing(0f, 1.5f)
        card.addView(hudLeft, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).also { it.setMargins(dp(16), dp(topM), 0, 0) })
        hudClock = mono(TextView(this), 10f, 0xD9FFFFFF.toInt())
        card.addView(hudClock, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).also { it.setMargins(0, dp(topM), dp(if (land) 110 else 16), 0) })
        hudBL = mono(TextView(this), 9f, 0xCCFFFFFF.toInt())
        card.addView(hudBL, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).also { it.setMargins(dp(16), 0, 0, dp(if (land) 62 else 14)) })

        flashBadge = label(this, "🔆 " + T.t("Flash activado", "Flash on"), 10f, Color.WHITE, true)
        flashBadge.setPadding(dp(14), dp(6), dp(14), dp(6))
        flashBadge.background = roundBg(0x8C000000.toInt(), 100, this, 0x40FFFFFF, 1)
        flashBadge.visibility = View.GONE
        card.addView(flashBadge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).also { it.setMargins(0, dp(if (land) 56 else 10), 0, 0) })

        recPill = label(this, "●  00:00", 12f, Color.WHITE, true)
        recPill.letterSpacing = .08f
        recPill.setPadding(dp(14), dp(5), dp(14), dp(5))
        recPill.background = roundBg(0x80000000.toInt(), 100, this)
        recPill.visibility = View.GONE
        card.addView(recPill, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).also { it.setMargins(0, dp(if (land) 60 else 38), 0, 0) })

        zoomHud = label(this, "1.0×", 11f, Color.WHITE, true)
        zoomHud.setShadowLayer(3f, 0f, 1f, 0xCC000000.toInt())
        zoomHud.alpha = 0f
        card.addView(zoomHud, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).also { it.setMargins(0, 0, dp(if (land) 110 else 14), dp(36)) })

        countTxt = label(this, "", 96f, Color.WHITE, true)
        countTxt.setShadowLayer(30f, 0f, 4f, 0x99000000.toInt())
        countTxt.visibility = View.GONE
        card.addView(countTxt, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))

        whiteFlash = View(this)
        whiteFlash.setBackgroundColor(Color.WHITE)
        whiteFlash.visibility = View.GONE
        card.addView(whiteFlash, FrameLayout.LayoutParams(MATCH, MATCH))

        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                setZoom((engine.zoom * d.scaleFactor).coerceIn(1f, 4f))
                return true
            }
        })
        vf.setOnTouchListener { _, ev ->
            scale.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && drawerOpen) setDrawer(false)
            true
        }
        (drawer.parent as? ViewGroup)?.removeView(drawer)
        card.addView(drawer, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).also { if (land) it.setMargins(0, 0, dp(130), 0) })
        return card
    }

    private fun buildQuick(size: Int): LinearLayout {
        val qs = hRow(this)
        qs.setPadding(dp(12), dp(8), dp(12), dp(2))
        qs.addView(qsBtn("‹", size) { stepCam(-1) }, lp(dp(size), dp(size)))
        val nameBox = LinearLayout(this)
        nameBox.orientation = LinearLayout.VERTICAL
        nameBox.gravity = Gravity.CENTER
        val tRow = hRow(this)
        tRow.gravity = Gravity.CENTER
        qsDot = View(this)
        qsDot.background = roundBg(C_ACC, 10, this)
        tRow.addView(qsDot, lp(dp(9), dp(9), 0, 0, dp(9), 0))
        qsTitle = label(this, "", 15f, C_TEXT, true)
        qsTitle.letterSpacing = .07f
        qsTitle.setSingleLine(true)
        qsTitle.ellipsize = android.text.TextUtils.TruncateAt.END
        tRow.addView(qsTitle)
        nameBox.addView(tRow)
        qsSub = label(this, "", 10f, C_DIM)
        qsSub.letterSpacing = .08f
        qsSub.gravity = Gravity.CENTER
        nameBox.addView(qsSub, lp(WRAP, WRAP, 0, dp(3), 0, 0))
        nameBox.setOnClickListener { toggleDrawer("emu") }
        qs.addView(nameBox, lp(0, WRAP, dp(10), 0, dp(10), 0).also { it.weight = 1f })
        qs.addView(qsBtn("›", size) { stepCam(1) }, lp(dp(size), dp(size), 0, 0, dp(10), 0))
        drawerBtn = FrameLayout(this)
        drawerBtn.background = glass(this, size / 2, 0x12FFFFFF, C_LINE2)
        drawerBtn.addView(icon(this, R.drawable.ic_settings, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        drawerBtn.setOnClickListener { toggleDrawer("tune") }
        qs.addView(drawerBtn, lp(dp(size), dp(size)))
        return qs
    }

    private fun buildModeSwitch(): LinearLayout {
        val seg = hRow(this)
        seg.background = glass(this, 100, 0x12FFFFFF, C_LINE2)
        seg.setPadding(dp(4), dp(4), dp(4), dp(4))
        photoMode = modeTab(T.t("FOTO", "PHOTO")) { setVideoMode(false) }
        videoModeTv = modeTab("VIDEO") { setVideoMode(true) }
        seg.addView(photoMode, lp(WRAP, WRAP, 0, 0, dp(3), 0))
        seg.addView(videoModeTv)
        return seg
    }

    private fun buildShutter(sizeDp: Int): FrameLayout {
        val shWrap = FrameLayout(this)
        glow = View(this)
        shWrap.addView(glow, FrameLayout.LayoutParams(dp(sizeDp + 12), dp(sizeDp + 12), Gravity.CENTER))
        shutter = ShutterView(this)
        shutter.rec = engine.isRecording
        shutter.setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onShutter() }
        shWrap.addView(shutter, FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
        return shWrap
    }

    private fun qsBtn(txt: String, size: Int, click: () -> Unit): TextView {
        val b = label(this, txt, 24f, C_TEXT)
        b.gravity = Gravity.CENTER
        b.background = glass(this, size / 2, 0x12FFFFFF, C_LINE2)
        b.setOnClickListener { click() }
        return b
    }

    private fun modeTab(text: String, click: () -> Unit): TextView {
        val t = label(this, text, if (land) 11f else 12f, C_DIM, true)
        t.letterSpacing = .03f
        t.gravity = Gravity.CENTER
        t.setPadding(dp(if (land) 11 else 22), dp(if (land) 7 else 9), dp(if (land) 11 else 22), dp(if (land) 7 else 9))
        t.setOnClickListener { click() }
        return t
    }

    /** Botón redondo de cristal con icono (y rótulo pequeño debajo). */
    private fun sideBtn(res: Int, mini: String, size: Int, click: () -> Unit): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        val f = FrameLayout(this)
        f.background = glass(this, size / 2)
        f.addView(icon(this, res, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        f.setOnClickListener { click() }
        box.addView(f, lp(dp(size), dp(size)))
        val m = label(this, if (mini.isEmpty()) " " else mini, 8.5f, C_DIM, true)
        m.letterSpacing = .1f
        box.addView(m, lp(WRAP, WRAP, 0, dp(4), 0, 0))
        return box
    }

    /* ---------------------------------------------------------------- */
    /* Panel desplegable                                                 */
    /* ---------------------------------------------------------------- */
    private fun buildDrawer() {
        drawer = LinearLayout(this)
        drawer.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x000A0A0E, 0xE60A0A0E.toInt(), 0xF508080B.toInt()))
        bg.cornerRadii = floatArrayOf(dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), 0f, 0f, 0f, 0f)
        drawer.background = bg
        drawer.setPadding(0, 0, 0, dp(10))
        drawer.visibility = View.GONE

        grab = View(this)
        grab.background = roundBg(C_ACC, 3, this)
        grab.alpha = .75f
        drawer.addView(grab, lp(dp(44), dp(5), 0, dp(10), 0, dp(2)).also { it.gravity = Gravity.CENTER_HORIZONTAL })

        /* --- ajuste en vivo --- */
        tuneBox = LinearLayout(this)
        tuneBox.orientation = LinearLayout.VERTICAL
        tuneBox.setPadding(dp(16), dp(10), dp(16), 0)
        tuneParams = hRow(this)
        tuneBox.addView(hScroll(this, tuneParams), lp(MATCH, WRAP, 0, 0, 0, dp(8)))
        val sr = hRow(this)
        tuneSlider = SeekBar(this)
        tuneSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val d = TUNE[tuneKey] ?: return
                val v = d.min + p * d.step
                tuneVal.text = d.fmt(v)
                if (fromUser) setTune(tuneKey, v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        sr.addView(tuneSlider, lp(0, WRAP).also { it.weight = 1f })
        tuneVal = mono(TextView(this), 11f, C_TEXT)
        tuneVal.letterSpacing = 0f
        tuneVal.gravity = Gravity.END
        sr.addView(tuneVal, lp(dp(52), WRAP, dp(6), 0, dp(8), 0))
        val reset = chip(this, T.t("RESTABLECER", "RESET"), false) { applyPreset(BuiltinPresets.all[0]) }
        sr.addView(reset)
        tuneBox.addView(sr, lp(MATCH, WRAP, 0, 0, 0, dp(8)))
        tunePresets = hRow(this)
        val ps = hScroll(this, tunePresets)
        ps.tag = "presetsScroll"
        ps.visibility = View.GONE
        tuneBox.addView(ps, lp(MATCH, WRAP, 0, 0, 0, dp(4)))
        drawer.addView(tuneBox, lp(MATCH, WRAP))

        /* --- cámaras --- */
        emuBox = LinearLayout(this)
        emuBox.orientation = LinearLayout.VERTICAL
        emuBox.setPadding(0, dp(12), 0, 0)
        catRow = hRow(this)
        val cs = hScroll(this, catRow)
        cs.setPadding(dp(16), dp(2), dp(16), dp(10))
        emuBox.addView(cs, lp(MATCH, WRAP))
        emuRow = hRow(this)
        emuScroll = hScroll(this, emuRow)
        emuScroll.setPadding(dp(16), 0, dp(16), dp(6))
        emuScroll.clipToPadding = false
        emuBox.addView(emuScroll, lp(MATCH, WRAP))
        emuBox.visibility = View.GONE
        drawer.addView(emuBox, lp(MATCH, WRAP))

        buildTuneParams()
        buildCatRow()
        buildEmuRow()
        selectTune("ev")
    }

    private class TuneDef(val label: String, val min: Float, val max: Float, val step: Float, val fmt: (Float) -> String)

    private val TUNE: Map<String, TuneDef> by lazy { linkedMapOf(
        "ev" to TuneDef("EV", -2f, 2f, .25f) { String.format("%+.2f", it) },
        "b" to TuneDef(T.t("BRILLO", "BRIGHT"), .6f, 1.4f, .02f) { String.format("%.2f", it) },
        "c" to TuneDef(T.t("CONTR", "CONTR"), .6f, 1.5f, .02f) { String.format("%.2f", it) },
        "s" to TuneDef("SAT", 0f, 2f, .05f) { String.format("%.2f", it) },
        "t" to TuneDef("TEMP", -1f, 1f, .05f) { String.format("%+.2f", it) },
        "sh" to TuneDef(T.t("SOMB", "SHAD"), -1f, 1f, .05f) { String.format("%+.2f", it) }
    ) }

    private fun tuneValue(k: String): Float {
        val a = engine.fx.adj
        return when (k) { "ev" -> engine.fx.ev; "b" -> a.b; "c" -> a.c; "s" -> a.s; "t" -> a.t; else -> a.sh }
    }

    private fun setTune(k: String, v: Float) {
        val a = engine.fx.adj
        when (k) { "ev" -> engine.fx.ev = v; "b" -> a.b = v; "c" -> a.c = v; "s" -> a.s = v; "t" -> a.t = v; else -> a.sh = v }
        prefs.saveAdj(a)
        prefs.ev = engine.fx.ev
    }

    private fun buildTuneParams() {
        tuneParams.removeAllViews()
        val acc = engine.cam.sw
        for ((k, d) in TUNE) {
            tuneParams.addView(chip(this, d.label, tuneKey == k && !presetsShown(), acc) { selectTune(k) }, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        }
        tuneParams.addView(chip(this, "★", presetsShown(), acc) { showPresets(!presetsShown()) })
    }

    private fun presetsShown(): Boolean {
        val s = tuneBox.findViewWithTag<View>("presetsScroll")
        return s != null && s.visibility == View.VISIBLE
    }

    private fun showPresets(on: Boolean) {
        tuneBox.findViewWithTag<View>("presetsScroll")?.visibility = if (on) View.VISIBLE else View.GONE
        if (on) buildPresetRow()
        buildTuneParams()
    }

    private fun selectTune(k: String) {
        tuneKey = k
        refreshSlider()
        showPresetsOff()
        buildTuneParams()
    }

    private fun refreshSlider() {
        val k = tuneKey
        val d = TUNE[k] ?: return
        tuneSlider.max = Math.round((d.max - d.min) / d.step)
        tuneSlider.progress = Math.round((tuneValue(k) - d.min) / d.step).coerceIn(0, tuneSlider.max)
        tuneVal.text = d.fmt(tuneValue(k))
        val tint = ColorStateList.valueOf(engine.cam.sw)
        tuneSlider.progressTintList = tint
        tuneSlider.thumbTintList = tint
    }

    private fun showPresetsOff() {
        tuneBox.findViewWithTag<View>("presetsScroll")?.visibility = View.GONE
    }

    private fun applyPreset(p: BuiltinPresets.P) {
        engine.fx.adj.set(p.adj)
        engine.fx.ev = p.ev
        prefs.saveAdj(engine.fx.adj)
        prefs.ev = p.ev
        refreshSlider()
    }

    private fun buildPresetRow() {
        tunePresets.removeAllViews()
        for (p in BuiltinPresets.all) {
            tunePresets.addView(chip(this, T.t(p.es, p.en), false) { applyPreset(p) }, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        }
        for ((i, p) in prefs.loadPresets().withIndex()) {
            val c = chip(this, p.name, false) {
                engine.fx.adj.set(p.adj); engine.fx.ev = p.ev
                prefs.saveAdj(engine.fx.adj); prefs.ev = p.ev
                refreshSlider()
            }
            c.setOnLongClickListener {
                AlertDialog.Builder(this)
                    .setMessage(T.t("¿Borrar \"${p.name}\"?", "Delete \"${p.name}\"?"))
                    .setPositiveButton(T.t("Borrar", "Delete")) { _, _ ->
                        val l = prefs.loadPresets(); if (i < l.size) l.removeAt(i); prefs.savePresets(l); buildPresetRow()
                    }
                    .setNegativeButton(T.t("Cancelar", "Cancel"), null).show()
                true
            }
            tunePresets.addView(c, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        }
        tunePresets.addView(chip(this, T.t("+ GUARDAR", "+ SAVE"), true, C_TEXT) { askPresetName() })
    }

    private fun askPresetName() {
        val et = EditText(this)
        et.hint = T.t("Nombre del ajuste", "Preset name")
        et.setSingleLine(true)
        AlertDialog.Builder(this)
            .setTitle(T.t("Guardar ajuste actual", "Save current adjustment"))
            .setView(et)
            .setPositiveButton(T.t("Guardar", "Save")) { _, _ ->
                val n = et.text.toString().trim().ifEmpty { T.t("Mi ajuste", "My preset") }
                val l = prefs.loadPresets()
                l.add(Preset(n, engine.fx.adj.copy(), engine.fx.ev))
                prefs.savePresets(l)
                buildPresetRow()
            }
            .setNegativeButton(T.t("Cancelar", "Cancel"), null).show()
    }

    private fun buildCatRow() {
        catRow.removeAllViews()
        for ((k, v) in CATS) {
            catRow.addView(chip(this, T.t(v.first, v.second), cat == k) { cat = k; buildCatRow(); buildEmuRow() }, lp(WRAP, WRAP, 0, 0, dp(7), 0))
        }
    }

    private fun buildEmuRow() {
        emuRow.removeAllViews()
        for (c in Cams.all.filter { cat == "all" || it.cat == cat }) {
            val sel = c.id == engine.cam.id
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.background = roundBg(if (sel) 0x1AFFFFFF else 0x0FFFFFFF, 18, this, if (sel) c.sw else C_LINE, 1)
            card.clipToOutline = true
            card.tag = c.id
            val sw = View(this)
            sw.setBackgroundColor(c.sw)
            card.addView(sw, lp(MATCH, dp(40)))
            val meta = LinearLayout(this)
            meta.orientation = LinearLayout.VERTICAL
            meta.setPadding(dp(12), dp(10), dp(12), dp(12))
            val n = label(this, if (T.en) c.nameEn else c.name, 12.5f, C_TEXT, true)
            n.setSingleLine(true)
            n.ellipsize = android.text.TextUtils.TruncateAt.END
            meta.addView(n)
            val s = mono(TextView(this), 9f, C_DIM)
            s.setShadowLayer(0f, 0f, 0f, 0)
            s.letterSpacing = .03f
            s.text = c.mp + " · " + c.yr
            s.setSingleLine(true)
            meta.addView(s, lp(WRAP, WRAP, 0, dp(3), 0, 0))
            card.addView(meta)
            card.setOnClickListener { if (!engine.isRecording && !counting) applyCam(c, true) }
            emuRow.addView(card, lp(dp(132), WRAP, 0, 0, dp(10), 0))
        }
    }

    private fun toggleDrawer(mode: String) {
        if (drawerOpen && drawerMode == mode) setDrawer(false)
        else {
            drawerMode = mode
            tuneBox.visibility = if (mode == "tune") View.VISIBLE else View.GONE
            emuBox.visibility = if (mode == "emu") View.VISIBLE else View.GONE
            if (mode == "tune") selectTune(tuneKey)
            setDrawer(true)
            if (mode == "emu") scrollToSelected()
        }
    }

    private fun setDrawer(open: Boolean) {
        drawerOpen = open
        val acc = engine.cam.sw
        drawerBtn.background = if (open && drawerMode == "tune") glass(this, 23, acc, acc) else glass(this, 23, 0x12FFFFFF, C_LINE2)
        (drawerBtn.getChildAt(0) as ImageView).setColorFilter(if (open && drawerMode == "tune") 0xFF0B0B0E.toInt() else C_TEXT)
        if (open) {
            drawer.visibility = View.VISIBLE
            drawer.alpha = 0f
            drawer.post {
                drawer.translationY = drawer.height.toFloat() * .4f
                drawer.animate().translationY(0f).alpha(1f).setDuration(240).start()
            }
        } else {
            drawer.animate().translationY(drawer.height.toFloat() * .4f).alpha(0f).setDuration(180)
                .withEndAction { if (!drawerOpen) drawer.visibility = View.GONE }.start()
        }
    }

    private fun scrollToSelected() {
        emuScroll.post {
            for (i in 0 until emuRow.childCount) {
                val v = emuRow.getChildAt(i)
                if (v.tag == engine.cam.id) { emuScroll.smoothScrollTo(Math.max(0, v.left - dp(60)), 0); break }
            }
        }
    }

    /* ---------------------------------------------------------------- */
    private fun stepCam(d: Int) {
        if (engine.isRecording || counting) return
        val i = Cams.all.indexOfFirst { it.id == engine.cam.id }
        val n = (i + d + Cams.all.size) % Cams.all.size
        applyCam(Cams.all[n], true)
    }

    private fun applyCam(c: Cam, rebuild: Boolean) {
        engine.cam = c
        prefs.camId = c.id
        engine.resetGhost()
        engine.pipelineAeReset()
        vf.pix = c.pix
        vf.stampColor = c.tsColor
        vf.stampShadow = c.tsShadow
        val acc = c.sw
        emuLabel.text = if (T.en) c.nameEn else c.name
        emuDot.background = roundBg(acc, 10, this)
        mpChip.text = c.mp
        qsTitle.text = if (T.en) c.nameEn else c.name
        qsDot.background = roundBg(acc, 10, this)
        qsSub.text = (if (T.en) c.tagEn else c.tag)
        grab.background = roundBg(acc, 3, this)
        glow.background = glowDrawable(acc)
        val on = prefs.osd
        hudLeft.text = c.hud + "\n" + c.iso
        hudBL.text = c.osd
        hudLeft.visibility = if (on) View.VISIBLE else View.GONE
        hudBL.visibility = if (on) View.VISIBLE else View.GONE
        hudClock.visibility = if (on) View.VISIBLE else View.GONE
        vf.stampText = if (prefs.dateStamp) Stamp.text(c, prefs.eraDate) else null
        vf.invalidate()
        if (rebuild) {
            buildEmuRow()
            buildTuneParams()
            selectTune(tuneKey)
            scrollToSelected()
        }
    }

    private fun glowDrawable(acc: Int): GradientDrawable {
        val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(acc, acc))
        g.shape = GradientDrawable.OVAL
        g.alpha = 50
        return g
    }

    private fun refreshTop() {
        flashLabel.text = when (prefs.flash) { 2 -> "ON"; 1 -> "AUTO"; else -> "OFF" }
        flashChip.background = if (prefs.flash != 0) glass(this, 100, C_GLASS2, C_LINE2) else glass(this)
        flashBadge.visibility = if (prefs.flash == 2) View.VISIBLE else View.GONE
        soundIcon.setImageResource(if (prefs.sound) R.drawable.ic_sound else R.drawable.ic_sound_off)
        zoomChip.text = String.format("%.1f×", engine.zoom)
        vf.grid = prefs.grid
        vf.invalidate()
    }

    private fun cycleFlash() {
        prefs.flash = (prefs.flash + 1) % 3
        refreshTop()
        if (engine.isRecording) applyTorch()
    }

    /** Durante la grabación: linterna encendida solo con la cámara trasera y flash ON. */
    private fun applyTorch() {
        engine.setTorch(!engine.front && prefs.flash == 2)
        engine.fx.flashLive = engine.front && prefs.flash == 2
    }

    private fun cycleZoom() {
        val steps = floatArrayOf(1f, 1.5f, 2f, 3f, 4f)
        var n = steps[0]
        for (s in steps) if (s > engine.zoom + .01f) { n = s; break }
        setZoom(n)
    }

    private fun setZoom(z: Float) {
        engine.zoom = z
        zoomChip.text = String.format("%.1f×", z)
        zoomHud.text = String.format("%.1f×", z)
        zoomHud.animate().cancel()
        zoomHud.alpha = 1f
        zoomHud.animate().alpha(0f).setStartDelay(1200).setDuration(300).start()
    }

    private fun setVideoMode(v: Boolean) {
        if (engine.isRecording && v != videoMode) return
        videoMode = v
        shutter.invalidate()
        val on = roundBg(C_TEXT, 100, this)
        photoMode.background = if (!v) on else null
        photoMode.setTextColor(if (!v) 0xFF0B0B0E.toInt() else C_DIM)
        videoModeTv.background = if (v) roundBg(C_TEXT, 100, this) else null
        videoModeTv.setTextColor(if (v) 0xFF0B0B0E.toInt() else C_DIM)
    }

    /* ---------------------------------------------------------------- */
    /* Ajustes                                                           */
    /* ---------------------------------------------------------------- */
    private fun sectionTitle(t: String): TextView {
        val v = label(this, t, 11f, C_DIM, true)
        v.letterSpacing = .14f
        v.setPadding(dp(2), dp(22), 0, dp(10))
        return v
    }

    private fun row(content: LinearLayout): LinearLayout {
        content.background = glass(this, 16)
        content.setPadding(dp(16), dp(14), dp(16), dp(14))
        val lpp = lp(MATCH, WRAP, 0, 0, 0, dp(8))
        content.layoutParams = lpp
        return content
    }

    private fun openSettings() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(22), dp(18), dp(22), dp(28))

        val head = hRow(this)
        head.addView(label(this, T.t("Ajustes", "Settings"), 19f, C_TEXT, true), lp(0, WRAP).also { it.weight = 1f })
        box.addView(head)

        box.addView(sectionTitle(T.t("IDIOMA", "LANGUAGE")))
        val lang = hRow(this)
        lang.addView(label(this, T.t("Idioma de la app", "App language"), 14.5f), lp(0, WRAP).also { it.weight = 1f })
        lang.addView(chip(this, "ES", prefs.lang == "es") { changeLang("es") }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        lang.addView(chip(this, "EN", prefs.lang == "en") { changeLang("en") })
        box.addView(row(lang))

        box.addView(sectionTitle(T.t("CÁMARA", "CAMERA")))
        val lv = hRow(this)
        lv.addView(label(this, T.t("Degradación", "Degradation"), 14.5f), lp(0, WRAP).also { it.weight = 1f })
        val names = listOf(T.t("SUAVE", "SOFT"), T.t("MEDIO", "MEDIUM"), T.t("FUERTE", "STRONG"))
        val lvChips = ArrayList<TextView>()
        for (i in 1..3) {
            val c = chip(this, names[i - 1], engine.fx.level == i) { }
            lvChips.add(c)
            lv.addView(c, lp(WRAP, WRAP, dp(4), 0, 0, 0))
        }
        for ((idx, c) in lvChips.withIndex()) {
            c.setOnClickListener {
                engine.fx.level = idx + 1
                prefs.level = idx + 1
                for ((j, o) in lvChips.withIndex()) paintChip(o, j == idx)
            }
        }
        box.addView(row(lv))

        val tm = hRow(this)
        tm.addView(label(this, T.t("Temporizador", "Timer"), 14.5f), lp(0, WRAP).also { it.weight = 1f })
        val tmChips = ArrayList<TextView>()
        val tv = intArrayOf(0, 3, 10)
        for (i in tv.indices) {
            val c = chip(this, if (tv[i] == 0) "OFF" else "${tv[i]}s", prefs.timer == tv[i]) { }
            tmChips.add(c)
            tm.addView(c, lp(WRAP, WRAP, dp(4), 0, 0, 0))
        }
        for ((idx, c) in tmChips.withIndex()) {
            c.setOnClickListener {
                prefs.timer = tv[idx]
                for ((j, o) in tmChips.withIndex()) paintChip(o, j == idx)
            }
        }
        box.addView(row(tm))

        box.addView(sectionTitle(T.t("PANTALLA Y SONIDO", "SCREEN AND SOUND")))
        box.addView(row(switchRow(T.t("Sonido del obturador", "Shutter sound"), prefs.sound) { prefs.sound = it; refreshTop() }))
        box.addView(row(switchRow(T.t("Texto en pantalla (OSD)", "On-screen text (OSD)"), prefs.osd) { prefs.osd = it; applyCam(engine.cam, false) }))
        box.addView(row(switchRow(T.t("Cuadrícula", "Grid"), prefs.grid) { prefs.grid = it; refreshTop() }))

        box.addView(sectionTitle(T.t("FOTOS Y VIDEOS", "PHOTOS AND VIDEOS")))
        box.addView(row(switchRow(T.t("Fecha de la época de cada cámara", "Era date for each camera"), prefs.eraDate) { prefs.eraDate = it; applyCam(engine.cam, false) }))
        box.addView(row(switchRow(T.t("Imprimir fecha en fotos y videos", "Print date on photos and videos"), prefs.dateStamp) { prefs.dateStamp = it; applyCam(engine.cam, false) }))
        box.addView(row(switchRow(T.t("Más ruido", "Extra noise"), prefs.extraNoise) { prefs.extraNoise = it; engine.fx.extraNoise = it }))
        box.addView(row(switchRow(T.t("Espejo en cámara frontal", "Mirror front camera"), prefs.mirror) { prefs.mirror = it }))

        val fmt = hRow(this)
        fmt.addView(label(this, T.t("Formato de foto", "Photo format"), 14.5f), lp(0, WRAP).also { it.weight = 1f })
        val jpg = chip(this, "JPG", !prefs.png) { }
        val png = chip(this, "PNG", prefs.png) { }
        jpg.setOnClickListener { prefs.png = false; paintChip(jpg, true); paintChip(png, false) }
        png.setOnClickListener { prefs.png = true; paintChip(jpg, false); paintChip(png, true) }
        fmt.addView(jpg, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        fmt.addView(png)
        box.addView(row(fmt))

        val wm = LinearLayout(this)
        wm.orientation = LinearLayout.VERTICAL
        wm.addView(label(this, T.t("Marca de agua (texto)", "Watermark (text)"), 14.5f))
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
        wm.addView(et, lp(MATCH, WRAP))
        box.addView(row(wm))

        box.addView(label(this, "RetroCam 11.0 · Kotlin", 11f, C_DIM), lp(WRAP, WRAP, 0, dp(14), 0, 0))
        showSheet(this, box, .88f)
    }

    private fun paintChip(c: TextView, sel: Boolean) {
        c.background = if (sel) roundBg(C_TEXT, 100, this, C_TEXT, 1) else roundBg(C_GLASS, 100, this, C_LINE, 1)
        c.setTextColor(if (sel) 0xFF0B0B0E.toInt() else C_DIM)
    }

    private fun switchRow(text: String, value: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val r = hRow(this)
        r.addView(label(this, text, 14.5f), lp(0, WRAP).also { it.weight = 1f })
        val s = SwitchCompat(this)
        s.isChecked = value
        val acc = engine.cam.sw
        s.thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(acc, 0xFFCCCCCC.toInt()))
        s.trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf((acc and 0x00FFFFFF) or 0x66000000, 0x33FFFFFF))
        s.setOnCheckedChangeListener { _, b -> onChange(b) }
        r.addView(s)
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
        if (drawerOpen) setDrawer(false)
        if (videoMode) {
            if (engine.isRecording) stopVideo() else runTimer { startVideo() }
        } else {
            runTimer { takePhoto() }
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

    private fun takePhoto() {
        val screenFlash = engine.front && prefs.flash == 2
        if (screenFlash) {
            whiteFlash.visibility = View.VISIBLE
            whiteFlash.alpha = 1f
            engine.fx.flashLive = true
        }
        ui.postDelayed({
            if (prefs.sound) sfx.play(engine.cam.snd)
            engine.takePhoto { res ->
                engine.fx.flashLive = false
                if (screenFlash) whiteFlash.visibility = View.GONE
                if (res.uri != null) {
                    if (res.thumb != null) { lastThumb = res.thumb; thumb.setImageBitmap(res.thumb); thumb.visibility = View.VISIBLE }
                    Toast.makeText(this, T.t("Foto capturada · guardada en RetroCam", "Photo captured · saved to RetroCam"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, T.t("No se pudo guardar la foto", "Could not save the photo"), Toast.LENGTH_LONG).show()
                }
            }
            if (!screenFlash) {
                whiteFlash.visibility = View.VISIBLE
                whiteFlash.alpha = .55f
                whiteFlash.animate().alpha(0f).setDuration(160).withEndAction { whiteFlash.visibility = View.GONE }.start()
            }
        }, if (screenFlash) 350L else 0L)
    }

    private fun startVideo() {
        if (prefs.sound) sfx.play("recOn")
        ui.postDelayed({
            val ok = engine.startRecording(hasMicPerm())
            if (!ok) {
                Toast.makeText(this, T.t("No se pudo iniciar la grabación", "Could not start recording"), Toast.LENGTH_LONG).show()
                return@postDelayed
            }
            if (!engine.front && prefs.flash == 2) engine.setTorch(true)
            if (engine.front && prefs.flash == 2) engine.fx.flashLive = true
            shutter.rec = true
            shutter.invalidate()
            recSeconds = 0
            recPill.text = "●  00:00"
            recPill.visibility = View.VISIBLE
            ui.postDelayed(recTick, 1000)
            if (!hasMicPerm()) Toast.makeText(this, T.t("Sin permiso de micrófono: video sin sonido", "No microphone permission: video without sound"), Toast.LENGTH_LONG).show()
        }, if (prefs.sound) 300L else 0L)
    }

    private fun stopVideo() {
        ui.removeCallbacks(recTick)
        engine.setTorch(false)
        engine.fx.flashLive = false
        shutter.rec = false
        shutter.invalidate()
        recPill.text = T.t("Guardando…", "Saving…")
        engine.stopRecording { uri ->
            recPill.visibility = View.GONE
            if (prefs.sound) sfx.play("recOff")
            if (uri != null) {
                Toast.makeText(this, T.t("Video guardado en RetroCam", "Video saved to RetroCam"), Toast.LENGTH_SHORT).show()
                try {
                    val bmp = vf.bmp
                    if (bmp != null) { val cp = bmp.copy(Bitmap.Config.ARGB_8888, false); lastThumb = cp; thumb.setImageBitmap(cp); thumb.visibility = View.VISIBLE }
                } catch (e: Exception) { }
            } else {
                Toast.makeText(this, T.t("No se pudo guardar el video", "Could not save the video"), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun fmtTime(s: Int): String = String.format("%02d:%02d", s / 60, s % 60)

    /* ---------------------------------------------------------------- */
    /** Esquinas del visor (como #bezel de la web). */
    private class BezelView(ctx: android.content.Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.style = Paint.Style.STROKE; it.color = 0x99FFFFFF.toInt(); it.strokeWidth = 2f * ctx.resources.displayMetrics.density
            it.strokeCap = Paint.Cap.ROUND
        }
        private val d = ctx.resources.displayMetrics.density
        init { alpha = .5f }
        override fun onDraw(c: Canvas) {
            val m = 10f * d
            val l = 16f * d
            val w = width.toFloat(); val h = height.toFloat()
            c.drawLine(m, m, m + l, m, p); c.drawLine(m, m, m, m + l, p)
            c.drawLine(w - m, m, w - m - l, m, p); c.drawLine(w - m, m, w - m, m + l, p)
            c.drawLine(m, h - m, m + l, h - m, p); c.drawLine(m, h - m, m, h - m - l, p)
            c.drawLine(w - m, h - m, w - m - l, h - m, p); c.drawLine(w - m, h - m, w - m, h - m - l, p)
        }
    }

    /** Obturador: anillo blanco + círculo interior; grabando, anillo rojo y cuadrado rojo. */
    private inner class ShutterView(ctx: android.content.Context) : View(ctx) {
        var rec = false
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val R = Math.min(width, height) / 2f
            val k = R / 40f
            val sw = 3.5f * k * resources.displayMetrics.density
            ring.strokeWidth = sw
            ring.color = if (rec) 0xE6FF4B4B.toInt() else 0xE6FFFFFF.toInt()
            c.drawCircle(cx, cy, R - sw / 2f, ring)
            if (rec) {
                val s2 = R * .42f
                fill.color = 0xFFEE3B3B.toInt()
                c.drawRoundRect(cx - s2, cy - s2, cx + s2, cy + s2, R * .22f, R * .22f, fill)
            } else {
                fill.color = C_TEXT
                c.drawCircle(cx, cy, R * .775f, fill)
            }
        }
    }
}
