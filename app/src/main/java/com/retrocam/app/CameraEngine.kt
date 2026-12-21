package com.retrocam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Cámara nativa (CameraX): recibe los cuadros reales del sensor, los pasa por el motor de RetroCam
 * y los entrega ya procesados al visor y al grabador. La orientación sale del acelerómetro
 * (targetRotation), así que la foto y el video salen derechos y en horizontal de verdad.
 */
class CameraEngine(private val act: AppCompatActivity, private val prefs: Prefs) {

    interface Listener {
        fun onFrame(bmp: Bitmap, land: Boolean)
        fun onCameraState(ok: Boolean, hasFlash: Boolean, msg: String?)
        /** Ángulo del teléfono ajustado a 0/90/180/270 (para girar solo el visor y los botones). */
        fun onDeviceAngle(angle: Int) {}
    }

    var listener: Listener? = null
    val fx = Fx()
    @Volatile var cam: Cam = Cams.byId(prefs.camId)
    @Volatile var zoom = 1f
    @Volatile var front = prefs.front
    @Volatile var deviceAngle = 0
    @Volatile var lastLand = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val procExec = Executors.newSingleThreadExecutor()
    private val photoExec = Executors.newSingleThreadExecutor()
    private val pipe = Pipeline()
    private val photoPipe = Pipeline()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var analysis: ImageAnalysis? = null
    private var capture: ImageCapture? = null
    private var rotation = Surface.ROTATION_0

    private var srcBuf = IntArray(0)
    private var outBuf = IntArray(0)
    private val bmps = arrayOfNulls<Bitmap>(2)
    private var bi = 0

    @Volatile private var recorder: VideoRecorder? = null
    @Volatile private var recLock = false
    private var recLand = false

    private val orient = object : OrientationEventListener(act) {
        override fun onOrientationChanged(o: Int) {
            if (o == ORIENTATION_UNKNOWN) return
            val snap = (((o + 45) / 90) % 4) * 90
            if (snap != deviceAngle) { deviceAngle = snap; listener?.onDeviceAngle(snap) }
            val r = when (o) {
                in 45..134 -> Surface.ROTATION_270
                in 135..224 -> Surface.ROTATION_180
                in 225..314 -> Surface.ROTATION_90
                else -> Surface.ROTATION_0
            }
            if (r != rotation) {
                rotation = r
                analysis?.targetRotation = r
                capture?.targetRotation = r
            }
        }
    }

    val isRecording: Boolean get() = recorder != null

    fun start() {
        if (orient.canDetectOrientation()) orient.enable()
        val f = ProcessCameraProvider.getInstance(act)
        f.addListener({
            try {
                provider = f.get()
                bind()
            } catch (e: Exception) {
                listener?.onCameraState(false, false, e.message)
            }
        }, ContextCompat.getMainExecutor(act))
    }

    fun stop() {
        orient.disable()
        try { provider?.unbindAll() } catch (e: Exception) { }
        camera = null
    }

    fun shutdown() {
        stop()
        procExec.shutdown()
        photoExec.shutdown()
    }

    private fun selector(): CameraSelector =
        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    fun bind() {
        val p = provider ?: return
        try {
            p.unbindAll()
            val rsLive = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
            val rsPhoto = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(1600, 1200), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
            val an = ImageAnalysis.Builder()
                .setResolutionSelector(rsLive)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setTargetRotation(rotation)
                .build()
            an.setAnalyzer(procExec, ImageAnalysis.Analyzer { image ->
                try { handle(image) } catch (e: Throwable) { } finally { image.close() }
            })
            val cap = ImageCapture.Builder()
                .setResolutionSelector(rsPhoto)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setJpegQuality(92)
                .setTargetRotation(rotation)
                .build()
            analysis = an
            capture = cap
            val c = p.bindToLifecycle(act, selector(), an, cap)
            camera = c
            listener?.onCameraState(true, c.cameraInfo.hasFlashUnit(), null)
        } catch (e: Exception) {
            if (front) {
                /* sin cámara frontal: vuelve a la trasera */
                front = false
                prefs.front = false
                bind()
            } else {
                listener?.onCameraState(false, false, e.message)
            }
        }
    }

    fun switchCamera() {
        front = !front
        prefs.front = front
        bind()
    }

    fun setTorch(on: Boolean) {
        try { camera?.cameraControl?.enableTorch(on) } catch (e: Exception) { }
    }

    fun hasFlash(): Boolean = try { camera?.cameraInfo?.hasFlashUnit() == true } catch (e: Exception) { false }

    fun resetGhost() { pipe.resetGhost() }
    fun pipelineAeReset() { pipe.aeM = 1f }

    /* ------------------------------------------------------------------ */
    private fun handle(image: ImageProxy) {
        val sw = image.width
        val sh = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowInts = plane.rowStride / 4
        if (srcBuf.size != sw * sh) srcBuf = IntArray(sw * sh)
        buf.rewind()
        buf.order(ByteOrder.LITTLE_ENDIAN)
        val ints = buf.asIntBuffer()
        for (y in 0 until sh) {
            ints.position(y * rowInts)
            ints.get(srcBuf, y * sw, sw)
        }
        for (i in 0 until sw * sh) {
            val v = srcBuf[i]
            srcBuf[i] = (v and 0xFF00FF00.toInt()) or ((v shr 16) and 0xFF) or ((v and 0xFF) shl 16)
        }
        val rot = image.imageInfo.rotationDegrees
        val side = rot == 90 || rot == 270
        val uprightLand = if (side) sh > sw else sw > sh
        lastLand = uprightLand
        val wantLand = if (recLock) recLand else uprightLand
        val rotEff = if (wantLand != uprightLand) (rot + 90) % 360 else rot

        val c = cam
        val d = Pipeline.dims(c, wantLand, fx.level)
        val W = d[0]
        val H = d[1]
        if (outBuf.size != W * H) outBuf = IntArray(W * H)
        pipe.frame(srcBuf, sw, sh, rotEff, front && prefs.mirror, zoom, c, wantLand, fx, true, outBuf)
        var b = bmps[bi]
        if (b == null || b.width != W || b.height != H) {
            b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            bmps[bi] = b
        }
        b.setPixels(outBuf, 0, W, 0, 0, W, H)
        bi = 1 - bi
        listener?.onFrame(b, wantLand)
        recorder?.push(b)
    }

