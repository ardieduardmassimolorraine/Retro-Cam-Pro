package com.retrocam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
    private val rotViews = ArrayList<View>()
    private var uiRot = 0f
    private var lastThumb: Bitmap? = null
    private lateinit var shutter: ShutterView

    private lateinit var emuDot: View
    private lateinit var emuLabel: TextView
    private lateinit var mpChip: TextView
    private lateinit var flashLabel: TextView
    private lateinit var flashChip: LinearLayout
    private lateinit var zoomChip: TextView
    private lateinit var cardView: FrameLayout
    private var zoomAnim: android.animation.ValueAnimator? = null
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
    private var catScrollX = 0
    private var tuneScrollX = 0
    private lateinit var tuneScroll: android.widget.HorizontalScrollView
    private lateinit var catScroll: android.widget.HorizontalScrollView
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
            vf.hudClock = if (prefs.osd) clockStr() else null
            vf.postInvalidate()
            ui.postDelayed(this, 15000)
        }
    }

    private fun clockStr(): String {
        val c = Calendar.getInstance()
        return String.format("%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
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
        engine.fx.loadErrors(prefs)
        Pipeline.realSize = prefs.realSize
        buildUi()
        applyCam(engine.cam, false)
        refreshTop()
        requestPerms()
        clockTick.run()
    }

    override fun onResume() {
        super.onResume()
        visibleNow = true
        if (hasCameraPerm()) startCamera() else permBox.visibility = View.VISIBLE
    }

    private var visibleNow = false
    private var openPending = false

    /** Espera a que termine de guardarse la foto antes de salir de la cámara (si no, se cancela y sale error). */
    private fun openWhenSaved(i: Intent) {
        if (MediaSaver.inFlight <= 0) { startActivity(i); return }
        if (openPending) return
        openPending = true
        Toast.makeText(this, T.t("Guardando…", "Saving…"), Toast.LENGTH_SHORT).show()
        val t0 = System.currentTimeMillis()
        val chk = object : Runnable {
            override fun run() {
                if (isDestroyed) return
                if (MediaSaver.inFlight <= 0 || System.currentTimeMillis() - t0 > 8000) {
                    openPending = false
                    startActivity(i)
                } else ui.postDelayed(this, 100)
            }
        }
        ui.postDelayed(chk, 100)
    }

    override fun onPause() {
        super.onPause()
        visibleNow = false
        zoomAnim?.cancel()
        if (engine.isRecording) stopVideo()
        engine.setTorch(false)
        engine.stop()
        cameraStarted = false
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        engine.shutdown()
        sfx.release()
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
    override fun onDeviceAngle(angle: Int) {
        runOnUiThread {
            vf.devAngle = angle
            vf.invalidate()
            rotateUi(angle)
        }
    }

    override fun onFrame(bmp: Bitmap, land: Boolean) {
        vf.frameLand = land
        vf.bmp = bmp
        vf.postInvalidate()
    }

    override fun onCameraState(ok: Boolean, hasFlash: Boolean, msg: String?) {
        runOnUiThread {
            if (!ok) {
                Toast.makeText(this, T.t("No se pudo abrir la cámara", "Could not open the camera") + (if (msg != null) ": $msg" else ""), Toast.LENGTH_LONG).show()
                cameraStarted = false
            } else {
                applyTorch()
            }
            refreshTop()
        }
    }

    /* ---------------------------------------------------------------- */
    /* Interfaz (réplica del diseño de la versión web)                   */
    /* ---------------------------------------------------------------- */
    /** Gira solo botones y avisos (la interfaz se queda en vertical, como en cualquier cámara). */
    private fun rotateUi(angle: Int) {
        val base = when (angle) { 90 -> -90f; 180 -> 180f; 270 -> 90f; else -> 0f }
        val curN = ((uiRot % 360f) + 360f) % 360f
        val baseN = (base + 360f) % 360f
        val delta = ((baseN - curN + 540f) % 360f) - 180f
        uiRot += delta
        for (v in rotViews) v.animate().rotation(uiRot).setDuration(260).start()
    }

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
        rotViews.clear()
        (vf.parent as? ViewGroup)?.removeView(vf)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        buildDrawer()
        val top = buildTopBar()
        val card = buildCard()
        val qs = buildQuick(46)
        val seg = buildModeSwitch()
        val shWrap = buildShutter(84)
        val gal = sideBtn(R.drawable.ic_gallery, "", 52) {
            openWhenSaved(Intent(this, GalleryActivity::class.java))
        }
        val gInner = gal.getChildAt(0) as FrameLayout
        thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = roundBg(Color.BLACK, 26, this)
        thumb.clipToOutline = true
        thumb.visibility = View.GONE
        val tsz = 44
        gInner.addView(thumb, 0, FrameLayout.LayoutParams(dp(tsz), dp(tsz), Gravity.CENTER))
        lastThumb?.let { thumb.setImageBitmap(it); thumb.visibility = View.VISIBLE }
        val flip = sideBtn(R.drawable.ic_flip, T.t("GIRO", "FLIP"), 52) {
            if (!counting) {
                engine.switchCamera()
                engine.resetGhost()
                refreshTop()
                ui.postDelayed({ applyTorch() }, 700)
            }
        }
        rotViews.add(gal); rotViews.add(flip)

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
        for (v in rotViews) v.rotation = uiRot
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
        zoomBox.setOnClickListener { showZoomMenu(zoomBox) }
        top.addView(zoomBox, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        val edBox = tbChip()
        edBox.addView(icon(this, R.drawable.ic_sparkle, 15), lp(dp(15), dp(15)))
        edBox.setOnClickListener { openWhenSaved(Intent(this, EditorActivity::class.java)) }
        top.addView(edBox, lp(WRAP, WRAP, 0, 0, dp(6), 0))

        val setBox = tbChip()
        setBox.addView(icon(this, R.drawable.ic_settings, 15), lp(dp(15), dp(15)))
        setBox.setOnClickListener { openSettings() }
        top.addView(setBox, lp(WRAP, WRAP))
        rotViews.add(flashChip); rotViews.add(zoomBox); rotViews.add(edBox); rotViews.add(setBox)
        return top
    }

    private fun buildCard(): FrameLayout {
        val card = FrameLayout(this)
        card.background = roundBg(Color.BLACK, 22, this, 0x1FFFFFFF, 1)
        card.clipToOutline = true
        cardView = card
        card.addView(vf, FrameLayout.LayoutParams(MATCH, MATCH))
        card.addView(BezelView(this), FrameLayout.LayoutParams(MATCH, MATCH))

        flashBadge = label(this, "🔆 " + T.t("Flash activado", "Flash on"), 10f, Color.WHITE, true)
        flashBadge.setPadding(dp(14), dp(6), dp(14), dp(6))
        flashBadge.background = roundBg(0x8C000000.toInt(), 100, this, 0x40FFFFFF, 1)
        flashBadge.visibility = View.GONE
        card.addView(flashBadge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).also { it.setMargins(0, dp(10), 0, 0) })

        recPill = label(this, "●  00:00", 12f, Color.WHITE, true)
        recPill.letterSpacing = .08f
        recPill.setPadding(dp(14), dp(5), dp(14), dp(5))
        recPill.background = roundBg(0xCCE5392D.toInt(), 100, this)
        recPill.visibility = View.GONE
        card.addView(recPill, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).also { it.setMargins(0, dp(38), 0, 0) })

        zoomHud = label(this, "1.0×", 11f, Color.WHITE, true)
        zoomHud.setShadowLayer(3f, 0f, 1f, 0xCC000000.toInt())
        zoomHud.alpha = 0f
        card.addView(zoomHud, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).also { it.setMargins(0, 0, dp(14), dp(36)) })

        countTxt = label(this, "", 96f, Color.WHITE, true)
        countTxt.setShadowLayer(30f, 0f, 4f, 0x99000000.toInt())
        countTxt.visibility = View.GONE
        card.addView(countTxt, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))

        whiteFlash = View(this)
        whiteFlash.setBackgroundColor(Color.WHITE)
        whiteFlash.visibility = View.GONE
        card.addView(whiteFlash, FrameLayout.LayoutParams(MATCH, MATCH))

        rotViews.add(flashBadge); rotViews.add(recPill); rotViews.add(zoomHud); rotViews.add(countTxt)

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
        card.addView(drawer, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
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
        rotViews.add(drawerBtn)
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
        val t = label(this, text, 12f, C_DIM, true)
        t.letterSpacing = .03f
        t.gravity = Gravity.CENTER
        t.setPadding(dp(22), dp(9), dp(22), dp(9))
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
        tuneScroll = hScroll(this, tuneParams)
        tuneScroll.setOnScrollChangeListener { _, x, _, _, _ -> tuneScrollX = x }
        tuneBox.addView(tuneScroll, lp(MATCH, WRAP, 0, 0, 0, dp(8)))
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
        emuBox.setPadding(0, dp(6), 0, 0)
        catRow = hRow(this)
        val cs = hScroll(this, catRow)
        catScroll = cs
        cs.setOnScrollChangeListener { _, x, _, _, _ -> catScrollX = x }
        cs.setPadding(dp(16), dp(2), dp(16), dp(8))
        emuBox.addView(cs, lp(MATCH, WRAP))
        emuRow = hRow(this)
        emuScroll = hScroll(this, emuRow)
        emuScroll.setPadding(dp(16), 0, dp(16), dp(2))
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
        tuneParams.addView(chip(this, "★", presetsShown(), acc) { showPresets(!presetsShown()) }, lp(WRAP, WRAP, 0, 0, dp(5), 0))
        tuneParams.addView(chip(this, T.t("+ GUARDAR", "+ SAVE"), false, C_TEXT) { askPresetName() })
        if (::tuneScroll.isInitialized) tuneScroll.post { tuneScroll.scrollTo(tuneScrollX, 0) }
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
        if (::catScroll.isInitialized) catScroll.post { catScroll.scrollTo(catScrollX, 0) }
    }

    private fun buildEmuRow() {
        emuRow.removeAllViews()
        val favs = prefs.favs
        val shown = camsIn(cat, favs)
        if (shown.isEmpty()) {
            emuRow.addView(label(this, T.t("Mantén pulsada una cámara para agregarla a favoritas ★", "Long-press a camera to add it to favorites ★"), 12f, C_DIM), lp(WRAP, dp(80)))
        }
        for (c in shown) {
            val sel = c.id == engine.cam.id
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.background = roundBg(if (sel) 0x1AFFFFFF else 0x0FFFFFFF, 18, this, if (sel) c.sw else C_LINE, 1)
            card.clipToOutline = true
            card.tag = c.id
            val art = CamArtView(this, c, 0)
            card.addView(art, lp(MATCH, dp(50)))
            val meta = LinearLayout(this)
            meta.orientation = LinearLayout.VERTICAL
            meta.setPadding(dp(10), dp(7), dp(10), dp(8))
            val n = label(this, camTitle(c, favs), 11.5f, C_TEXT, true)
            n.setSingleLine(true)
            n.ellipsize = android.text.TextUtils.TruncateAt.END
            n.tag = "name"
            meta.addView(n)
            val s = mono(TextView(this), 8.5f, C_DIM)
            s.setShadowLayer(0f, 0f, 0f, 0)
            s.letterSpacing = .03f
            s.text = c.mp + " · " + c.yr
            s.setSingleLine(true)
            meta.addView(s, lp(WRAP, WRAP, 0, dp(2), 0, 0))
            card.addView(meta)
            card.setOnClickListener { if (!engine.isRecording && !counting) applyCam(c, true) }
            card.setOnLongClickListener {
                val on = prefs.toggleFav(c.id)
                Toast.makeText(this, if (on) T.t("★ Agregada a favoritas", "★ Added to favorites") else T.t("Quitada de favoritas", "Removed from favorites"), Toast.LENGTH_SHORT).show()
                if (cat == "fav") buildEmuRow() else n.text = camTitle(c, prefs.favs)
                true
            }
            emuRow.addView(card, lp(dp(104), WRAP, 0, 0, dp(8), 0))
        }
    }

    /** Marca la cámara elegida sin reconstruir la fila: se queda en la posición donde la tocaste. */
    private fun refreshEmuSel() {
        for (i in 0 until emuRow.childCount) {
            val v = emuRow.getChildAt(i)
            val c = Cams.byId(v.tag as? String ?: continue)
            val sel = c.id == engine.cam.id
            v.background = roundBg(if (sel) 0x1AFFFFFF else 0x0FFFFFFF, 18, this, if (sel) c.sw else C_LINE, 1)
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
        val list = camsIn(cat, prefs.favs).ifEmpty { Cams.all }
        var i = list.indexOfFirst { it.id == engine.cam.id }
        if (i < 0) { i = if (d > 0) -1 else 0 }
        val n = ((i + d) % list.size + list.size) % list.size
        applyCam(list[n], true, true)
    }

    private fun applyCam(c: Cam, rebuild: Boolean, scroll: Boolean = false) {
        engine.cam = c
        prefs.camId = c.id
        engine.resetGhost()
        engine.pipelineAeReset()
        vf.pix = c.pix
        val acc = c.sw
        emuLabel.text = if (T.en) c.nameEn else c.name
        emuDot.background = roundBg(acc, 10, this)
        mpChip.text = c.mp
        qsTitle.text = if (T.en) c.nameEn else c.name
        qsDot.background = roundBg(acc, 10, this)
        qsSub.text = (if (T.en) c.tagEn else c.tag)
        grab.background = roundBg(acc, 3, this)
        refreshGlow()
        val on = prefs.osd
        vf.hudTL = if (on) c.hud + "\n" + c.iso else null
        vf.hudBL = if (on) c.osd else null
        vf.hudClock = if (on) clockStr() else null
        vf.stampCam = if (prefs.dateStamp || prefs.watermark.isNotEmpty()) c else null
        vf.stampPrefs = prefs
        vf.invalidate()
        if (rebuild) {
            refreshEmuSel()
            buildTuneParams()
            selectTune(tuneKey)
            if (scroll) scrollToSelected()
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
        zoomChip.text = String.format("%.1f×", engine.zoom)
        vf.grid = prefs.grid
        vf.invalidate()
    }

    private fun cycleFlash() {
        prefs.flash = (prefs.flash + 1) % 3
        refreshTop()
        applyTorch()
    }

    /** Flash ON: la linterna se enciende ya, sin tomar foto ni video (trasera = linterna, frontal = luz simulada). */
    private fun applyTorch() {
        engine.setTorch(!engine.front && prefs.flash == 2)
        engine.fx.flashLive = engine.front && prefs.flash == 2
    }

    /** Selector de zoom: una lista 1× · 1.5× · 2× · 3× · 4×; al elegir, el zoom se desliza hasta ahí (sube o baja). */
    private fun showZoomMenu(anchor: View) {
        val steps = floatArrayOf(1f, 1.5f, 2f, 3f, 4f)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL
        box.background = roundBg(0xF0101014.toInt(), 100, this, 0x33FFFFFF, 1)
        box.setPadding(dp(6), dp(6), dp(6), dp(6))
        val pw = android.widget.PopupWindow(box, WRAP, WRAP, true)
        pw.elevation = dp(10).toFloat()
        pw.animationStyle = android.R.style.Animation_Dialog
        for (st in steps) {
            val cur = Math.abs(engine.zoom - st) < .08f
            val t = label(this, if (st == st.toInt().toFloat()) "${st.toInt()}×" else String.format("%.1f×", st), 13.5f, if (cur) 0xFF0B0B0E.toInt() else C_TEXT, true)
            t.gravity = Gravity.CENTER
            t.background = if (cur) roundBg(C_TEXT, 100, this) else null
            t.setOnClickListener { pw.dismiss(); glideZoom(st) }
            box.addView(t, lp(dp(46), dp(40), dp(1), 0, dp(1), 0))
        }
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val sw = resources.displayMetrics.widthPixels
        val x = (loc[0] + anchor.width / 2 - box.measuredWidth / 2).coerceIn(dp(8), sw - box.measuredWidth - dp(8))
        pw.showAtLocation(anchor, Gravity.NO_GRAVITY, x, loc[1] + anchor.height + dp(8))
    }

    /** Zoom que se desliza suave hasta el valor (como el zoom de una cámara de verdad). */
    private fun glideZoom(target: Float) {
        zoomAnim?.cancel()
        val from = engine.zoom
        if (Math.abs(target - from) < .005f) { setZoom(target); return }
        /* se anima el logaritmo del zoom: igual de suave y rápido al acercar que al alejar */
        val l0 = Math.log(from.toDouble()); val l1 = Math.log(target.toDouble())
        val octaves = Math.abs(l1 - l0) / Math.log(2.0)
        val va = android.animation.ValueAnimator.ofFloat(0f, 1f)
        va.duration = (380 + 650 * octaves).toLong()
        va.interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        va.addUpdateListener {
            val t = it.animatedValue as Float
            setZoom(Math.exp(l0 + (l1 - l0) * t).toFloat(), true)
        }
        va.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) { setZoom(target, false) }
        })
        zoomAnim = va
        va.start()
    }

    private fun setZoom(z: Float, fromAnim: Boolean = false) {
        if (!fromAnim) zoomAnim?.cancel()
        engine.zoom = z
        val t = String.format("%.1f×", z)
        zoomChip.text = t
        zoomHud.text = t
        zoomHud.animate().cancel()
        zoomHud.alpha = 1f
        if (!fromAnim) zoomHud.animate().alpha(0f).setStartDelay(1200).setDuration(300).start()
    }

    private fun setVideoMode(v: Boolean) {
        if (engine.isRecording && v != videoMode) return
        videoMode = v
        shutter.invalidate()
        photoMode.background = if (!v) roundBg(C_TEXT, 100, this) else null
        photoMode.setTextColor(if (!v) 0xFF0B0B0E.toInt() else C_DIM)
        videoModeTv.background = if (v) roundBg(C_TEXT, 100, this) else null
        videoModeTv.setTextColor(if (v) 0xFF0B0B0E.toInt() else C_DIM)
        if (v) {
            val sp = android.text.SpannableString("● VIDEO")
            sp.setSpan(android.text.style.ForegroundColorSpan(0xFFE5392D.toInt()), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            videoModeTv.text = sp
        } else videoModeTv.text = "VIDEO"
        refreshGlow()
    }

    private fun refreshGlow() {
        glow.background = glowDrawable(if (videoMode) 0xFFE5392D.toInt() else engine.cam.sw)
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

    /** Sección plegable de los ajustes (toca el título para abrir o cerrar). */
    private fun section(box: LinearLayout, title: String, open: Boolean): LinearLayout {
        val hdr = hRow(this)
        val tv = label(this, title, 12f, C_TEXT, true)
        tv.letterSpacing = .1f
        val arrow = label(this, if (open) "▾" else "▸", 16f, C_DIM)
        hdr.addView(tv, lp(0, WRAP).also { it.weight = 1f })
        hdr.addView(arrow)
        hdr.background = glass(this, 16)
        hdr.setPadding(dp(16), dp(15), dp(16), dp(15))
        box.addView(hdr, lp(MATCH, WRAP, 0, dp(6), 0, dp(8)))
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.visibility = if (open) View.VISIBLE else View.GONE
        box.addView(body, lp(MATCH, WRAP))
        hdr.setOnClickListener {
            val o = body.visibility != View.VISIBLE
            body.visibility = if (o) View.VISIBLE else View.GONE
            arrow.text = if (o) "▾" else "▸"
        }
        return body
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

        /* lo esencial, siempre a la vista */
        val lang = hRow(this)
        lang.addView(label(this, T.t("Idioma de la app", "App language"), 14.5f), lp(0, WRAP).also { it.weight = 1f })
        lang.addView(chip(this, "ES", prefs.lang == "es") { changeLang("es") }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        lang.addView(chip(this, "EN", prefs.lang == "en") { changeLang("en") })
        box.addView(row(lang), lp(MATCH, WRAP, 0, dp(14), 0, dp(8)))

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
        box.addView(row(choiceRow(T.t("Temporizador", "Timer"), intArrayOf(0, 3, 5, 8, 10), { if (it == 0) "OFF" else "${it}s" }, prefs.timer) { prefs.timer = it }))
        box.addView(row(choiceRow(T.t("Multi fotos (ráfaga)", "Multi photo (burst)"), intArrayOf(0, 3, 5, 8, 10, 20), { if (it == 0) "OFF" else "$it" }, prefs.burst) { prefs.burst = it }))

        /* el resto, plegado para no abrumar */
        val sErr = section(box, T.t("ERRORES DE VIDEO ANTIGUO", "OLD VIDEO GLITCHES"), false)
        sErr.addView(row(ErrorsPanel.build(this, prefs, engine.fx, engine.cam.sw) { }))

        val sDate = section(box, T.t("FECHA Y MARCA DE AGUA", "DATE AND WATERMARK"), false)
        sDate.addView(row(switchRow(T.t("Imprimir fecha y hora en fotos y videos", "Print date and time on photos and videos"), prefs.dateStamp) { prefs.dateStamp = it; applyCam(engine.cam, false) }))
        sDate.addView(row(choiceRow(T.t("Qué imprimir", "What to print"), intArrayOf(0, 1, 2), { listOf(T.t("FECHA", "DATE"), T.t("FECHA Y HORA", "DATE + TIME"), T.t("HORA", "TIME"))[it] }, prefs.stampContent) { prefs.stampContent = it; applyCam(engine.cam, false) }))
        sDate.addView(row(choiceRow(T.t("Estilo del sello", "Stamp style"), intArrayOf(0, 1, 2, 3, 4, 5), { listOf("AUTO", T.t("ROLLO", "FILM"), "VHS", "REC", "LCD", T.t("LIMPIO", "CLEAN"))[it] }, prefs.stampStyle) { prefs.stampStyle = it; applyCam(engine.cam, false) }))
        sDate.addView(row(choiceRow(T.t("Formato de fecha", "Date format"), intArrayOf(0, 1, 2, 3, 4), { listOf("D M A", "A M D", T.t("MES", "MON"), "D/M/A", "A.M.D")[it] }, prefs.stampFmt) { prefs.stampFmt = it; applyCam(engine.cam, false) }))
        sDate.addView(row(choiceRow(T.t("Posición de la fecha", "Date position"), intArrayOf(0, 1, 2, 3), { listOf("↘", "↙", "↗", "↖")[it] }, prefs.stampPos) { prefs.stampPos = it; applyCam(engine.cam, false) }))
        sDate.addView(row(choiceRow(T.t("Tamaño del sello", "Stamp size"), intArrayOf(0, 1, 2), { listOf(T.t("PEQUEÑO", "SMALL"), T.t("NORMAL", "NORMAL"), T.t("GRANDE", "LARGE"))[it] }, prefs.stampSize) { prefs.stampSize = it; applyCam(engine.cam, false) }))
        sDate.addView(row(switchRow(T.t("Año de época de la cámara (ej. 2004)", "Camera-era year (e.g. 2004)"), prefs.eraDate) { prefs.eraDate = it; applyCam(engine.cam, false) }))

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
            override fun afterTextChanged(s: android.text.Editable?) { prefs.watermark = s?.toString() ?: ""; applyCam(engine.cam, false) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        wm.addView(et, lp(MATCH, WRAP))
        sDate.addView(row(wm))
        sDate.addView(row(choiceRow(T.t("Dónde va la marca", "Watermark position"), intArrayOf(0, 1), { listOf(T.t("ABAJO", "BOTTOM"), T.t("CENTRO", "CENTER"))[it] }, prefs.wmPos) { prefs.wmPos = it; applyCam(engine.cam, false) }))
        sDate.addView(row(choiceRow(T.t("Diseño (en el centro)", "Design (centered)"), intArrayOf(0, 1, 2, 3), { listOf(T.t("CLÁSICO", "CLASSIC"), T.t("ELEGANTE", "ELEGANT"), T.t("NEÓN", "NEON"), "VHS")[it] }, prefs.wmStyle) { prefs.wmStyle = it; applyCam(engine.cam, false) }))

        val sScr = section(box, T.t("PANTALLA Y SONIDO", "SCREEN AND SOUND"), false)
        sScr.addView(row(switchRow(T.t("Sonido del obturador", "Shutter sound"), prefs.sound) { prefs.sound = it; refreshTop() }))
        sScr.addView(row(switchRow(T.t("Texto en pantalla (OSD)", "On-screen text (OSD)"), prefs.osd) { prefs.osd = it; applyCam(engine.cam, false) }))
        sScr.addView(row(switchRow(T.t("Cuadrícula", "Grid"), prefs.grid) { prefs.grid = it; refreshTop() }))
        sScr.addView(row(switchRow(T.t("Espejo en cámara frontal", "Mirror front camera"), prefs.mirror) { prefs.mirror = it }))

        val sOut = section(box, T.t("FOTOS Y VIDEOS", "PHOTOS AND VIDEOS"), false)
        sOut.addView(row(switchRow(T.t("Conservar el audio original del teléfono (sin el sonido de la cámara)", "Keep the phone's original audio (no camera sound)"), prefs.origAudio) { prefs.origAudio = it }))
        sOut.addView(row(switchRow(T.t("Tamaño real de cada cámara (ej. Nokia 0.3 MP)", "Real size of each camera (e.g. Nokia 0.3 MP)"), prefs.realSize) { prefs.realSize = it; Pipeline.realSize = it }))
        sOut.addView(row(switchRow(T.t("Más ruido", "Extra noise"), prefs.extraNoise) { prefs.extraNoise = it; engine.fx.extraNoise = it }))
        val fmt = hRow(this)
        fmt.addView(label(this, T.t("Formato de foto", "Photo format"), 14.5f), lp(0, WRAP).also { it.weight = 1f })
        val jpg = chip(this, "JPG", !prefs.png) { }
        val png = chip(this, "PNG", prefs.png) { }
        jpg.setOnClickListener { prefs.png = false; paintChip(jpg, true); paintChip(png, false) }
        png.setOnClickListener { prefs.png = true; paintChip(jpg, false); paintChip(png, true) }
        fmt.addView(jpg, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        fmt.addView(png)
        sOut.addView(row(fmt))

        box.addView(label(this, "RetroCam v12 · ATLAS", 11f, C_DIM), lp(WRAP, WRAP, 0, dp(14), 0, 0))
        showSheet(this, box, .88f)
    }

    /** Título + fila de opciones (una sola elección). */
    private fun choiceRow(title: String, values: IntArray, fmtv: (Int) -> String, current: Int, onPick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.addView(label(this, title, 14.5f), lp(WRAP, WRAP, 0, 0, 0, dp(8)))
        val r = hRow(this)
        val chips = ArrayList<TextView>()
        for (v in values) {
            val c = chip(this, fmtv(v), v == current) { }
            chips.add(c)
            r.addView(c, lp(0, WRAP, 0, 0, dp(5), 0).also { it.weight = 1f })
        }
        for ((idx, c) in chips.withIndex()) {
            c.setPadding(dp(3), dp(8), dp(3), dp(8))
            if (values.size >= 5) c.textSize = 10.5f
            c.setSingleLine(true)
            c.setOnClickListener {
                onPick(values[idx])
                for ((j, o) in chips.withIndex()) paintChip(o, j == idx)
            }
        }
        box.addView(r, lp(MATCH, WRAP))
        return box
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
            runTimer { takePhotos() }
        }
    }

    private fun runTimer(then: () -> Unit) {
        val t = prefs.timer
        if (t <= 0) { then(); return }
        counting = true
        var n = t
        countTxt.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 96f)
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

    /** Foto simple o ráfaga (3/5/8/10/20 fotos seguidas, con contador). */
    private fun takePhotos() {
        val n = if (prefs.burst > 1) prefs.burst else 1
        if (n == 1) { takePhoto(null); return }
        counting = true
        var i = 0
        fun next() {
            if (i >= n) { counting = false; countTxt.visibility = View.GONE; return }
            i++
            countTxt.visibility = View.VISIBLE
            countTxt.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 54f)
            countTxt.text = "$i/$n"
            takePhoto { ui.postDelayed({ next() }, 150) }
        }
        next()
    }

    private fun takePhoto(after: (() -> Unit)?) {
        val screenFlash = engine.front && prefs.flash == 2
        if (screenFlash) {
            whiteFlash.visibility = View.VISIBLE
            whiteFlash.alpha = 1f
            engine.fx.flashLive = true
        }
        ui.postDelayed({
            if (prefs.sound) sfx.play("recOn", .7f)
            ui.postDelayed({ doCapture(screenFlash, after) }, if (prefs.sound) 130L else 0L)
        }, if (screenFlash) 350L else 0L)
    }

    private fun doCapture(screenFlash: Boolean, after: (() -> Unit)?) {
        run {
            engine.takePhoto { res ->
                engine.fx.flashLive = false
                if (screenFlash) whiteFlash.visibility = View.GONE
                if (res.uri != null) {
                    if (res.thumb != null) { lastThumb = res.thumb; thumb.setImageBitmap(res.thumb); thumb.visibility = View.VISIBLE }
                } else if (visibleNow) {
                    Toast.makeText(this, T.t("No se pudo guardar la foto", "Could not save the photo"), Toast.LENGTH_LONG).show()
                }
                after?.invoke()
            }
            if (!screenFlash) {
                whiteFlash.visibility = View.VISIBLE
                whiteFlash.alpha = .55f
                whiteFlash.animate().alpha(0f).setDuration(160).withEndAction { whiteFlash.visibility = View.GONE }.start()
            }
        }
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
        applyTorch()
        shutter.rec = false
        shutter.invalidate()
        recPill.text = T.t("Guardando…", "Saving…")
        engine.stopRecording { uri ->
            recPill.visibility = View.GONE
            if (prefs.sound) sfx.play("recOff")
            if (uri != null) {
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

    /**
     * Obturador: anillo blanco fino + botón interior liso. Foto = círculo blanco, video = círculo rojo;
     * grabando el círculo rojo se transforma (animado) en un cuadrito redondeado. Sin degradados.
     */
    private inner class ShutterView(ctx: android.content.Context) : View(ctx) {
        private var recState = false
        var rec: Boolean
            get() = recState
            set(v) {
                if (v == recState) return
                recState = v
                morphAnim?.cancel()
                val a = android.animation.ValueAnimator.ofFloat(morph, if (v) 1f else 0f)
                a.duration = 240
                a.interpolator = android.view.animation.DecelerateInterpolator()
                a.addUpdateListener { morph = it.animatedValue as Float; invalidate() }
                morphAnim = a
                a.start()
            }
        private var morph = 0f
        private var morphAnim: android.animation.ValueAnimator? = null
        private var pressK = 0f
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE; it.color = 0x33000000 }

        init { morph = if (engine.isRecording) 1f else 0f; recState = engine.isRecording }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pressK = 1f; invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { pressK = 0f; invalidate() }
            }
            return super.onTouchEvent(e)
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val R = Math.min(width, height) / 2f
            val d = resources.displayMetrics.density
            val sw = 3f * d
            ring.strokeWidth = sw
            ring.color = 0xFFFFFFFF.toInt()
            c.drawCircle(cx, cy, R - sw / 2f - d, ring)
            val red = 0xFFE5392D.toInt()
            val base = if (videoMode) red else 0xFFFFFFFF.toInt()
            fill.color = if (morph > 0f) red else base
            val press = 1f - .07f * pressK
            val half = (R * .74f + (R * .33f - R * .74f) * morph) * press
            val corner = half + (R * .11f - half) * morph
            c.drawRoundRect(cx - half, cy - half, cx + half, cy + half, corner, corner, fill)
        }
    }
}
