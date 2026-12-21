package com.retrocam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Pasa un video por una de las cámaras de RetroCam: cada cuadro por el motor de imagen y el audio
 * por AudioFx (misma degradación que al grabar). Salida MP4 (H.264 + AAC) en la carpeta RetroCam.
 */
class VideoExporter(
    private val ctx: Context,
    private val uri: Uri,
    private val cam: Cam,
    private val fx: Fx,
    private val prefs: Prefs,
    private val speed: Float
) {
    class Result(val uri: Uri?, val error: String?)

    private class Sample(val data: ByteArray, val pts: Long, val flags: Int)

    private val sampleRate = 44100
    private var audAbort: java.util.concurrent.atomic.AtomicBoolean? = null

    fun run(progress: (Float) -> Unit, cancelled: () -> Boolean): Result {
        val mmr = MediaMetadataRetriever()
        var vo: MediaSaver.VideoOut? = null
        var venc: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var ok = false
        try {
            mmr.setDataSource(ctx, uri)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (durMs <= 0) return Result(null, "duración")
            var vw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var vh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = vw; vw = vh; vh = t }
            if (vw <= 0 || vh <= 0) return Result(null, "tamaño")
            val land = vw >= vh

            val fps = cam.vfps.coerceIn(8, 30)
            val vs = Pipeline.vidSize(cam, land)
            val W = Math.max(16, (vs[0] + 8) / 16 * 16)
            val H = Math.max(16, (vs[1] + 8) / 16 * 16)
            val nFrames = Math.max(1, Math.floor(durMs / 1000.0 / speed * fps).toInt())

            /* ---- audio en paralelo (decodificar + degradar + AAC) mientras se procesa el video ---- */
            progress(0f)
            val audioSamples = ArrayList<Sample>()
            var audioFormat: MediaFormat? = null
            val audioDone = java.util.concurrent.atomic.AtomicBoolean(false)
            val abortAudio = java.util.concurrent.atomic.AtomicBoolean(false)
            val audioThread = Thread {
                try {
                    val pcm = decodeAudio { cancelled() || abortAudio.get() }
                    if (pcm != null && pcm.isNotEmpty() && !abortAudio.get()) audioFormat = encodeAudio(pcm, audioSamples)
                } catch (e: Throwable) {
                    audioSamples.clear()
                    audioFormat = null
                }
                audioDone.set(true)
            }
            audioThread.priority = Thread.NORM_PRIORITY
            audioThread.start()
            audAbort = abortAudio

            /* ---- codificador de video ---- */
            val vo2 = MediaSaver.createVideo(ctx, cam.id) ?: return Result(null, "archivo")
            vo = vo2
            val vf = MediaFormat.createVideoFormat("video/avc", W, H)
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            vf.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(700_000, (W * H * fps * .32f).toInt()))
            vf.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val ve = MediaCodec.createEncoderByType("video/avc")
            ve.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            ve.start()
            venc = ve
            val mux: MediaMuxer = if (vo2.pfd != null) MediaMuxer(vo2.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    else MediaMuxer(vo2.file!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux

            var vTrack = -1
            var started = false
            var written = 0
            var vFmt: MediaFormat? = null
            val pendingV = ArrayList<Sample>()
            var pendingBytes = 0
            val info = MediaCodec.BufferInfo()

            fun startMux() {
                if (started) return
                val f = vFmt ?: return
                vTrack = mux.addTrack(f)
                var aTrack = -1
                val af = audioFormat
                if (af != null) aTrack = mux.addTrack(af)
                mux.start()
                started = true
                val bi = MediaCodec.BufferInfo()
                if (aTrack >= 0) for (smp in audioSamples) {
                    bi.set(0, smp.data.size, smp.pts, smp.flags)
                    mux.writeSampleData(aTrack, ByteBuffer.wrap(smp.data), bi)
                }
                for (smp in pendingV) {
                    bi.set(0, smp.data.size, smp.pts, smp.flags)
                    mux.writeSampleData(vTrack, ByteBuffer.wrap(smp.data), bi)
                    written++
                }
                pendingV.clear()
                pendingBytes = 0
            }

            fun drain(eosWait: Boolean): Boolean {
                var done = false
                var spins = 0
                while (true) {
                    val idx = ve.dequeueOutputBuffer(info, if (eosWait) 10_000 else 0)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (eosWait && spins++ < 500) continue else break }
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vFmt = ve.outputFormat
                        if (audioDone.get()) startMux()
                        continue
                    }
                    if (idx < 0) continue
                    val ob = ve.getOutputBuffer(idx)
                    if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!started && vFmt != null && audioDone.get()) startMux()
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        if (started) {
                            mux.writeSampleData(vTrack, ob, info)
                            written++
                        } else {
                            val bytes = ByteArray(info.size)
                            ob.get(bytes)
                            pendingV.add(Sample(bytes, info.presentationTimeUs, info.flags))
                            pendingBytes += bytes.size
                            if (pendingBytes > 48_000_000) { audioThread.join(); startMux() }
                        }
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    ve.releaseOutputBuffer(idx, false)
                    if (eos) { done = true; break }
                }
                return done
            }

            /* ---- cuadros: 3 etapas en paralelo (decodificar | imagen retro | sello + YUV + codificador) ---- */
            val pipe = Pipeline()
            pipe.aeM = 1f
            val d0 = Pipeline.dims(cam, land, fx.level)
            val fb = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val fcv = Canvas(fb)
            val paint = Paint()
            paint.isFilterBitmap = !cam.pix
            val dst = Rect(0, 0, W, H)
            val fpx = IntArray(W * H)
            val reqLong = Math.max(480, (Math.max(d0[0], d0[1]) * 1.6f).toInt())
            val frameUs = 1_000_000L / fps
            var pbm: Bitmap? = null

            val abort = java.util.concurrent.atomic.AtomicBoolean(false)
            val errMsg = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val framesIn = java.util.concurrent.atomic.AtomicInteger(0)
            val qSrc = java.util.concurrent.ArrayBlockingQueue<FrameJob>(2)
            val qOut = java.util.concurrent.ArrayBlockingQueue<FrameJob>(2)
            val srcPool = java.util.concurrent.ConcurrentLinkedQueue<IntArray>()
            val outPool = java.util.concurrent.ConcurrentLinkedQueue<IntArray>()
            val poison = FrameJob(-1, IntArray(0), 0, 0)

            fun obtain(pool: java.util.concurrent.ConcurrentLinkedQueue<IntArray>, size: Int): IntArray {
                var b2 = pool.poll()
                while (b2 != null && b2.size != size) b2 = pool.poll()
                return b2 ?: IntArray(size)
            }
            fun putJob(q: java.util.concurrent.ArrayBlockingQueue<FrameJob>, j: FrameJob): Boolean {
                while (!abort.get()) {
                    if (q.offer(j, 200, java.util.concurrent.TimeUnit.MILLISECONDS)) return true
                }
                return false
            }

            /* etapa 3: dibuja, estampa, convierte a YUV y codifica */
            val encThread = Thread {
                try {
                    while (!abort.get()) {
                        val j = qOut.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                        if (j.i < 0) break
                        val old = pbm
                        val bm: Bitmap = if (old != null && old.width == j.w && old.height == j.h) old else {
                            old?.recycle()
                            val nb = Bitmap.createBitmap(j.w, j.h, Bitmap.Config.ARGB_8888)
                            pbm = nb
                            nb
                        }
                        bm.setPixels(j.buf, 0, j.w, 0, 0, j.w, j.h)
                        outPool.add(j.buf)
                        fcv.drawBitmap(bm, null, dst, paint)
                        Stamp.draw(fcv, W, H, cam, prefs, false, true)
                        fb.getPixels(fpx, 0, W, 0, 0, W, H)
                        var idx = -1
                        var tries = 0
                        while (idx < 0 && tries < 400 && !abort.get()) {
                            idx = ve.dequeueInputBuffer(10_000)
                            if (idx < 0) { drain(false); tries++ }
                        }
                        if (idx < 0) { errMsg.compareAndSet(null, "codec"); abort.set(true); break }
                        val img = ve.getInputImage(idx)
                        if (img != null) fillYuv(img, fpx, W, H)
                        ve.queueInputBuffer(idx, 0, W * H * 3 / 2, j.i * frameUs, 0)
                        drain(false)
                        if (j.i % 2 == 0) progress(j.i.toFloat() / nFrames)
                    }
                } catch (t: Throwable) {
                    errMsg.compareAndSet(null, t.message ?: t.javaClass.simpleName)
                    abort.set(true)
                }
            }
            encThread.start()

            /* etapa 2: la imagen retro (se reparte entre varios núcleos) */
            fun stageA(i: Int, src: IntArray, sw: Int, sh: Int, rotDeg: Int): Boolean {
                val dispLand = if (rotDeg == 90 || rotDeg == 270) sh >= sw else sw >= sh
                val dd = Pipeline.dims(cam, dispLand, fx.level)
                val ob = obtain(outPool, dd[0] * dd[1])
                pipe.frame(src, sw, sh, rotDeg, false, 1f, cam, dispLand, fx, true, ob)
                framesIn.incrementAndGet()
                return putJob(qOut, FrameJob(i, ob, dd[0], dd[1]))
            }

            fun stopAll() { abort.set(true) }

            /* etapa 1: decodificador secuencial en su propio hilo (cada cuadro se decodifica una sola vez) */
            var decError: Throwable? = null
            val decThread = Thread {
                val seq = SeqDecoder(ctx, uri, reqLong)
                try {
                    if (seq.open()) {
                        fun submit(i: Int, arr: IntArray): Boolean {
                            val n = seq.fw * seq.fh
                            val cp = obtain(srcPool, n)
                            System.arraycopy(arr, 0, cp, 0, n)
                            return putJob(qSrc, FrameJob(i, cp, seq.fw, seq.fh))
                        }
                        var nextI = 0
                        var pts0 = -1L
                        while (nextI < nFrames && !abort.get() && seq.next()) {
                            if (pts0 < 0) pts0 = seq.pts
                            val p = seq.pts - pts0
                            while (nextI < nFrames) {
                                val tgt = (nextI.toLong() * frameUs * speed).toLong()
                                if (tgt >= p) break
                                val arr = if (seq.hasPrev) seq.prv else seq.cur
                                if (!submit(nextI, arr)) return@Thread
                                nextI++
                            }
                        }
                        while (nextI < nFrames && seq.fw > 0 && !abort.get()) {
                            if (!submit(nextI, seq.cur)) return@Thread
                            nextI++
                        }
                    }
                } catch (e: Throwable) {
                    decError = e
                } finally {
                    seq.release()
                    putJob(qSrc, poison)
                }
            }
            decThread.start()

            while (true) {
                if (cancelled()) { stopAll(); break }
                if (abort.get()) break
                val j = qSrc.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                if (j.i < 0) break
                val okA = stageA(j.i, j.buf, j.w, j.h, rot)
                srcPool.add(j.buf)
                if (!okA) break
            }
            try { decThread.join() } catch (e: Exception) { }
            if (cancelled()) { stopAll(); try { encThread.join() } catch (e: Exception) { }; return Result(null, "cancel") }

            /* Respaldo lento (si el decodificador del teléfono no entrega imágenes). */
            val decFailedMid = decError != null && framesIn.get() > 0
            if (framesIn.get() == 0 && !abort.get()) {
                var src = IntArray(0)
                for (i in 0 until nFrames) {
                    if (cancelled()) { stopAll(); try { encThread.join() } catch (e: Exception) { }; return Result(null, "cancel") }
                    if (abort.get()) break
                    val tUs = Math.min((i.toLong() * 1_000_000L / fps * speed).toLong(), durMs * 1000L - 1000L)
                    var sb: Bitmap? = null
                    try {
                        sb = if (Build.VERSION.SDK_INT >= 27) {
                            val k = Math.min(1f, reqLong.toFloat() / Math.max(vw, vh))
                            mmr.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                Math.max(2, Math.round(vw * k)), Math.max(2, Math.round(vh * k)))
                        } else mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } catch (e: Throwable) { sb = null }
                    if (sb == null) continue
                    val sw = sb.width; val sh = sb.height
                    if (src.size != sw * sh) src = IntArray(sw * sh)
                    sb.getPixels(src, 0, sw, 0, 0, sw, sh)
                    sb.recycle()
                    if (!stageA(i, src, sw, sh, 0)) break
                }
            }
            /* termina la etapa 3 */
            if (!abort.get()) putJob(qOut, poison)
            try { encThread.join() } catch (e: Exception) { }
            val failure = errMsg.get()
            if (failure != null) return Result(null, failure)
            if (framesIn.get() == 0) return Result(null, "decoder")
            if (decFailedMid) return Result(null, "decoder")
            /* fin: espera al audio, abre el contenedor y vacía lo pendiente */
            audioThread.join()
            startMux()
            var idx = -1
            var t2 = 0
            while (idx < 0 && t2 < 400) { idx = ve.dequeueInputBuffer(10_000); if (idx < 0) { drain(false); t2++ } }
            if (idx >= 0) ve.queueInputBuffer(idx, 0, 0, nFrames * frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            var guard = 0
            while (!drain(true) && guard < 600) guard++
            startMux()
            ok = started && written > 0
            try { if (started) mux.stop() } catch (e: Exception) { ok = false }
            progress(1f)
            return Result(if (ok) vo2.uri ?: vo2.file?.let { Uri.fromFile(it) } else null, if (ok) null else "mux")
        } catch (e: Throwable) {
            return Result(null, e.message ?: e.javaClass.simpleName)
        } finally {
            audAbort?.set(true)
            try { venc?.stop() } catch (e: Exception) { }
            try { venc?.release() } catch (e: Exception) { }
            try { muxer?.release() } catch (e: Exception) { }
            try { mmr.release() } catch (e: Exception) { }
            if (vo != null) MediaSaver.finishVideo(ctx, vo, ok)
        }
    }

    private fun fillYuv(img: android.media.Image, px: IntArray, w: Int, h: Int) {
        val yp = img.planes[0]; val up = img.planes[1]; val vp = img.planes[2]
        val ys = yp.rowStride; val yps = yp.pixelStride
        val us = up.rowStride; val ups = up.pixelStride
        val vs = vp.rowStride; val vps = vp.pixelStride
        Par.rows(h / 2) { c0, c1 ->
            val yb = yp.buffer.duplicate(); val ub = up.buffer.duplicate(); val vb = vp.buffer.duplicate()
            val row = ByteArray(w)
            for (cy in c0 until c1) {
                for (dy in 0..1) {
                    val y = cy * 2 + dy
                    val o = y * w
                    for (x in 0 until w) {
                        val p = px[o + x]
                        val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
                        row[x] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                    }
                    if (yps == 1) { yb.position(y * ys); yb.put(row, 0, w) }
                    else for (x in 0 until w) yb.put(y * ys + x * yps, row[x])
                    if (dy == 0) {
                        for (x in 0 until w step 2) {
                            val p = px[o + x]
                            val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
                            val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                            val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                            ub.put(cy * us + (x shr 1) * ups, u.coerceIn(0, 255).toByte())
                            vb.put(cy * vs + (x shr 1) * vps, v.coerceIn(0, 255).toByte())
                        }
                    }
                }
            }
        }
    }

    /** Decodifica la pista de audio a PCM mono 16 bits a 44100 Hz (aplica la velocidad). null = sin audio. */
    fun decodeAudio(stop: () -> Boolean = { false }): ShortArray? {
        val sink = PcmSink(sampleRate * 8)
        decodeAudioInto(sink, speed.toDouble(), stop)
        return if (sink.size > 0) sink.data.copyOf(sink.size) else null
    }

    /**
     * Decodifica el audio por trozos y lo va dejando en [sink] (el editor puede reproducir mientras sigue cargando).
     * Usa los dos lados del códec sin esperas (mucho más rápido que un cuadro por vuelta).
     */
    fun decodeAudioInto(sink: PcmSink, spd: Double, stop: () -> Boolean) {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            var tr = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { tr = i; fmt = f; break }
            }
            if (tr < 0 || fmt == null) return
            ex.selectTrack(tr)
            val dc = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            dec = dc
            dc.configure(fmt, null, null, 0)
            dc.start()
            var srcRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRate
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            var work = ShortArray(65536)
            var cn = 0
            var posF = 0.0
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var stall = 0
            val maxOut = sampleRate * 60 * 15

            fun handleOut(oi: Int) {
                if (oi >= 0) {
                    stall = 0
                    val ob = dc.getOutputBuffer(oi)
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frames = sb.remaining() / Math.max(1, ch)
                        if (cn + frames + 2 > work.size) work = work.copyOf(Math.max(work.size * 2, cn + frames + 2))
                        if (ch == 1) { sb.get(work, cn, frames) }
                        else {
                            val tmp = ShortArray(frames * ch)
                            sb.get(tmp, 0, frames * ch)
                            for (f in 0 until frames) {
                                var acc = 0
                                for (c in 0 until ch) acc += tmp[f * ch + c].toInt()
                                work[cn + f] = (acc / ch).toShort()
                            }
                        }
                        val total = cn + frames
                        val ratio = srcRate.toDouble() / sampleRate * spd
                        var d = sink.data
                        var sz = sink.size
                        var p = posF
                        while (true) {
                            val i0 = p.toInt()
                            if (i0 + 1 >= total) break
                            if (sz >= d.size) { d = d.copyOf(d.size * 2); sink.data = d }
                            val fr = p - i0
                            d[sz++] = (work[i0] * (1 - fr) + work[i0 + 1] * fr).toInt().toShort()
                            p += ratio
                        }
                        sink.size = sz
                        val keep = Math.min(total, p.toInt())
                        System.arraycopy(work, keep, work, 0, total - keep)
                        cn = total - keep
                        posF = p - keep
                        if (sz > maxOut) outDone = true
                    }
                    dc.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = dc.outputFormat
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                }
            }

            while (!outDone && !stop()) {
                var progressed = false
                while (!inDone) {
                    val ii = dc.dequeueInputBuffer(0)
                    if (ii < 0) break
                    val ib = dc.getInputBuffer(ii)!!
                    val sz = ex.readSampleData(ib, 0)
                    if (sz < 0) { dc.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                    else { dc.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                    progressed = true
                }
                while (!outDone) {
                    val oi = dc.dequeueOutputBuffer(info, 0)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    handleOut(oi)
                    progressed = true
                }
                if (!progressed && !outDone) {
                    val oi = dc.dequeueOutputBuffer(info, 4_000)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) { if (inDone && ++stall > 500) outDone = true }
                    else handleOut(oi)
                }
            }
        } finally {
            sink.done = true
            try { dec?.stop() } catch (e: Exception) { }
            try { dec?.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
        }
    }

    /** Aplica AudioFx y codifica a AAC; devuelve el formato de la pista (con las muestras en [store]). */
    private fun encodeAudio(pcm: ShortArray, store: ArrayList<Sample>): MediaFormat? {
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1)
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        af.setInteger(MediaFormat.KEY_BIT_RATE, 64000)
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val ae = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        ae.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        ae.start()
        var outFmt: MediaFormat? = null
        try {
            val fxa = AudioFx(cam, fx.level, sampleRate, fx.audioErr())
            val info = MediaCodec.BufferInfo()
            var off = 0
            var eosSent = false
            var done = false
            val blk = ShortArray(2048)
            var guard = 0
            while (!done && guard < 2_000_000) {
                guard++
                if (!eosSent) {
                    val ii = ae.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val ib = ae.getInputBuffer(ii)!!
                        ib.clear(); ib.order(ByteOrder.LITTLE_ENDIAN)
                        val chunk = Math.min(Math.min(pcm.size - off, blk.size), ib.capacity() / 2)
                        if (chunk <= 0) {
                            ae.queueInputBuffer(ii, 0, 0, off.toLong() * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            System.arraycopy(pcm, off, blk, 0, chunk)
                            if (!prefs.origAudio) fxa.process(blk, chunk)
                            for (k in 0 until chunk) ib.putShort(blk[k])
                            ae.queueInputBuffer(ii, 0, chunk * 2, off.toLong() * 1_000_000L / sampleRate, 0)
                            off += chunk
                        }
                    }
                }
                while (true) {
                    val oi = ae.dequeueOutputBuffer(info, 0)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { outFmt = ae.outputFormat; continue }
                    if (oi < 0) continue
                    val ob = ae.getOutputBuffer(oi)
                    if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        ob.get(data)
                        store.add(Sample(data, info.presentationTimeUs, info.flags))
                    }
                    ae.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { done = true; break }
                }
            }
        } finally {
            try { ae.stop() } catch (e: Exception) { }
            try { ae.release() } catch (e: Exception) { }
        }
        return if (store.isEmpty()) null else outFmt
    }
}

