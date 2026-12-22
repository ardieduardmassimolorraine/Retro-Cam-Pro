package com.retrocam.app

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadataRetriever
import android.os.HandlerThread
import android.os.SystemClock
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/**
 * Editor completo: pasa fotos Y videos por cualquiera de las 36 cámaras (imagen + audio degradado),
 * con ajustes, nivel de degradación y velocidad. El video se exporta como MP4 real en la carpeta RetroCam.
 */
class EditorActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var preview: ImageView
    private lateinit var stampView: StampOverlay
    private lateinit var camRow: LinearLayout
    private lateinit var status: TextView
    private lateinit var panel: LinearLayout
    private lateinit var tabRow: LinearLayout
    private lateinit var playBar: LinearLayout
    private lateinit var seek: SeekBar
    private lateinit var timeTv: TextView
    private lateinit var playBtn: TextView
    private lateinit var saveBtn: TextView
    private val io = Executors.newSingleThreadExecutor()
    private val exportExec = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val pipe = Pipeline()
    private val fx = Fx()
    private var cam: Cam = Cams.all[0]
    private var tab = "cams"
    private var edCat = "all"

    /* foto */
    private var src: Bitmap? = null
    private var srcPx: IntArray? = null

    /* video */
    private var videoUri: Uri? = null
    private lateinit var frame: FrameLayout
    private val vpipe = Pipeline()
    private var pthread: HandlerThread? = null
    private var ph: Handler? = null
    private var seqDec: SeqDecoder? = null
    private var useRetr = false
    private var mmr: MediaMetadataRetriever? = null
    private var vrot = 0
    private var frameRot = 0
    private var lastFrame = IntArray(0)
    private var lastW = 0
    private var lastH = 0
    private var outPx = IntArray(0)
    private val ring = arrayOfNulls<Bitmap>(3)
    private var ri = 0
    private var pcm: PcmSink? = null
    @Volatile private var audioStarted = false
    private val audioLock = Any()
    private var origMode = false
    private var catScrollX = 0
    @Volatile private var afx: AudioFx? = null
    private var afxKey = ""
    private var audioTrack: AudioTrack? = null
    private var audioThread: Thread? = null
    @Volatile private var audioRun = false
    private var audioBaseMs = 0L
    private var wallBase = 0L
    private var wallT0 = 0L
    private val audioExec = Executors.newSingleThreadExecutor()
    private var vw = 0
    private var vh = 0
    private var durMs = 0L
    @Volatile private var posMs = 0L
    private var speed = 1f
    @Volatile private var playing = false
    private val isVideo: Boolean get() = videoUri != null

    @Volatile private var pending = false
    @Volatile private var busy = false

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
            openUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        T.en = prefs.lang == "en"
        fx.level = prefs.level
        fx.ev = prefs.ev
        fx.adj.set(prefs.loadAdj())
        fx.extraNoise = prefs.extraNoise
        fx.loadErrors(prefs)
        Pipeline.realSize = prefs.realSize
        cam = Cams.byId(prefs.camId)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundColor(Color.BLACK)

        val head = hRow(this)
        head.setPadding(dp(8), dp(10), dp(12), dp(8))
        val back = label(this, "←", 24f, C_TEXT, true)
        back.setPadding(dp(10), 0, dp(14), 0)
        back.setOnClickListener { finish() }
        head.addView(back)
        head.addView(label(this, T.t("EDITOR RETRO", "RETRO EDITOR"), 17f, C_TEXT, true).also { it.letterSpacing = .06f }, lp(0, WRAP).also { it.weight = 1f })
        head.addView(chip(this, T.t("IMPORTAR", "IMPORT"), false) { picker.launch(arrayOf("image/*", "video/*")) }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        saveBtn = chip(this, T.t("EXPORTAR", "EXPORT"), true, cam.sw) { save() }
        head.addView(saveBtn)
        col.addView(head, lp(MATCH, WRAP))

        frame = FrameLayout(this)
        frame.background = roundBg(Color.BLACK, 18, this, 0x1FFFFFFF, 1)
        frame.clipToOutline = true
        preview = ImageView(this)
        preview.setBackgroundColor(Color.BLACK)
        preview.scaleType = ImageView.ScaleType.FIT_CENTER
        frame.addView(preview, FrameLayout.LayoutParams(MATCH, MATCH))
        stampView = StampOverlay(this, preview, prefs)
        frame.addView(stampView, FrameLayout.LayoutParams(MATCH, MATCH))
        status = label(this, T.t("Importa una foto o un video con el botón de arriba", "Import a photo or a video with the button above"), 14f, C_DIM)
        status.gravity = Gravity.CENTER
        status.setPadding(dp(30), 0, dp(30), 0)
        frame.addView(status, FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(frame, lp(MATCH, 0, dp(8), 0, dp(8), 0).also { it.weight = 1f })

        /* controles de video */
        playBar = hRow(this)
        playBar.setPadding(dp(14), dp(8), dp(14), 0)
        playBtn = label(this, "▶", 20f, C_TEXT, true)
        playBtn.gravity = Gravity.CENTER
        playBtn.background = glass(this, 100, 0x1AFFFFFF, C_LINE2)
        playBtn.setOnClickListener { togglePlay() }
        playBar.addView(playBtn, lp(dp(42), dp(42)))
        seek = SeekBar(this)
        seek.max = 1000
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && durMs > 0) {
                    posMs = durMs * p / 1000
                    updateTime()
                    ph?.removeCallbacks(seekR)
                    ph?.post(seekR)
                }
            }
            override fun onStartTrackingTouch(s: SeekBar?) { stopPlay() }
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        playBar.addView(seek, lp(0, WRAP, dp(8), 0, dp(8), 0).also { it.weight = 1f })
        timeTv = label(this, "0:00", 11f, C_DIM, true)
        playBar.addView(timeTv)
        playBar.visibility = View.GONE
        col.addView(playBar, lp(MATCH, WRAP))

        /* panel inferior con pestañas */
        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setPadding(dp(10), dp(10), dp(10), dp(12))
        tabRow = hRow(this)
        bottom.addView(tabRow, lp(MATCH, WRAP, 0, 0, 0, dp(10)))
        panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        bottom.addView(panel, lp(MATCH, dp(176)))
        col.addView(bottom, lp(MATCH, WRAP))
        setContentView(col)
        buildTabs()
        buildPanel()

        val data = intent?.data
        if (data != null) openUri(data)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopPlay()
        closePlayer()
        pthread?.quitSafely()
        io.shutdown()
        exportExec.shutdown()
        audioExec.shutdown()
    }

    override fun onPause() {
        super.onPause()
        stopPlay()
    }

    /* ------------------------------------------------------------ */
    private fun buildTabs() {
        tabRow.removeAllViews()
        val acc = cam.sw
        tabRow.addView(chip(this, T.t("CÁMARAS", "CAMERAS"), tab == "cams", acc) { tab = "cams"; buildTabs(); buildPanel() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        tabRow.addView(chip(this, T.t("DEGRADACIÓN", "DEGRADATION"), tab == "lvl", acc) { tab = "lvl"; buildTabs(); buildPanel() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        if (isVideo) tabRow.addView(chip(this, T.t("VELOCIDAD", "SPEED"), tab == "spd", acc) { tab = "spd"; buildTabs(); buildPanel() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        tabRow.addView(chip(this, T.t("AJUSTES", "ADJUST"), tab == "adj", acc) { tab = "adj"; buildTabs(); buildPanel() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
        tabRow.addView(chip(this, T.t("FECHA", "DATE"), tab == "date", acc) { tab = "date"; buildTabs(); buildPanel() })
        saveBtn.background = roundBg(acc, 100, this, acc, 1)
    }

    /** Columna con deslizamiento vertical dentro del panel inferior. */
    private fun scrollColumn(): LinearLayout {
        val sv = android.widget.ScrollView(this)
        sv.isVerticalScrollBarEnabled = false
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        sv.addView(col, android.view.ViewGroup.LayoutParams(MATCH, WRAP))
        panel.addView(sv, lp(MATCH, MATCH))
        return col
    }

    private fun buildPanel() {
        panel.removeAllViews()
        when (tab) {
            "cams" -> {
                val cr = hRow(this)
                for ((k, v) in CATS) {
                    cr.addView(chip(this, T.t(v.first, v.second), edCat == k, cam.sw) { edCat = k; buildPanel() }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
                }
                val cs = hScroll(this, cr)
                cs.setOnScrollChangeListener { _, x, _, _, _ -> catScrollX = x }
                panel.addView(cs, lp(MATCH, WRAP, 0, 0, 0, dp(8)))
                cs.post { cs.scrollTo(catScrollX, 0) }
                camRow = hRow(this)
                /* ORIGINAL: el video / la foto sin cámara, para comparar */
                run {
                    val box = LinearLayout(this)
                    box.orientation = LinearLayout.VERTICAL
                    box.gravity = Gravity.CENTER_HORIZONTAL
                    val art = TextView(this)
                    art.text = "◐"
                    art.textSize = 24f
                    art.setTextColor(C_TEXT)
                    art.gravity = Gravity.CENTER
                    art.background = roundBg(0x14FFFFFF, 12, this, if (origMode) C_TEXT else C_LINE, if (origMode) 2 else 1)
                    box.addView(art, lp(dp(74), dp(58)))
                    val n = label(this, T.t("ORIGINAL", "ORIGINAL"), 9.5f, if (origMode) C_TEXT else C_DIM, origMode)
                    n.gravity = Gravity.CENTER
                    box.addView(n, lp(dp(74), WRAP, 0, dp(4), 0, 0))
                    box.tag = "orig"
                    box.setOnClickListener {
                        origMode = true
                        refreshCamSel()
                        render()
                    }
                    camRow.addView(box, lp(WRAP, WRAP, 0, 0, dp(9), 0))
                }
                val favs = prefs.favs
                for (c in camsIn(edCat, favs)) {
                    val box = LinearLayout(this)
                    box.orientation = LinearLayout.VERTICAL
                    box.gravity = Gravity.CENTER_HORIZONTAL
                    val sel = !origMode && c.id == cam.id
                    val art = CamArtView(this, c, 12)
                    art.selectedArt = sel
                    box.addView(art, lp(dp(74), dp(58)))
                    val n = label(this, camTitle(c, favs), 9.5f, if (sel) C_TEXT else C_DIM, sel)
                    n.setSingleLine(true)
                    n.ellipsize = android.text.TextUtils.TruncateAt.END
                    n.gravity = Gravity.CENTER
                    box.addView(n, lp(dp(74), WRAP, 0, dp(4), 0, 0))
                    box.tag = c.id
                    box.setOnLongClickListener {
                        val on = prefs.toggleFav(c.id)
                        Toast.makeText(this, if (on) T.t("★ Agregada a favoritas", "★ Added to favorites") else T.t("Quitada de favoritas", "Removed from favorites"), Toast.LENGTH_SHORT).show()
                        if (edCat == "fav") buildPanel() else n.text = camTitle(c, prefs.favs)
                        true
                    }
                    box.setOnClickListener {
                        cam = c
                        origMode = false
                        prefs.camId = c.id
                        pipe.aeM = 1f; vpipe.aeM = 1f
                        refreshCamSel()
                        buildTabs()
                        render()
                    }
                    camRow.addView(box, lp(WRAP, WRAP, 0, 0, dp(9), 0))
                }
                val hs = hScroll(this, camRow)
                panel.addView(hs, lp(MATCH, WRAP))
                hs.post {
                    for (i in 0 until camRow.childCount) if ((camRow.getChildAt(i) as View).tag == cam.id) { hs.scrollTo(Math.max(0, camRow.getChildAt(i).left - dp(120)), 0); break }
                }
            }
            "lvl" -> {
                val col = scrollColumn()
                col.addView(label(this, T.t("Cuánto se degrada la imagen y el audio de esta cámara", "How much this camera degrades image and audio"), 12f, C_DIM), lp(WRAP, WRAP, 0, 0, 0, dp(10)))
                val lv = hRow(this)
                val names = listOf(T.t("SUAVE", "SOFT"), T.t("MEDIO", "MEDIUM"), T.t("FUERTE", "STRONG"))
                for (i in 1..3) {
                    lv.addView(chip(this, names[i - 1], fx.level == i, cam.sw) {
                        fx.level = i; prefs.level = i; buildPanel(); render()
                    }, lp(0, WRAP, 0, 0, dp(6), 0).also { it.weight = 1f })
                }
                col.addView(lv, lp(MATCH, WRAP))
                col.addView(ErrorsPanel.build(this, prefs, fx, cam.sw) { render() }, lp(MATCH, WRAP, 0, dp(14), 0, dp(8)))
            }
            "spd" -> {
                val col = scrollColumn()
                col.addView(label(this, T.t("Velocidad del video (el audio cambia de tono, como una cinta)", "Video speed (audio changes pitch, like a tape)"), 12f, C_DIM), lp(WRAP, WRAP, 0, 0, 0, dp(10)))
                val sp = hRow(this)
                val vals = floatArrayOf(.5f, .75f, 1f, 1.5f, 2f)
                val names = listOf("½×", "¾×", "1×", "1.5×", "2×")
                for (i in vals.indices) {
                    sp.addView(chip(this, names[i], speed == vals[i], cam.sw) {
                        val was = playing
                        if (was) stopPlay()
                        speed = vals[i]
                        buildPanel()
                        if (was) togglePlay()
                    }, lp(0, WRAP, 0, 0, dp(6), 0).also { it.weight = 1f })
                }
                col.addView(sp, lp(MATCH, WRAP))
            }
            "date" -> {
                val col = scrollColumn()
                col.addView(StampPanel.build(this, prefs) { stampView.cam = cam; stampView.enabled = !origMode; stampView.invalidate() }, lp(MATCH, WRAP))
            }
            "adj" -> {
                val col = scrollColumn()
                col.addView(label(this, T.t("AUDIO DEL VIDEO", "VIDEO AUDIO"), 11f, C_DIM, true), lp(WRAP, WRAP, 0, 0, 0, dp(6)))
                val ar = hRow(this)
                ar.addView(chip(this, T.t("SONIDO DE LA CÁMARA", "CAMERA SOUND"), !prefs.origAudio, cam.sw) {
                    prefs.origAudio = false; refreshAudioFx(); if (playing) startAudio(clockMs(), 0); buildPanel()
                }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
                ar.addView(chip(this, T.t("AUDIO ORIGINAL DEL TELÉFONO", "PHONE'S ORIGINAL AUDIO"), prefs.origAudio, cam.sw) {
                    prefs.origAudio = true; refreshAudioFx(); if (playing) startAudio(clockMs(), 0); buildPanel()
                }, lp(WRAP, WRAP, 0, 0, dp(6), 0))
                col.addView(hScroll(this, ar), lp(MATCH, WRAP, 0, 0, 0, dp(10)))
                col.addView(AdjustPanel(this, prefs, fx, true) { render() }.root, lp(MATCH, WRAP))
            }
        }
    }

    /** Marca la cámara elegida sin reconstruir la lista (así la fila se queda donde estaba). */
    private fun refreshCamSel() {
        if (!::camRow.isInitialized) return
        for (i in 0 until camRow.childCount) {
            val b = camRow.getChildAt(i) as? LinearLayout ?: continue
            val isOrig = b.tag == "orig"
            val sel = if (isOrig) origMode else (!origMode && b.tag == cam.id)
            (b.getChildAt(0) as? CamArtView)?.let { it.selectedArt = sel; it.invalidate() }
            if (isOrig) b.getChildAt(0).background = roundBg(0x14FFFFFF, 12, this, if (sel) C_TEXT else C_LINE, if (sel) 2 else 1)
            (b.getChildAt(1) as? TextView)?.let {
                it.setTextColor(if (sel) C_TEXT else C_DIM)
                it.setTypeface(android.graphics.Typeface.DEFAULT, if (sel) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
        }
    }

    private fun mixC(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = (((a shr sh) and 255) * (1 - t) + ((b shr sh) and 255) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /* ------------------------------------------------------------ */
    private fun openUri(uri: Uri) {
        val mime = contentResolver.getType(uri) ?: ""
        stopPlay()
        status.text = T.t("Cargando…", "Loading…")
        status.visibility = View.VISIBLE
        if (mime.startsWith("image")) loadImage(uri) else loadVideo(uri)
    }

    private fun loadVideo(uri: Uri) {
        io.execute {
            val m = MediaMetadataRetriever()
            try {
                m.setDataSource(this, uri)
                val d = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                var w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                var h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                if (d <= 0 || w <= 0 || h <= 0) throw IllegalStateException("video")
                durMs = d; vw = w; vh = h; vrot = rot
                src = null; srcPx = null
                posMs = 0
                pipe.aeM = 1f; vpipe.aeM = 1f
                ui.post {
                    videoUri = uri
                    pcm = null; afx = null; afxKey = ""
                    preview.setImageDrawable(null)
                    status.visibility = View.GONE
                    playBar.visibility = View.VISIBLE
                    seek.progress = 0
                    updateTime()
                    buildTabs(); buildPanel()
                    openPlayer(uri)
                }
                /* audio del video: se decodifica por trozos y se puede reproducir mientras sigue cargando */
                val sink = PcmSink(Math.max(1L, d / 1000L + 2L).toInt().coerceAtMost(900) * 44100)
                ui.post { if (videoUri == uri) pcm = sink }
                audioExec.execute {
                    try {
                        VideoExporter(this, uri, cam, fx, prefs, 1f).decodeAudioInto(sink, 1.0) { videoUri != uri }
                    } catch (e: Throwable) { sink.done = true }
                }
            } catch (e: Throwable) {
                ui.post { status.text = T.t("No se pudo abrir ese video", "Could not open that video") }
            } finally {
                try { m.release() } catch (e: Exception) { }
            }
        }
    }

    /* ---------------------------------------------------------------- */
    /* Reproductor propio: decodificador secuencial → motor de la cámara  */
    /* (todo en un hilo aparte; el reloj lo marca el audio)               */
    /* ---------------------------------------------------------------- */
    private fun player(): Handler {
        var h = ph
        if (h == null) {
            val t = HandlerThread("retro-preview", android.os.Process.THREAD_PRIORITY_DISPLAY)
            t.start()
            pthread = t
            h = Handler(t.looper)
            ph = h
        }
        return h
    }

    private fun closePlayer() {
        stopAudio()
        val h = ph ?: return
        h.removeCallbacksAndMessages(null)
        h.post {
            try { seqDec?.release() } catch (e: Exception) { }
            seqDec = null
            try { mmr?.release() } catch (e: Exception) { }
            mmr = null
            useRetr = false
            lastW = 0
        }
    }

    private fun openPlayer(uri: Uri) {
        stopPlay()
        closePlayer()
        val h = player()
        h.post {
            try {
                val d = SeqDecoder(this, uri, 480)
                if (d.open()) seqDec = d else { d.release(); useRetr = true }
            } catch (e: Throwable) { useRetr = true }
            showAtP(0)
        }
    }

    private fun toRetriever() {
        useRetr = true
        try { seqDec?.release() } catch (e: Exception) { }
        seqDec = null
    }

    /** Cuadro suelto por el método lento (solo si el decodificador del teléfono no entrega imágenes). */
    private fun fetchRetr(ms: Long): Boolean {
        val uri = videoUri ?: return false
        try {
            var m = mmr
            if (m == null) { m = MediaMetadataRetriever(); m.setDataSource(this, uri); mmr = m }
            val k = Math.min(1f, 480f / Math.max(vw, vh))
            val b = if (Build.VERSION.SDK_INT >= 27)
                m.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, Math.max(2, Math.round(vw * k)), Math.max(2, Math.round(vh * k)))
            else m.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (b == null) return false
            val w = b.width; val hh = b.height
            if (lastFrame.size < w * hh) lastFrame = IntArray(w * hh)
            b.getPixels(lastFrame, 0, w, 0, 0, w, hh)
            b.recycle()
            lastW = w; lastH = hh; frameRot = 0
            return true
        } catch (e: Throwable) { return false }
    }

    private fun takeFrame(d: SeqDecoder) {
        val n = d.fw * d.fh
        if (lastFrame.size < n) lastFrame = IntArray(n)
        System.arraycopy(d.cur, 0, lastFrame, 0, n)
        lastW = d.fw; lastH = d.fh; frameRot = vrot
    }

    /** (hilo del reproductor) Busca la posición y muestra ese cuadro. */
    private fun showAtP(ms: Long) {
        val d = seqDec
        var done = false
        if (d != null && !useRetr) {
            try {
                d.seekTo(ms * 1000)
                if (d.next(ms * 1000 - 30_000)) { takeFrame(d); done = true }
            } catch (e: Throwable) { toRetriever() }
        }
        if (!done && (useRetr || d == null)) done = fetchRetr(ms)
        if (lastW > 0) {
            renderFrameP()
            ui.post { status.visibility = View.GONE }
        } else {
            ui.post {
                preview.setImageDrawable(null)
                status.text = T.t("No se pudo leer este video", "Could not read this video")
                status.visibility = View.VISIBLE
            }
        }
    }

    private val seekR = Runnable { showAtP(posMs) }
    private val rerenderR = Runnable { if (!playing && lastW > 0) renderFrameP() }

    /** (hilo del reproductor) Cámara + ajustes sobre el cuadro actual y lo muestra. */
    private fun renderFrameP() {
        val w = lastW; val h = lastH
        if (w <= 0) return
        val c = cam
        val r = frameRot
        if (origMode) {
            var ob = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            ob.setPixels(lastFrame, 0, w, 0, 0, w, h)
            if (r != 0) {
                val m = Matrix(); m.postRotate(r.toFloat())
                ob = Bitmap.createBitmap(ob, 0, 0, w, h, m, true)
            }
            val fin = ob
            ui.post { preview.setImageBitmap(fin) }
            return
        }
        val land = if (r == 90 || r == 270) h >= w else w >= h
        val dd = Pipeline.dims(c, land, fx.level)
        if (outPx.size != dd[0] * dd[1]) outPx = IntArray(dd[0] * dd[1])
        vpipe.frame(lastFrame, w, h, r, false, 1f, c, land, fx, true, outPx)
        var bm = ring[ri]
        if (bm == null || bm.width != dd[0] || bm.height != dd[1]) { bm = Bitmap.createBitmap(dd[0], dd[1], Bitmap.Config.ARGB_8888); ring[ri] = bm }
        bm.setPixels(outPx, 0, dd[0], 0, 0, dd[0], dd[1])
        val b = bm
        ri = (ri + 1) % ring.size
        val pix = c.pix
        ui.post { preview.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, b).also { it.isFilterBitmap = !pix }) }
    }

    private fun clockMs(): Long {
        val at = audioTrack
        if (audioStarted && audioRun && at != null) {
            val hd = try { at.playbackHeadPosition } catch (e: Exception) { 0 }
            if (hd > 0) return audioBaseMs + hd * 1000L / 44100L
        }
        return wallBase + ((SystemClock.elapsedRealtime() - wallT0) * speed).toLong()
    }

    private var lastUiMs = 0L

    private val stepR = object : Runnable {
        override fun run() {
            if (!playing) return
            val t = clockMs()
            var pts = t
            try {
                val d = seqDec
                if (d != null && !useRetr) {
                    val gap = 1000L / cam.vfps.coerceIn(8, 30)
                    if (!d.next(Math.max(t - 70, lastRenderPts + gap - 8) * 1000)) { loopVideo(); return }
                    takeFrame(d)
                    pts = d.pts / 1000
                } else {
                    if (t >= durMs) { loopVideo(); return }
                    if (!fetchRetr(t)) { ph?.postDelayed(this, 30); return }
                }
            } catch (e: Throwable) {
                toRetriever()
                ph?.post(this)
                return
            }
            var w = pts - clockMs()
            while (w > 2 && playing) {
                try { Thread.sleep(Math.min(w, 20L)) } catch (e: InterruptedException) { }
                w = pts - clockMs()
            }
            if (!playing) return
            renderFrameP()
            lastRenderPts = pts
            posMs = pts
            val now = SystemClock.elapsedRealtime()
            if (now - lastUiMs > 100) {
                lastUiMs = now
                ui.post {
                    if (playing) {
                        seek.progress = (posMs * 1000 / Math.max(1L, durMs)).toInt().coerceIn(0, 1000)
                        updateTime()
                    }
                }
            }
            ph?.post(this)
        }
    }

    @Volatile private var lastRenderPts = -10000L
    private var lastLoopAt = 0L

    /** Al terminar el video vuelve a empezar solo (bucle), sin parar. */
    private fun loopVideo() {
        if (!playing) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLoopAt < 350) {
            /* el decodificador no entrega cuadros: no dar vueltas en falso */
            ui.post { stopPlay() }
            return
        }
        lastLoopAt = now
        /* el audio viejo ya no puede tocar el reloj */
        synchronized(audioLock) { audioRun = false; audioStarted = false }
        wallBase = 0
        wallT0 = now
        posMs = 0
        lastRenderPts = -10000L
        try { seqDec?.seekTo(0) } catch (e: Throwable) { toRetriever() }
        ui.post { if (playing) startAudio(0, 0) }
        ph?.post(stepR)
    }

    /* ---------------------------------------------------------------- */
    private fun loadImage(uri: Uri) {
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
                ui.post {
                    stopPlay(); closePlayer()
                    videoUri = null
                    playBar.visibility = View.GONE
                    status.visibility = View.GONE
                    if (tab == "spd") tab = "cams"
                    buildTabs(); buildPanel()
                    render()
                }
            } else {
                ui.post { status.text = T.t("No se pudo abrir ese archivo", "Could not open that file") }
            }
        }
    }

    /* ------------------------------------------------------------ */
    private fun updateTime() {
        fun f(ms: Long): String { val s = (ms / 1000).toInt(); return String.format("%d:%02d", s / 60, s % 60) }
        timeTv.text = f(posMs) + " / " + f(durMs)
    }

    private fun togglePlay() {
        if (!isVideo) return
        if (playing) { stopPlay(); return }
        if (posMs >= durMs - 100) posMs = 0
        val from = posMs
        playing = true
        playBtn.text = "❚❚"
        wallBase = from
        wallT0 = SystemClock.elapsedRealtime()
        startAudio(from, 0)
        ph?.removeCallbacks(seekR)
        lastRenderPts = -10000L
        ph?.post {
            try { seqDec?.seekTo(from * 1000) } catch (e: Throwable) { toRetriever() }
            stepR.run()
        }
    }

    private fun stopPlay() {
        playing = false
        ph?.removeCallbacks(stepR)
        stopAudio()
        if (::playBtn.isInitialized) playBtn.text = "▶"
    }

    /* ---- audio degradado en vivo: el PCM del video pasa por AudioFx de la cámara elegida, bloque a bloque ---- */
    private fun refreshAudioFx(): Boolean {
        if (pcm == null) return false
        val key = if (origMode || prefs.origAudio) "orig" else cam.id + "|" + fx.level + "|" + fx.audioErr()
        if (key == afxKey) return false
        afxKey = key
        afx = if (origMode || prefs.origAudio) null else AudioFx(cam, fx.level, 44100, fx.audioErr())
        return true
    }

    /** Reproduce el audio desde [fromMs]. limitMs > 0 = solo un fragmento corto (al cambiar de cámara en pausa). */
    private fun startAudio(fromMs: Long, limitMs: Int) {
        stopAudio()
        val p = pcm ?: return
        refreshAudioFx()
        val rate = (44100 * (if (limitMs > 0) 1f else speed)).toInt()
        audioBaseMs = fromMs
        audioStarted = false
        audioRun = true
        val th = Thread {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                var off = (fromMs * 44100L / 1000L).toInt().coerceAtLeast(0)
                var waited = false
                while (audioRun && !p.done && p.size < off + 22050) { waited = true; Thread.sleep(15) }
                if (!audioRun) return@Thread
                if (p.size <= off) return@Thread
                if (waited && playing && limitMs == 0) {
                    val nowMs = clockMs()
                    off = (nowMs * 44100L / 1000L).toInt().coerceAtLeast(0)
                    audioBaseMs = nowMs
                }
                val min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(Math.max(min * 2, 32768))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (rate != 44100) try { track.playbackRate = rate } catch (e: Exception) { }
                synchronized(audioLock) {
                    if (!audioRun) { track.release(); return@Thread }
                    audioTrack = track
                }
                val startOff = off
                val end = if (limitMs > 0) off + limitMs * 44100 / 1000 else Int.MAX_VALUE
                track.play()
                audioStarted = true
                val blk = ShortArray(2048)
                while (audioRun && off < end) {
                    val size = p.size
                    val data = p.data
                    if (off >= size) { if (p.done) break; Thread.sleep(10); continue }
                    val n = Math.min(blk.size, Math.min(size, end) - off)
                    if (n <= 0) break
                    System.arraycopy(data, off, blk, 0, n)
                    afx?.process(blk, n)
                    val w = track.write(blk, 0, n)
                    if (w < 0) break
                    off += n
                }
                if (audioRun && limitMs > 0) { try { track.stop() } catch (e: Exception) { } }
                if (audioRun && limitMs == 0) {
                    /* el audio terminó: espera a que suene lo que falta y pasa al reloj normal */
                    val written = off - startOff
                    var guard = 0
                    while (audioRun && guard++ < 150) {
                        val hd = try { track.playbackHeadPosition } catch (e: Exception) { written }
                        if (hd >= written) break
                        Thread.sleep(10)
                    }
                    if (audioRun) {
                        wallBase = audioBaseMs + written * 1000L / 44100L
                        wallT0 = SystemClock.elapsedRealtime()
                        audioStarted = false
                    }
                }
            } catch (e: Throwable) {
                audioStarted = false
            }
        }
        audioThread = th
        th.start()
    }

    private fun stopAudio() {
        val at: AudioTrack? = synchronized(audioLock) {
            audioRun = false
            audioStarted = false
            val t = audioTrack
            audioTrack = null
            t
        }
        if (at != null) {
            try { at.pause(); at.flush() } catch (e: Exception) { }
        }
        try { audioThread?.join(400) } catch (e: Exception) { }
        audioThread = null
        if (at != null) try { at.release() } catch (e: Exception) { }
    }

    /** Foto: procesa con la cámara elegida; si llegan cambios mientras trabaja, repite al terminar. */
    private fun render() {
        stampView.cam = cam; stampView.enabled = !origMode
        stampView.post { stampView.invalidate() }
        if (isVideo) {
            refreshAudioFx()
            if (!playing) {
                ph?.removeCallbacks(rerenderR)
                ph?.post(rerenderR)
            }
            return
        }
        if (origMode) { src?.let { b -> ui.post { preview.setImageBitmap(b) } }; return }
        if (srcPx == null) return
        if (busy) { pending = true; return }
        busy = true
        io.execute {
            try {
                do {
                    pending = false
                    val b = src
                    val px = srcPx
                    if (b == null || px == null) break
                    val w = b.width; val h = b.height
                    val land = w > h
                    val d = Pipeline.dims(cam, land, fx.level)
                    val out = IntArray(d[0] * d[1])
                    pipe.frame(px, w, h, 0, false, 1f, cam, land, fx, false, out)
                    val bm = Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888)
                    bm.setPixels(out, 0, d[0], 0, 0, d[0], d[1])
                    val pix = cam.pix
                    ui.post {
                        preview.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, bm).also { it.isFilterBitmap = !pix })
                    }
                } while (pending)
            } catch (e: Throwable) {
            }
            busy = false
        }
    }

    /* ------------------------------------------------------------ */
    private fun save() {
        if (origMode) { Toast.makeText(this, T.t("ORIGINAL es solo para comparar: elige una cámara para exportar", "ORIGINAL is for comparing only: pick a camera to export"), Toast.LENGTH_LONG).show(); return }
        if (isVideo) { exportVideo(); return }
        val b = src
        if (b == null) { Toast.makeText(this, T.t("Primero importa una foto o un video", "Import a photo or a video first"), Toast.LENGTH_SHORT).show(); return }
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

    private fun exportVideo() {
        val uri = videoUri ?: return
        stopPlay()
        closePlayer()
        val c = cam
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(22), dp(20), dp(22), dp(18))
        box.background = roundBg(C_PANEL, 18, this, C_LINE2, 1)
        box.addView(label(this, T.t("Exportando video…", "Exporting video…"), 16f, C_TEXT, true))
        box.addView(label(this, (if (T.en) c.nameEn else c.name) + " · " + T.t("imagen y audio de la cámara", "camera image and audio"), 12f, C_DIM), lp(WRAP, WRAP, 0, dp(4), 0, dp(14)))
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        pb.max = 1000
        pb.progressTintList = android.content.res.ColorStateList.valueOf(c.sw)
        box.addView(pb, lp(MATCH, WRAP))
        val pct = label(this, "0%", 12f, C_DIM, true)
        box.addView(pct, lp(WRAP, WRAP, 0, dp(6), 0, dp(10)))
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        box.addView(chip(this, T.t("CANCELAR", "CANCEL"), false) { cancel.set(true) }, lp(WRAP, WRAP))
        dlg.setContentView(box)
        dlg.setCancelable(false)
        dlg.window?.let { w ->
            w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * .88f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dlg.show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val sp = speed
        exportExec.execute {
            val ex = VideoExporter(this, uri, c, fx, prefs, sp)
            val t0 = SystemClock.elapsedRealtime()
            var lastP = 0L
            val r = ex.run({ p ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastP > 250 || p >= 1f) {
                    lastP = now
                    val eta = if (p > .03f) ((now - t0) * (1f - p) / p / 1000f).toInt() else -1
                    ui.post {
                        pb.progress = (p * 1000).toInt()
                        pct.text = (p * 100).toInt().toString() + "%" + (if (eta >= 0) "  ·  " + T.t("faltan ~", "~") + (if (eta >= 60) "${eta / 60} min ${eta % 60} s" else "$eta s") + T.t("", " left") else "")
                    }
                }
            }, { cancel.get() })
            ui.post {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                try { dlg.dismiss() } catch (e: Exception) { }
                if (videoUri == uri) openPlayer(uri)
                if (r.uri != null) {
                    Toast.makeText(this, T.t("Video guardado en RetroCam", "Video saved to RetroCam"), Toast.LENGTH_LONG).show()
                } else if (r.error == "cancel") {
                    Toast.makeText(this, T.t("Exportación cancelada", "Export cancelled"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, T.t("No se pudo exportar el video", "Could not export the video") + " (" + r.error + ")", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
