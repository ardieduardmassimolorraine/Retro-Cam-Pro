package com.retrocam.app

import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Galería de RetroCam: cuadrícula con filtro por tipo y por cámara, visor, compartir, borrar y editar. */
class GalleryActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var grid: GridView
    private lateinit var typeRow: LinearLayout
    private lateinit var gridHost: SwipeLayout
    private lateinit var title: TextView
    private lateinit var empty: TextView
    private lateinit var camBar: LinearLayout
    private lateinit var camBarScroll: android.widget.HorizontalScrollView
    private var camBarX = 0
    private lateinit var viewer: FrameLayout
    private lateinit var viewerBody: SwipeLayout
    private var curIdx = 0

    private val io = Executors.newFixedThreadPool(3)
    private val ui = Handler(Looper.getMainLooper())
    private var all: List<MediaSaver.Item> = emptyList()
    private var shown: List<MediaSaver.Item> = emptyList()
    private var typeFilter = "all"
    private var camFilter = ""
    private var camSections: List<String> = listOf("")
    private var current: MediaSaver.Item? = null
    private val cache = LruCache<String, Bitmap>(80)

    /** Contenedor que detecta el deslizamiento horizontal del dedo (siguiente / anterior). */
    private class SwipeLayout(ctx: android.content.Context) : FrameLayout(ctx) {
        var onSwipe: ((Int) -> Unit)? = null
        var blocked: (() -> Boolean)? = null
        private var dx0 = 0f
        private var dy0 = 0f
        private var swiping = false
        private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop * 2
        private val minDist = 70f * ctx.resources.displayMetrics.density

        override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.pointerCount > 1 || blocked?.invoke() == true) { swiping = false; return false }
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { dx0 = e.x; dy0 = e.y; swiping = false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - dx0
                    val dy = e.y - dy0
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.6f) swiping = true
                }
            }
            return swiping
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> return true
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = e.x - dx0
                    if (swiping && Math.abs(dx) > minDist) onSwipe?.invoke(if (dx < 0) 1 else -1)
                    swiping = false
                }
                android.view.MotionEvent.ACTION_CANCEL -> swiping = false
            }
            return true
        }
    }

    private class Square(ctx: android.content.Context) : FrameLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, w) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        T.en = prefs.lang == "en"

        val root = FrameLayout(this)
        root.setBackgroundColor(C_BG)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val head = hRow(this)
        head.setPadding(dp(8), dp(8), dp(12), dp(6))
        val back = label(this, "←", 24f, C_TEXT, true)
        back.setPadding(dp(10), 0, dp(14), 0)
        back.setOnClickListener { finish() }
        head.addView(back)
        title = label(this, T.t("GALERÍA", "GALLERY"), 18f, C_TEXT, true)
        head.addView(title, lp(0, WRAP).also { it.weight = 1f })
        col.addView(head, lp(MATCH, WRAP))

        /* arriba: TODO / FOTOS / VIDEOS; deslizar de lado cambia de cámara */
        typeRow = hRow(this)
        typeRow.setPadding(dp(12), 0, dp(12), dp(8))
        col.addView(typeRow, lp(MATCH, WRAP))

        val frame = FrameLayout(this)
        grid = GridView(this)
        grid.numColumns = 3
        grid.horizontalSpacing = dp(3)
        grid.verticalSpacing = dp(3)
        grid.setPadding(dp(3), dp(3), dp(3), dp(3))
        grid.clipToPadding = false
        gridHost = SwipeLayout(this)
        gridHost.onSwipe = { d -> stepSection(d) }
        gridHost.addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        frame.addView(gridHost, FrameLayout.LayoutParams(MATCH, MATCH))
        empty = label(this, T.t("Aún no hay fotos ni videos.\nToma uno con el obturador.", "No photos or videos yet.\nTake one with the shutter."), 14f, C_DIM)
        empty.gravity = Gravity.CENTER
        empty.visibility = View.GONE
        frame.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH))
        col.addView(frame, lp(MATCH, 0).also { it.weight = 1f })

        /* abajo: una cámara por chip (tocar otra vez para ver todas) */
        camBar = hRow(this)
        camBarScroll = hScroll(this, camBar)
        camBarScroll.setPadding(dp(12), dp(8), dp(12), dp(10))
        camBarScroll.clipToPadding = false
        camBarScroll.setBackgroundColor(0xFF0B0B0E.toInt())
        camBarScroll.setOnScrollChangeListener { _, x, _, _, _ -> camBarX = x }
        col.addView(camBarScroll, lp(MATCH, WRAP))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        /* visor a pantalla completa */
        viewer = FrameLayout(this)
        viewer.setBackgroundColor(Color.BLACK)
        viewer.visibility = View.GONE
        viewerBody = SwipeLayout(this)
        viewerBody.onSwipe = { d -> step(d) }
        viewer.addView(viewerBody, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(viewer, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)

        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> if (pos < shown.size) { curIdx = pos; openItem(shown[pos]) } }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewer.visibility == View.VISIBLE) closeViewer() else finish()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    private fun reload() {
        io.execute {
            val l = MediaSaver.list(this)
            ui.post {
                all = l
                buildFilters()
                applyFilter()
                /* si todavía se guarda una foto, vuelve a mirar en un momento */
                if (MediaSaver.inFlight > 0) ui.postDelayed({ if (!isDestroyed) reload() }, 700)
            }
        }
    }

    private fun typeItems(): List<MediaSaver.Item> = when (typeFilter) {
        "photo" -> all.filter { !it.video }
        "video" -> all.filter { it.video }
        else -> all
    }

    private fun buildFilters() {
        /* tipo */
        typeRow.removeAllViews()
        fun addType(key: String, text: String) {
            val c = chip(this, text, typeFilter == key) { typeFilter = key; buildFilters(); applyFilter() }
            typeRow.addView(c, lp(0, WRAP, 0, 0, dp(6), 0).also { it.weight = 1f })
        }
        addType("all", T.t("TODO", "ALL") + " · " + all.size)
        addType("photo", T.t("FOTOS", "PHOTOS") + " · " + all.count { !it.video })
        addType("video", "VIDEOS · " + all.count { it.video })

        /* secciones por cámara (solo las que tienen algo en este tipo) */
        val items = typeItems()
        val ids = Cams.all.map { it.id }.filter { id -> items.any { it.camId == id } }
        camSections = listOf("") + ids
        if (!camSections.contains(camFilter)) camFilter = ""
        camBar.removeAllViews()
        for (id in ids) {
            val c = Cams.byId(id)
            val n = items.count { it.camId == id }
            val ch = chip(this, (if (T.en) c.nameEn else c.name) + " · " + n, camFilter == id, c.sw) {
                camFilter = if (camFilter == id) "" else id
                buildFilters()
                applyFilter()
            }
            ch.tag = id
            camBar.addView(ch, lp(WRAP, WRAP, 0, 0, dp(7), 0))
        }
        camBarScroll.visibility = if (ids.isEmpty()) View.GONE else View.VISIBLE
        camBarScroll.post {
            var target = camBarX
            if (camFilter.isNotEmpty()) for (i in 0 until camBar.childCount) {
                val v = camBar.getChildAt(i)
                if (v.tag == camFilter) { target = Math.max(0, v.left - dp(60)); break }
            }
            camBarScroll.scrollTo(target, 0)
        }
    }

    /** Deslizar la cuadrícula a un lado cambia a la cámara siguiente / anterior. */
    private fun stepSection(d: Int) {
        val i = camSections.indexOf(camFilter)
        val n = i + d
        if (n < 0 || n >= camSections.size) return
        camFilter = camSections[n]
        buildFilters()
        applyFilter()
        grid.translationX = if (d > 0) grid.width * .3f else -grid.width * .3f
        grid.alpha = .3f
        grid.animate().translationX(0f).alpha(1f).setDuration(180).start()
    }

    private fun applyFilter() {
        shown = typeItems().let { l -> if (camFilter.isEmpty()) l else l.filter { it.camId == camFilter } }
        val cm = Cams.all.firstOrNull { it.id == camFilter }
        title.text = T.t("GALERÍA", "GALLERY") + (if (cm != null) "  ·  " + (if (T.en) cm.nameEn else cm.name) else "") + "  ·  " + shown.size
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val cell: Square
            val img: ImageView
            val tag: TextView
            if (convertView == null) {
                cell = Square(this@GalleryActivity)
                cell.setBackgroundColor(C_CHIP)
                img = ImageView(this@GalleryActivity)
                img.scaleType = ImageView.ScaleType.CENTER_CROP
                cell.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
                tag = label(this@GalleryActivity, "", 10f, Color.WHITE, true)
                tag.setBackgroundColor(0x99000000.toInt())
                tag.setPadding(dp(4), dp(1), dp(4), dp(1))
                cell.addView(tag, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START))
                cell.tag = arrayOf<View>(img, tag)
            } else {
                cell = convertView as Square
            }
            @Suppress("UNCHECKED_CAST")
            val parts = cell.tag as Array<View>
            val iv = parts[0] as ImageView
            val tg = parts[1] as TextView
            val it = shown[position]
            val cam = Cams.all.firstOrNull { c -> c.id == it.camId }
            tg.text = (if (it.video) "▶ " else "") + (cam?.name ?: "")
            tg.visibility = if (tg.text.isEmpty()) View.GONE else View.VISIBLE
            val key = it.uri.toString()
            iv.tag = key
            val hit = cache.get(key)
            if (hit != null) {
                iv.setImageBitmap(hit)
            } else {
                iv.setImageDrawable(null)
                io.execute {
                    val b = loadThumb(it)
                    if (b != null) {
                        cache.put(key, b)
                        ui.post { if (iv.tag == key) iv.setImageBitmap(b) }
                    }
                }
            }
            return cell
        }
    }

    @Suppress("DEPRECATION")
    private fun loadThumb(it: MediaSaver.Item): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                contentResolver.loadThumbnail(it.uri, Size(320, 320), null)
            } else {
                val id = ContentUris.parseId(it.uri)
                if (it.video) MediaStore.Video.Thumbnails.getThumbnail(contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                else MediaStore.Images.Thumbnails.getThumbnail(contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
            }
        } catch (e: Exception) { null }
    }

    /* ---------------------------------------------------------------- */
    private fun openItem(it: MediaSaver.Item) {
        current = it
        viewerBody.removeAllViews()
        viewerBody.blocked = null
        if (it.video) {
            val vv = VideoView(this)
            val mc = MediaController(this)
            mc.setAnchorView(vv)
            vv.setMediaController(mc)
            vv.setVideoURI(it.uri)
            vv.setOnPreparedListener { mp -> mp.isLooping = true; vv.start() }
            viewerBody.addView(vv, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        } else {
            val iv = ZoomImageView(this)
            viewerBody.blocked = { iv.zoomed }
            viewerBody.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
            io.execute {
                val b = decode(it)
                ui.post { if (current === it && b != null) iv.setImageBitmap(b) }
            }
        }
        /* barra de acciones */
        val bar = hRow(this)
        bar.setBackgroundColor(0x99000000.toInt())
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        bar.addView(label(this, "✕", 22f, Color.WHITE, true).also { v -> v.setPadding(dp(12), dp(4), dp(12), dp(4)); v.setOnClickListener { closeViewer() } })
        val cam0 = Cams.all.firstOrNull { c -> c.id == it.camId }
        val info = label(this, "${curIdx + 1} / ${shown.size}" + (if (cam0 != null) "  ·  " + (if (T.en) cam0.nameEn else cam0.name) else ""), 12f, Color.WHITE, true)
        info.gravity = Gravity.CENTER
        bar.addView(info, lp(0, WRAP).also { p -> p.weight = 1f })
        run {
            bar.addView(chip(this, T.t("EDITAR", "EDIT"), true) {
                val i = Intent(this, EditorActivity::class.java)
                i.data = it.uri
                startActivity(i)
            }, lp(WRAP, WRAP, 0, 0, dp(8), 0))
        }
        bar.addView(chip(this, T.t("COMPARTIR", "SHARE"), false) { share(it) }, lp(WRAP, WRAP, 0, 0, dp(8), 0))
        bar.addView(chip(this, T.t("BORRAR", "DELETE"), false) { confirmDelete(it) })
        viewerBody.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
        if (shown.size > 1) {
            if (curIdx > 0) {
                val l = label(this, "‹", 30f, Color.WHITE)
                l.gravity = Gravity.CENTER
                l.background = roundBg(0x66000000, 24, this)
                l.setOnClickListener { step(-1) }
                viewerBody.addView(l, FrameLayout.LayoutParams(dp(44), dp(60), Gravity.START or Gravity.CENTER_VERTICAL).also { p -> p.setMargins(dp(6), 0, 0, 0) })
            }
            if (curIdx < shown.size - 1) {
                val r = label(this, "›", 30f, Color.WHITE)
                r.gravity = Gravity.CENTER
                r.background = roundBg(0x66000000, 24, this)
                r.setOnClickListener { step(1) }
                viewerBody.addView(r, FrameLayout.LayoutParams(dp(44), dp(60), Gravity.END or Gravity.CENTER_VERTICAL).also { p -> p.setMargins(0, 0, dp(6), 0) })
            }
        }
        viewer.visibility = View.VISIBLE
    }

    private fun step(d: Int) {
        val n = curIdx + d
        if (n < 0 || n >= shown.size) return
        curIdx = n
        openItem(shown[n])
        viewerBody.translationX = if (d > 0) viewerBody.width * .35f else -viewerBody.width * .35f
        viewerBody.alpha = .3f
        viewerBody.animate().translationX(0f).alpha(1f).setDuration(200).start()
    }

    private fun closeViewer() {
        for (i in 0 until viewerBody.childCount) {
            val v = viewerBody.getChildAt(i)
            if (v is VideoView) v.stopPlayback()
        }
        viewerBody.removeAllViews()
        viewer.visibility = View.GONE
        current = null
    }

    private fun decode(it: MediaSaver.Item): Bitmap? {
        return try {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            contentResolver.openInputStream(it.uri)?.use { s -> BitmapFactory.decodeStream(s, null, o) }
            var sample = 1
            while (o.outWidth / sample > 2200 || o.outHeight / sample > 2200) sample *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = sample
            contentResolver.openInputStream(it.uri)?.use { s -> BitmapFactory.decodeStream(s, null, o2) }
        } catch (e: Throwable) { null }
    }

    private fun share(it: MediaSaver.Item) {
        val i = Intent(Intent.ACTION_SEND)
        i.type = if (it.video) "video/mp4" else (if (it.name.endsWith(".png")) "image/png" else "image/jpeg")
        i.putExtra(Intent.EXTRA_STREAM, it.uri)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, T.t("Compartir", "Share")))
    }

    private fun confirmDelete(it: MediaSaver.Item) {
        AlertDialog.Builder(this)
            .setMessage(T.t("¿Borrar esto de la galería?", "Delete this from the gallery?"))
            .setPositiveButton(T.t("Borrar", "Delete")) { _, _ ->
                try {
                    contentResolver.delete(it.uri, null, null)
                    closeViewer()
                    reload()
                } catch (e: Exception) {
                    Toast.makeText(this, T.t("No se pudo borrar", "Could not delete"), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(T.t("Cancelar", "Cancel"), null)
            .show()
    }
}