/**
 * Recibe los cuadros del decodificador en una textura de la GPU, los reduce allí y los lee como ARGB.
 * Es la misma vía que usa el reproductor del sistema, así que funciona en cualquier teléfono.
 * Debe crearse, usarse y liberarse siempre desde el mismo hilo.
 */
class GlGrab(private val w: Int, private val h: Int) : SurfaceTexture.OnFrameAvailableListener {
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var srf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var prog = 0
    private var tex = 0
    private val st: SurfaceTexture
    val surface: Surface
    private val cbThread = HandlerThread("gl-frames")
    private val lock = Object()
    private var ready = false
    private val stM = FloatArray(16)
    private val mvp = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
    private val pix: ByteBuffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
    private val row = IntArray(w)
    private val verts: FloatBuffer = ByteBuffer.allocateDirect(20 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also {
        it.put(floatArrayOf(-1f, -1f, 0f, 0f, 0f, 1f, -1f, 0f, 1f, 0f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f, 1f, 1f))
        it.position(0)
    }

    init {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) throw RuntimeException("egl")
        val cfgAttr = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        if (!EGL14.eglChooseConfig(dpy, cfgAttr, 0, cfgs, 0, 1, n, 0) || n[0] <= 0) throw RuntimeException("cfg")
        ctx = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        srf = EGL14.eglCreatePbufferSurface(dpy, cfgs[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
        if (!EGL14.eglMakeCurrent(dpy, srf, srf, ctx)) throw RuntimeException("current")
        prog = program(
            "uniform mat4 uMVP; uniform mat4 uST; attribute vec4 aPos; attribute vec4 aTex; varying vec2 vTex;" +
                "void main(){ gl_Position = uMVP * aPos; vTex = (uST * aTex).xy; }",
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 vTex; uniform samplerExternalOES sTex;" +
                "void main(){ gl_FragColor = texture2D(sTex, vTex); }"
        )
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        tex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        cbThread.start()
        st = SurfaceTexture(tex)
        st.setOnFrameAvailableListener(this, Handler(cbThread.looper))
        surface = Surface(st)
    }

    private fun program(vs: String, fs: String): Int {
        fun sh(type: Int, src: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, src)
            GLES20.glCompileShader(id)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("shader")
            return id
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, sh(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, sh(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("link")
        return p
    }

    override fun onFrameAvailable(s: SurfaceTexture?) {
        synchronized(lock) { ready = true; lock.notifyAll() }
    }

    /** Antes de soltar el cuadro del decodificador hacia la superficie. */
    fun expectFrame() { synchronized(lock) { ready = false } }

    /** Espera el cuadro, lo dibuja reducido y lo copia a [dst] (ARGB, de arriba hacia abajo). */
    fun grab(dst: IntArray, timeoutMs: Long) {
        synchronized(lock) {
            val end = System.currentTimeMillis() + timeoutMs
            while (!ready) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) throw RuntimeException("timeout")
                lock.wait(left)
            }
            ready = false
        }
        st.updateTexImage()
        st.getTransformMatrix(stM)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(prog)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uMVP"), 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uST"), 1, false, stM, 0)
        val pl = GLES20.glGetAttribLocation(prog, "aPos")
        val tl = GLES20.glGetAttribLocation(prog, "aTex")
        verts.position(0)
        GLES20.glVertexAttribPointer(pl, 3, GLES20.GL_FLOAT, false, 20, verts)
        GLES20.glEnableVertexAttribArray(pl)
        verts.position(3)
        GLES20.glVertexAttribPointer(tl, 2, GLES20.GL_FLOAT, false, 20, verts)
        GLES20.glEnableVertexAttribArray(tl)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        pix.rewind()
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pix)
        val ib = pix.rewind().let { pix.asIntBuffer() }
        for (y in 0 until h) {
            ib.position((h - 1 - y) * w)
            ib.get(row, 0, w)
            val o = y * w
            for (x in 0 until w) {
                val p = row[x]
                dst[o + x] = 0xFF000000.toInt() or (p and 0xFF00FF00.toInt()) or ((p shr 16) and 0xFF) or ((p and 0xFF) shl 16)
            }
        }
    }

    fun release() {
        try { surface.release() } catch (e: Exception) { }
        try { st.release() } catch (e: Exception) { }
        try { cbThread.quitSafely() } catch (e: Exception) { }
        try {
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (srf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, srf)
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglTerminate(dpy)
            }
        } catch (e: Exception) { }
        dpy = EGL14.EGL_NO_DISPLAY
    }
}