    /* ------------------------------------------------------------------ */
    /* Foto                                                                */
    /* ------------------------------------------------------------------ */
    class PhotoResult(val uri: Uri?, val thumb: Bitmap?)

    fun takePhoto(retry: Boolean = true, done0: (PhotoResult) -> Unit) {
        val cap = capture
        if (cap == null) { main.post { done0(PhotoResult(null, null)) }; return }
        MediaSaver.begin()
        val done: (PhotoResult) -> Unit = { r -> MediaSaver.end(); done0(r) }
        cap.flashMode = if (front) ImageCapture.FLASH_MODE_OFF else when (prefs.flash) {
            2 -> ImageCapture.FLASH_MODE_ON
            1 -> ImageCapture.FLASH_MODE_AUTO
            else -> ImageCapture.FLASH_MODE_OFF
        }
        cap.takePicture(photoExec, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                var res = PhotoResult(null, null)
                try {
                    val rot = image.imageInfo.rotationDegrees
                    val bb = image.planes[0].buffer
                    val bytes = ByteArray(bb.remaining())
                    bb.get(bytes)
                    image.close()
                    val bmp = decodeSampled(bytes, 2400)
                    if (bmp != null) res = processPhoto(bmp, rot)
                } catch (e: Throwable) {
                    try { image.close() } catch (x: Throwable) { }
                }
                main.post { done(res) }
            }

            override fun onError(exception: ImageCaptureException) {
                if (retry) main.postDelayed({ takePhoto(false, done) }, 350)
                else main.post { done(PhotoResult(null, null)) }
            }
        })
    }

    /** Decodifica la foto de la cámara reducida (las de 24 MP agotaban la memoria y daban "foto no capturada"). */
    private fun decodeSampled(bytes: ByteArray, maxLong: Int): Bitmap? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= maxLong) s *= 2
        var tries = 0
        while (tries < 3) {
            try {
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = s
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
            } catch (e: OutOfMemoryError) {
                s *= 2
                tries++
            }
        }
        return null
    }

    private fun processPhoto(bmp: Bitmap, rot: Int): PhotoResult {
        val c = cam
        val sw = bmp.width
        val sh = bmp.height
        val src = IntArray(sw * sh)
        bmp.getPixels(src, 0, sw, 0, 0, sw, sh)
        bmp.recycle()
        val side = rot == 90 || rot == 270
        val land = if (side) sh > sw else sw > sh
        val d = Pipeline.dims(c, land, fx.level)
        val W = d[0]
        val H = d[1]
        val small = IntArray(W * H)
        photoPipe.aeM = pipe.aeM
        photoPipe.frame(src, sw, sh, rot, front && prefs.mirror, zoom, c, land, fx, false, small)
        val sb = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        sb.setPixels(small, 0, W, 0, 0, W, H)
        val uri = exportBitmap(sb, c, land, fx, photoPipe, prefs, act)
        return PhotoResult(uri, sb)
    }

    /* ------------------------------------------------------------------ */
    /* Video                                                               */
    /* ------------------------------------------------------------------ */
    fun startRecording(withAudio: Boolean): Boolean {
        if (recorder != null) return false
        val land = lastLand
        val vs = Pipeline.vidSize(cam, land)
        val fps = cam.vfps.coerceIn(8, 30)
        val r = VideoRecorder(act, cam, prefs, vs[0], vs[1], fps, withAudio, fx.level)
        if (!r.start()) return false
        recLand = land
        recLock = true
        recorder = r
        return true
    }

    fun stopRecording(done: (Uri?) -> Unit) {
        val r = recorder
        recorder = null
        recLock = false
        if (r == null) { done(null); return }
        Thread {
            val u = try { r.stop() } catch (e: Throwable) { null }
            main.post { done(u) }
        }.start()
    }

    companion object {
        /** Sube la imagen emulada a la resolución de salida, le hornea grano y fecha y la guarda. */
        fun exportBitmap(small: Bitmap, cam: Cam, land: Boolean, fx: Fx, pipe: Pipeline, prefs: Prefs, ctx: Context): Uri? {
            val os = Pipeline.outSize(cam, land)
            val ow = os[0]
            val oh = os[1]
            val big = Bitmap.createScaledBitmap(small, ow, oh, !cam.pix)
            val px = IntArray(ow * oh)
            big.getPixels(px, 0, ow, 0, 0, ow, oh)
            pipe.bakedNoise(px, cam.noise * 22f)
            val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            out.setPixels(px, 0, ow, 0, 0, ow, oh)
            val cv = Canvas(out)
            Stamp.draw(cv, ow, oh, cam, prefs)
            val q = Math.round(cam.jq * 100f).coerceIn(40, 95)
            val uri = MediaSaver.savePhoto(ctx, out, cam.id, prefs.png, q)
            if (big !== small) big.recycle()
            out.recycle()
            return uri
        }
    }
}
