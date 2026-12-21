package com.retrocam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Graba MP4 (H.264 + AAC) real: cada cuadro YA procesado por el motor de imagen se dibuja en la
 * superficie del codificador, y el micrófono pasa por AudioFx (degradación propia de cada cámara).
 */
class VideoRecorder(
    private val ctx: Context,
    private val cam: Cam,
    private val prefs: Prefs,
    width: Int,
    height: Int,
    private val fps: Int,
    private var withAudio: Boolean,
    private val level: Int
) {
    val w: Int = Math.max(16, (width + 8) / 16 * 16)
    val h: Int = Math.max(16, (height + 8) / 16 * 16)

    private class Pending(val video: Boolean, val data: ByteArray, val pts: Long, val flags: Int)

    private var out: MediaSaver.VideoOut? = null
    private var venc: MediaCodec? = null
    private var aenc: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var surface: Surface? = null
    private var arec: AudioRecord? = null

    private var vTrack = -1
    private var aTrack = -1
    private var muxStarted = false
    private val pending = ArrayList<Pending>()
    @Volatile private var running = false
    @Volatile private var vDone = false
    @Volatile private var aDone = false
    private var drainThread: Thread? = null
    private var audioThread: Thread? = null

    private var lastFrameNs = 0L
    private var firstVideoPts = -1L
    private var lastVideoPts = -1L
    private var lastAudioPts = -1L
    @Volatile private var framesWritten = 0
    private val paint = Paint()
    private val dstRect = Rect(0, 0, w, h)
    private val lock = Any()

    private val sampleRate = 44100

    fun start(): Boolean {
        val vo = MediaSaver.createVideo(ctx, cam.id) ?: return false
        out = vo
        try {
            val vf = MediaFormat.createVideoFormat("video/avc", w, h)
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            vf.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(700_000, (w * h * fps * .32f).toInt()))
            vf.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val ve = MediaCodec.createEncoderByType("video/avc")
            ve.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = ve.createInputSurface()
            ve.start()
            venc = ve

            if (withAudio) {
                try {
                    val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    val ar = AudioRecord(
                        MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 8192) * 2
                    )
                    if (ar.state != AudioRecord.STATE_INITIALIZED) {
                        ar.release()
                        withAudio = false
                    } else {
                        arec = ar
                        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1)
                        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        af.setInteger(MediaFormat.KEY_BIT_RATE, 64000)
                        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                        val ae = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                        ae.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        ae.start()
                        aenc = ae
                    }
                } catch (e: Exception) {
                    withAudio = false
                    try { arec?.release() } catch (x: Exception) { }
                    arec = null
                    try { aenc?.release() } catch (x: Exception) { }
                    aenc = null
                }
            }
            if (!withAudio) aDone = true

            muxer = if (vo.pfd != null) MediaMuxer(vo.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    else MediaMuxer(vo.file!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            running = true
            drainThread = Thread { drainLoop() }.also { it.start() }
            if (withAudio) audioThread = Thread { audioLoop() }.also { it.start() }
            return true
        } catch (e: Exception) {
            running = false
            releaseAll()
            MediaSaver.finishVideo(ctx, vo, false)
            out = null
            return false
        }
    }

    /** Dibuja un cuadro ya procesado en el codificador (llamar desde un solo hilo). */
    fun push(bmp: Bitmap) {
        if (!running) return
        val now = System.nanoTime()
        if (lastFrameNs != 0L && now - lastFrameNs < 1_000_000_000L / fps - 3_000_000L) return
        lastFrameNs = now
        synchronized(lock) {
            val s = surface ?: return
            if (!s.isValid) return
            val cv: android.graphics.Canvas? = try {
                s.lockHardwareCanvas()
            } catch (e: Exception) {
                try { s.lockCanvas(null) } catch (e2: Exception) { null }
            }
            if (cv == null) return
            try {
                paint.isFilterBitmap = !cam.pix
                cv.drawBitmap(bmp, null, dstRect, paint)
                Stamp.draw(cv, w, h, cam, prefs, false, true)
            } catch (e: Exception) {
            } finally {
                try { s.unlockCanvasAndPost(cv) } catch (e: Exception) { }
            }
        }
    }

    private fun audioLoop() {
        val ar = arec ?: return
        val ae = aenc ?: return
        val fx = AudioFx(cam, level, sampleRate, prefs.audioErr())
        val buf = ShortArray(2048)
        var samples = 0L
        try {
            ar.startRecording()
            while (running) {
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (!prefs.origAudio) fx.process(buf, n)
                var off = 0
                while (off < n && running) {
                    val idx = ae.dequeueInputBuffer(10_000)
                    if (idx < 0) continue
                    val ib: ByteBuffer = ae.getInputBuffer(idx) ?: continue
                    ib.clear()
                    ib.order(ByteOrder.LITTLE_ENDIAN)
                    val chunk = Math.min(n - off, ib.capacity() / 2)
                    for (i in 0 until chunk) ib.putShort(buf[off + i])
                    val pts = samples * 1_000_000L / sampleRate
                    ae.queueInputBuffer(idx, 0, chunk * 2, pts, 0)
                    samples += chunk
                    off += chunk
                }
            }
        } catch (e: Exception) {
        }
        /* fin de flujo de audio */
        try {
            var tries = 0
            while (tries < 200) {
                val idx = ae.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    ae.queueInputBuffer(idx, 0, 0, samples * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                tries++
            }
        } catch (e: Exception) {
            aDone = true
        }
        try { ar.stop() } catch (e: Exception) { }
    }

    private fun drainLoop() {
        val info = MediaCodec.BufferInfo()
        try {
            while (!(vDone && aDone)) {
                var progressed = drain(venc, true, info)
                if (aenc != null && !aDone) progressed = drain(aenc, false, info) || progressed
                if (!progressed) Thread.sleep(5)
            }
        } catch (e: Exception) {
        }
        vDone = true
        aDone = true
    }

    private fun drain(codec: MediaCodec?, video: Boolean, info: MediaCodec.BufferInfo): Boolean {
        if (codec == null) return false
        var any = false
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, 0)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val m = muxer ?: break
                val t = m.addTrack(codec.outputFormat)
                if (video) vTrack = t else aTrack = t
                if (vTrack >= 0 && (aenc == null || aTrack >= 0)) startMuxer()
                any = true
                continue
            }
            if (idx < 0) continue
            val ob = codec.getOutputBuffer(idx)
            val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
            if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                ob.position(info.offset)
                ob.limit(info.offset + info.size)
                var pts = info.presentationTimeUs
                if (video) {
                    if (firstVideoPts < 0) firstVideoPts = pts
                    pts -= firstVideoPts
                    if (pts < lastVideoPts) pts = lastVideoPts
                    lastVideoPts = pts
                } else {
                    if (pts < lastAudioPts) pts = lastAudioPts
                    lastAudioPts = pts
                }
                if (muxStarted) {
                    writeSample(video, ob, pts, info.flags, info.size)
                } else {
                    val data = ByteArray(info.size)
                    ob.get(data)
                    pending.add(Pending(video, data, pts, info.flags))
                }
                any = true
            }
            codec.releaseOutputBuffer(idx, false)
            if (eos) {
                if (video) vDone = true else aDone = true
                break
            }
        }
        return any
    }

    private fun startMuxer() {
        val m = muxer ?: return
        m.start()
        muxStarted = true
        for (p in pending) {
            val bb = ByteBuffer.wrap(p.data)
            writeSample(p.video, bb, p.pts, p.flags, p.data.size)
        }
        pending.clear()
    }

    private fun writeSample(video: Boolean, bb: ByteBuffer, pts: Long, flags: Int, size: Int) {
        val bi = MediaCodec.BufferInfo()
        bi.set(bb.position(), size, pts, flags)
        try {
            muxer?.writeSampleData(if (video) vTrack else aTrack, bb, bi)
            if (video) framesWritten++
        } catch (e: Exception) {
        }
    }

    /** Detiene y guarda. Bloquea: llamar desde un hilo de fondo. Devuelve la Uri del video (o null). */
    fun stop(): Uri? {
        val vo = out ?: return null
        if (!running) return null
        running = false
        try { venc?.signalEndOfInputStream() } catch (e: Exception) { vDone = true }
        try { audioThread?.join(2500) } catch (e: Exception) { }
        try { drainThread?.join(5000) } catch (e: Exception) { }
        val ok = muxStarted && framesWritten > 0
        try { if (muxStarted) muxer?.stop() } catch (e: Exception) { }
        releaseAll()
        MediaSaver.finishVideo(ctx, vo, ok)
        out = null
        return if (ok) vo.uri else null
    }

    private fun releaseAll() {
        try { venc?.stop() } catch (e: Exception) { }
        try { venc?.release() } catch (e: Exception) { }
        try { aenc?.stop() } catch (e: Exception) { }
        try { aenc?.release() } catch (e: Exception) { }
        try { arec?.release() } catch (e: Exception) { }
        try { muxer?.release() } catch (e: Exception) { }
        try { surface?.release() } catch (e: Exception) { }
        venc = null; aenc = null; arec = null; muxer = null; surface = null
    }
}