/**
 * Decodificador de video secuencial: lee el archivo una vez, de principio a fin, y entrega cada cuadro como ARGB
 * ya reducido. Es decenas de veces más rápido que pedir cada cuadro suelto con MediaMetadataRetriever.
 * Primero intenta la vía por GPU (funciona en todos los teléfonos); si falla, la de imágenes YUV.
 * Se debe usar siempre desde el mismo hilo en el que se abrió.
 */
class SeqDecoder(private val ctx: Context, private val uri: Uri, private val reqLong: Int) {
    private val ex = MediaExtractor()
    private var trackFmt: MediaFormat? = null
    private var dec: MediaCodec? = null
    private var gl: GlGrab? = null
    private val info = MediaCodec.BufferInfo()
    private var inDone = false
    private var outDone = false
    private var count = 0
    private var std = -1
    var cur = IntArray(0)
    var prv = IntArray(0)
    var fw = 0
    var fh = 0
    var pts = 0L
    val hasPrev: Boolean get() = count >= 2
    private var yArr = ByteArray(0)
    private var uArr = ByteArray(0)
    private var vArr = ByteArray(0)

    fun open(): Boolean {
        ex.setDataSource(ctx, uri, null)
        var tr = -1
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) { tr = i; trackFmt = f; break }
        }
        if (tr < 0) return false
        ex.selectTrack(tr)
        for (m in arrayOf("gl", "buf")) {
            try {
                setup(m == "gl")
                if (next()) { seekTo(0); return true }
            } catch (e: Throwable) { }
            teardown()
            try { ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC) } catch (e: Exception) { }
        }
        return false
    }

    private fun setup(useGl: Boolean) {
        val f = trackFmt!!
        inDone = false; outDone = false; count = 0; fw = 0; fh = 0
        val dc = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
        dec = dc
        if (useGl) {
            try { f.setInteger(MediaFormat.KEY_ROTATION, 0) } catch (e: Exception) { }
            val vw = f.getInteger(MediaFormat.KEY_WIDTH)
            val vh = f.getInteger(MediaFormat.KEY_HEIGHT)
            val k = Math.min(1f, reqLong.toFloat() / Math.max(vw, vh))
            val ow = Math.max(2, Math.round(vw * k)); val oh = Math.max(2, Math.round(vh * k))
            val g = GlGrab(ow, oh)
            gl = g
            fw = ow; fh = oh
            cur = IntArray(ow * oh); prv = IntArray(ow * oh)
            dc.configure(f, g.surface, null, 0)
        } else {
            try { f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) } catch (e: Exception) { }
            dc.configure(f, null, null, 0)
        }
        dc.start()
    }

    private fun teardown() {
        try { dec?.stop() } catch (e: Exception) { }
        try { dec?.release() } catch (e: Exception) { }
        dec = null
        try { gl?.release() } catch (e: Exception) { }
        gl = null
    }

    fun release() {
        teardown()
        try { ex.release() } catch (e: Exception) { }
    }

    /** Salta a la posición (al cuadro clave anterior); los siguientes cuadros se decodifican desde ahí. */
    fun seekTo(us: Long) {
        val dc = dec ?: return
        ex.seekTo(Math.max(0L, us), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        dc.flush()
        inDone = false
        outDone = false
        count = 0
    }

    private fun swap() { val t = prv; prv = cur; cur = t }

    /**
     * Siguiente cuadro en orden de reproducción. Tras true: [cur] = cuadro nuevo, [prv] = el anterior.
     * Los cuadros con tiempo menor que [skipBelowUs] se decodifican pero no se convierten (más rápido al ponerse al día).
     */
    fun next(skipBelowUs: Long = Long.MIN_VALUE): Boolean {
        val dc = dec ?: return false
        var spins = 0
        while (!outDone) {
            while (!inDone) {
                val ii = dc.dequeueInputBuffer(0)
                if (ii < 0) break
                val ib = dc.getInputBuffer(ii) ?: break
                val sz = ex.readSampleData(ib, 0)
                if (sz < 0) { dc.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                else { dc.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
            }
            val oi = dc.dequeueOutputBuffer(info, 10_000)
            if (oi >= 0) {
                spins = 0
                val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                val want = info.size > 0 && info.presentationTimeUs >= skipBelowUs
                var got = false
                val g = gl
                if (g != null) {
                    if (want) {
                        g.expectFrame()
                        dc.releaseOutputBuffer(oi, true)
                        swap()
                        g.grab(cur, 2500)
                        count++
                        pts = info.presentationTimeUs
                        got = true
                    } else dc.releaseOutputBuffer(oi, false)
                } else {
                    if (want) {
                        val img = dc.getOutputImage(oi)
                        if (img == null) { dc.releaseOutputBuffer(oi, false); throw IllegalStateException("sin imagen") }
                        try { convert(img); got = true } finally { img.close() }
                        pts = info.presentationTimeUs
                    }
                    dc.releaseOutputBuffer(oi, false)
                }
                if (eos) outDone = true
                if (got) return true
            } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = dc.outputFormat
                if (f.containsKey("color-standard")) std = f.getInteger("color-standard")
            } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (++spins > 600) outDone = true
            }
        }
        return false
    }

    private fun bulk(b: ByteBuffer, arr: ByteArray): ByteArray {
        val n = b.remaining()
        val a = if (arr.size < n) ByteArray(n) else arr
        b.get(a, 0, n)
        return a
    }

    private fun convert(img: android.media.Image) {
        val crop = img.cropRect
        val cw = crop.width(); val ch = crop.height()
        val k = Math.min(1f, reqLong.toFloat() / Math.max(cw, ch))
        val ow = Math.max(2, Math.round(cw * k)); val oh = Math.max(2, Math.round(ch * k))
        if (ow != fw || oh != fh) { fw = ow; fh = oh; cur = IntArray(ow * oh); prv = IntArray(ow * oh); count = 0 }
        else swap()
        count++
        val pl = img.planes
        yArr = bulk(pl[0].buffer, yArr); uArr = bulk(pl[1].buffer, uArr); vArr = bulk(pl[2].buffer, vArr)
        val ys = pl[0].rowStride; val yps = pl[0].pixelStride
        val us = pl[1].rowStride; val ups = pl[1].pixelStride
        val vs = pl[2].rowStride; val vps = pl[2].pixelStride
        val bt709 = if (std >= 0) (std == 1 || std == 6) else cw >= 1280
        val crV = if (bt709) 1836 else 1634
        val cgU = if (bt709) 218 else 401
        val cgV = if (bt709) 546 else 832
        val cbU = if (bt709) 2163 else 2066
        val dst = cur
        for (y in 0 until oh) {
            val sy = crop.top + y * ch / oh
            val yRow = sy * ys
            val uRow = (sy shr 1) * us
            val vRow = (sy shr 1) * vs
            val o = y * ow
            for (x in 0 until ow) {
                val sx = crop.left + x * cw / ow
                var yv = (yArr[yRow + sx * yps].toInt() and 255) - 16
                if (yv < 0) yv = 0
                val u = (uArr[uRow + (sx shr 1) * ups].toInt() and 255) - 128
                val v = (vArr[vRow + (sx shr 1) * vps].toInt() and 255) - 128
                val yy = 1192 * yv
                var r = (yy + crV * v) shr 10
                var g = (yy - cgU * u - cgV * v) shr 10
                var b = (yy + cbU * u) shr 10
                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255
                dst[o + x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
}

/** Audio decodificado que va creciendo: el lector mira [size] y luego [data]. */
class PcmSink(cap: Int) {
    @Volatile var data = ShortArray(Math.max(1024, cap))
    @Volatile var size = 0
    @Volatile var done = false
}

/** Un cuadro que viaja entre las etapas de la exportación. */
class FrameJob(val i: Int, val buf: IntArray, val w: Int, val h: Int)
