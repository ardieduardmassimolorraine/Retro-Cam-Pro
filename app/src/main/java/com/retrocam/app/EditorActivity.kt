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
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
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

    /* foto */
    private var src: Bitmap? = null
    private var srcPx: IntArray? = null

    /* video */
    private var videoUri: Uri? = null
    private lateinit var tv: TextureView
    private lateinit var frame: FrameLayout
    private var tvSurface: Surface? = null
    private var mp: MediaPlayer? = null
    private var grabBmp: Bitmap? = null
    private var rawPcm: ShortArray? = null
    private var procPcm: ShortArray? = null
    private var procKey = ""
    private var audioTrack: AudioTrack? = null
    private var audioThread: Thread? = null
    @Volatile private var audioRun = false
    private val audioExec = Executors.newSingleThreadExecutor()
    private var vw = 0
    private var vh = 0
    private var durMs = 0L
    @Volatile private var posMs = 0L
    private var speed = 1f
    private var playing = false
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
        tv = TextureView(this)
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                tvSurface = Surface(st)
                mp?.let { try { it.setSurface(tvSurface) } catch (e: Exception) { } }
            }
            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean { tvSurface = null; return true }
            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        }
        frame.addView(tv, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
        preview = ImageView(this)
        preview.setBackgroundColor(Color.BLACK)
        preview.scaleType = ImageView.ScaleType.FIT_CENTER
        frame.addView(preview, FrameLayout.LayoutParams(MATCH, MATCH))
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
                    try { mp?.seekTo(posMs.toInt(), MediaPlayer.SEEK_CLOSEST) } catch (e: Exception) { }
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
        bottom.addView(panel, lp(MATCH, dp(112)))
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
        releasePlayer()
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
        tabRow.addView(chip(this, T.t("AJUSTES", "ADJUST"), false) {
            showSheet(this, AdjustPanel(this, prefs, fx) { render() }.root)
        })
        saveBtn.background = roundBg(acc, 100, this, acc, 1)
    }

    private fun buildPanel() {
        panel.removeAllViews()
        when (tab) {
            "cams" -> {
                camRow = hRow(this)
                for (c in Cams.all) {
                    val box = LinearLayout(this)
                    box.orientation = LinearLayout.VERTICAL
                    box.gravity = Gravity.CENTER_HORIZONTAL
                    val sel = c.id == cam.id
                    val sq = FrameLayout(this)
                    val g = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(mixC(c.sw, 0xFFFFFFFF.toInt(), .22f), c.sw, mixC(c.sw, 0xFF000000.toInt(), .45f)))
                    g.cornerRadius = dp(12).toFloat()
                    if (sel) g.setStroke(dp(2), 0xFFF4F3EF.toInt()) else g.setStroke(dp(1), C_LINE2)
                    sq.background = g
                    val mpT = label(this, c.mp, 10f, 0xE6FFFFFF.toInt(), true)
                    mpT.typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
                    mpT.setShadowLayer(3f, 0f, 1f, 0xAA000000.toInt())
                    sq.addView(mpT, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    box.addView(sq, lp(dp(60), dp(60)))
                    val n = label(this, if (T.en) c.nameEn else c.name, 9.5f, if (sel) C_TEXT else C_DIM, sel)
                    n.setSingleLine(true)
                    n.ellipsize = android.text.TextUtils.TruncateAt.END
                    n.gravity = Gravity.CENTER
                    box.addView(n, lp(dp(66), WRAP, 0, dp(5), 0, 0))
                    box.setOnClickListener {
                        cam = c
                        prefs.camId = c.id
                        pipe.aeM = 1f
                        buildTabs(); buildPanel(); render()
                    }
                    camRow.addView(box, lp(WRAP, WRAP, 0, 0, dp(9), 0))
                }
                                val hs = hScroll(this, camRow)
                panel.addView(hs, lp(MATCH, WRAP))
                hs.post {
                    for (i in 0 until camRow.childCount) if (Cams.all[i].id == cam.id) { hs.scrollTo(Math.max(0, camRow.getChildAt(i).left - dp(120)), 0); break }
                }
            }
            "lvl" -> {
                panel.addView(label(this, T.t("Cuánto se degrada la imagen y el audio de esta cámara", "How much this camera degrades image and audio"), 12f, C_DIM), lp(WRAP, WRAP, 0, 0, 0, dp(10)))
                val lv = hRow(this)
                val names = listOf(T.t("SUAVE", "SOFT"), T.t("MEDIO", "MEDIUM"), T.t("FUERTE", "STRONG"))
                for (i in 1..3) {
                    lv.addView(chip(this, names[i - 1], fx.level == i, cam.sw) {
                        fx.level = i; prefs.level = i; buildPanel(); render()
                    }, lp(0, WRAP, 0, 0, dp(6), 0).also { it.weight = 1f })
                }
                panel.addView(lv, lp(MATCH, WRAP))
            }
            "spd" -> {
                panel.addView(label(this, T.t("Velocidad del video (el audio cambia de tono, como una cinta)", "Video speed (audio changes pitch, like a tape)"), 12f, C_DIM), lp(WRAP, WRAP, 0, 0, 0, dp(10)))
                val sp = hRow(this)
                val vals = floatArrayOf(.5f, 1f, 1.5f, 2f)
                val names = listOf("½×", "1×", "1.5×", "2×")
                for (i in vals.indices) {
                    sp.addView(chip(this, names[i], speed == vals[i], cam.sw) { speed = vals[i]; buildPanel() }, lp(0, WRAP, 0, 0, dp(6), 0).also { it.weight = 1f })
                }
                panel.addView(sp, lp(MATCH, WRAP))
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
        if (mime.startsWith("video")) loadVideo(uri) else loadImage(uri)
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
                durMs = d; vw = w; vh = h
                src = null; srcPx = null
                posMs = 0
                pipe.aeM = 1f
                ui.post {
                    videoUri = uri
                    rawPcm = null; procPcm = null; procKey = ""
                    status.visibility = View.GONE
                    playBar.visibility = View.VISIBLE
                    seek.progress = 0
                    updateTime()
                    buildTabs(); buildPanel()
                    setupVideoView()
                    preparePlayer(uri)
                }
                /* audio del video, decodificado una vez; luego se degrada con la cámara elegida */
                audioExec.execute {
                    try {
                        val pcm = VideoExporter(this, uri, cam, fx, prefs, 1f).decodeAudio()
                        ui.post { if (videoUri == uri) { rawPcm = pcm; ensureAudio() } }
                    } catch (e: Throwable) { }
                }
            } catch (e: Throwable) {
                ui.post { status.text = T.t("No se pudo abrir ese video", "Could not open that video") }
            } finally {
                try { m.release() } catch (e: Exception) { }
            }
        }
    }

    /** Ajusta el TextureView (fuente de los cuadros) al formato del video para no deformar la captura. */
    private fun setupVideoView() {
        frame.post {
            val fw = frame.width.toFloat(); val fh = frame.height.toFloat()
            if (fw <= 0 || fh <= 0 || vw <= 0) return@post
            val k = Math.min(fw / vw, fh / vh)
            tv.layoutParams = FrameLayout.LayoutParams(Math.max(2, (vw * k).toInt()), Math.max(2, (vh * k).toInt()), Gravity.CENTER)
            val gl = Math.min(1f, 640f / Math.max(vw, vh))
            grabBmp = Bitmap.createBitmap(Math.max(2, Math.round(vw * gl)), Math.max(2, Math.round(vh * gl)), Bitmap.Config.ARGB_8888)
        }
    }

    private fun releasePlayer() {
        stopAudio()
        mp?.let { try { it.stop() } catch (e: Exception) { }; try { it.release() } catch (e: Exception) { } }
        mp = null
    }

    private fun preparePlayer(uri: Uri) {
        releasePlayer()
        val m = MediaPlayer()
        mp = m
        try {
            m.setDataSource(this, uri)
            tvSurface?.let { m.setSurface(it) }
            m.setVolume(0f, 0f)
            m.setOnPreparedListener {
                tvSurface?.let { sf -> try { m.setSurface(sf) } catch (e: Exception) { } }
                m.seekTo(0, MediaPlayer.SEEK_CLOSEST)
            }
            m.setOnSeekCompleteListener { ui.postDelayed({ if (!playing) grabAndRender() }, 70) }
            m.setOnCompletionListener {
                stopPlay()
                posMs = 0; seek.progress = 0; updateTime()
                try { m.seekTo(0, MediaPlayer.SEEK_CLOSEST) } catch (e: Exception) { }
            }
            m.setOnErrorListener { _, _, _ ->
                stopPlay()
                status.text = T.t("Este video no se puede reproducir en el editor", "This video can't be played in the editor")
                status.visibility = View.VISIBLE
                true
            }
            m.prepareAsync()
        } catch (e: Throwable) {
            status.text = T.t("No se pudo abrir ese video", "Could not open that video")
            status.visibility = View.VISIBLE
        }
    }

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
                    stopPlay(); releasePlayer()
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

    private val playTick = object : Runnable {
        override fun run() {
            if (!playing) return
            val m = mp
            if (m != null) {
                try {
                    posMs = m.currentPosition.toLong()
                    seek.progress = (posMs * 1000 / Math.max(1L, durMs)).toInt().coerceIn(0, 1000)
                    updateTime()
                } catch (e: Exception) { }
                if (!busy) grabAndRender()
            }
            ui.postDelayed(this, 40)
        }
    }

    private fun togglePlay() {
        val m = mp ?: return
        if (!isVideo) return
        if (playing) { stopPlay(); return }
        try {
            if (posMs >= durMs - 100) { m.seekTo(0, MediaPlayer.SEEK_CLOSEST); posMs = 0 }
            m.start()
            playing = true
            playBtn.text = "❚❚"
            startAudio(m.currentPosition.toLong())
            ui.post(playTick)
        } catch (e: Exception) { }
    }

    private fun stopPlay() {
        playing = false
        ui.removeCallbacks(playTick)
        try { mp?.let { if (it.isPlaying) it.pause() } } catch (e: Exception) { }
        stopAudio()
        if (::playBtn.isInitialized) playBtn.text = "▶"
    }

    /* ---- audio degradado en vivo: PCM del video pasado por AudioFx de la cámara elegida ---- */
    private fun ensureAudio() {
        val raw = rawPcm ?: return
        val key = cam.id + "|" + fx.level
        if (key == procKey) return
        val c = cam; val lv = fx.level; val uri = videoUri
        audioExec.execute {
            val out = raw.copyOf()
            val f = AudioFx(c.audio, lv, 44100)
            var o = 0
            val blk = ShortArray(2048)
            while (o < out.size) {
                val n = Math.min(blk.size, out.size - o)
                System.arraycopy(out, o, blk, 0, n)
                f.process(blk, n)
                System.arraycopy(blk, 0, out, o, n)
                o += n
            }
            ui.post {
                if (videoUri == uri) {
                    procPcm = out; procKey = c.id + "|" + lv
                    if (playing) startAudio(posMs)
                }
            }
        }
    }

    private fun startAudio(fromMs: Long) {
        stopAudio()
        val pcm = procPcm ?: return
        try {
            val min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val at = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(min, 16384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack = at
            var off = (fromMs * 44100L / 1000L).toInt().coerceIn(0, pcm.size)
            audioRun = true
            at.play()
            audioThread = Thread {
                try {
                    while (audioRun && off < pcm.size) {
                        val n = Math.min(4096, pcm.size - off)
                        val w = at.write(pcm, off, n)
                        if (w < 0) break
                        off += w
                    }
                } catch (e: Exception) { }
            }.also { it.start() }
        } catch (e: Throwable) { audioTrack = null }
    }

    private fun stopAudio() {
        audioRun = false
        val at = audioTrack
        audioTrack = null
        if (at != null) {
            try { at.pause(); at.flush() } catch (e: Exception) { }
        }
        try { audioThread?.join(300) } catch (e: Exception) { }
        audioThread = null
        if (at != null) try { at.release() } catch (e: Exception) { }
    }

    /** Toma el cuadro actual del reproductor, lo pasa por la cámara y lo muestra. */
    private fun grabAndRender() {
        val g = grabBmp ?: return
        if (busy) { pending = true; return }
        try { tv.getBitmap(g) } catch (e: Throwable) { return }
        val w = g.width; val h = g.height
        val px = IntArray(w * h)
        g.getPixels(px, 0, w, 0, 0, w, h)
        busy = true
        val c = cam
        io.execute {
            try {
                val land = w > h
                val d = Pipeline.dims(c, land, fx.level)
                val out = IntArray(d[0] * d[1])
                pipe.frame(px, w, h, 0, false, 1f, c, land, fx, true, out)
                val bm = Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888)
                bm.setPixels(out, 0, d[0], 0, 0, d[0], d[1])
                val pix = c.pix
                ui.post {
                    preview.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, bm).also { it.isFilterBitmap = !pix })
                    busy = false
                    if (pending && !playing) { pending = false; grabAndRender() }
                    pending = false
                }
            } catch (e: Throwable) { ui.post { busy = false } }
        }
    }

    /** Foto: procesa con la cámara elegida; si llegan cambios mientras trabaja, repite al terminar. */
    private fun render() {
        if (isVideo) { ensureAudio(); if (!playing) ui.postDelayed({ grabAndRender() }, 30); return }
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
            val r = ex.run({ p -> ui.post { pb.progress = (p * 1000).toInt(); pct.text = (p * 100).toInt().toString() + "%" } }, { cancel.get() })
            ui.post {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                try { dlg.dismiss() } catch (e: Exception) { }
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
