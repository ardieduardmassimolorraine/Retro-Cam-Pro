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
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

            /* ---- audio primero (queda en memoria, es pequeño) ---- */
            progress(0f)
            val audioSamples = ArrayList<Sample>()
            var audioFormat: MediaFormat? = null
            try {
                val pcm = decodeAudio()
                if (pcm != null && pcm.isNotEmpty()) {
                    val res = encodeAudio(pcm, audioSamples)
                    audioFormat = res
                }
            } catch (e: Throwable) {
                audioSamples.clear()
                audioFormat = null
            }
            if (cancelled()) return Result(null, "cancel")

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
            val aFmt: MediaFormat? = audioFormat

            var vTrack = -1
            var started = false
            var written = 0
            val info = MediaCodec.BufferInfo()

            fun drain(eosWait: Boolean): Boolean {
                var done = false
                var spins = 0
                while (true) {
                    val idx = ve.dequeueOutputBuffer(info, if (eosWait) 10_000 else 0)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (eosWait && spins++ < 500) continue else break }
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vTrack = mux.addTrack(ve.outputFormat)
                        var aTrack = -1
                        if (aFmt != null) aTrack = mux.addTrack(aFmt)
                        mux.start()
                        started = true
                        if (aTrack >= 0) {
                            val bi = MediaCodec.BufferInfo()
                            for (s in audioSamples) {
                                bi.set(0, s.data.size, s.pts, s.flags)
                                mux.writeSampleData(aTrack, ByteBuffer.wrap(s.data), bi)
                            }
                        }
                        continue
                    }
                    if (idx < 0) continue
                    val ob = ve.getOutputBuffer(idx)
                    if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && started) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        mux.writeSampleData(vTrack, ob, info)
                        written++
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    ve.releaseOutputBuffer(idx, false)
                    if (eos) { done = true; break }
                }
                return done
            }

            /* ---- cuadros ---- */
            val pipe = Pipeline()
            pipe.aeM = 1f
            val d = Pipeline.dims(cam, land, fx.level)
            val out = IntArray(d[0] * d[1])
            val pb = Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888)
            val fb = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val fcv = Canvas(fb)
            val paint = Paint()
            paint.isFilterBitmap = !cam.pix
            val dst = Rect(0, 0, W, H)
            val fpx = IntArray(W * H)
            val reqLong = Math.max(480, (Math.max(d[0], d[1]) * 1.6f).toInt())
            var src = IntArray(0)
            val frameUs = 1_000_000L / fps

            for (i in 0 until nFrames) {
                if (cancelled()) return Result(null, "cancel")
                val tUs = Math.min((i.toLong() * 1_000_000L / fps * speed).toLong(), durMs * 1000L - 1000L)
                var sb: Bitmap? = null
                try {
                    sb = if (Build.VERSION.SDK_INT >= 27) {
                        val k = Math.min(1f, reqLong.toFloat() / Math.max(vw, vh))
                        mmr.getScaledFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST,
                            Math.max(2, Math.round(vw * k)), Math.max(2, Math.round(vh * k)))
                    } else mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                } catch (e: Throwable) { sb = null }
                if (sb == null) {
                    try { sb = mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } catch (e: Throwable) { }
                }
                if (sb == null) continue
                val sw = sb.width; val sh = sb.height
                if (src.size != sw * sh) src = IntArray(sw * sh)
                sb.getPixels(src, 0, sw, 0, 0, sw, sh)
                sb.recycle()
                pipe.frame(src, sw, sh, 0, false, 1f, cam, sw >= sh, fx, true, out)
                val dd = Pipeline.dims(cam, sw >= sh, fx.level)
                var bmp = pb
                if (dd[0] != d[0] || dd[1] != d[1]) bmp = Bitmap.createBitmap(out, 0, dd[0], dd[0], dd[1], Bitmap.Config.ARGB_8888)
                else pb.setPixels(out, 0, d[0], 0, 0, d[0], d[1])
                fcv.drawBitmap(bmp, null, dst, paint)
                Stamp.draw(fcv, W, H, cam, prefs)
                fb.getPixels(fpx, 0, W, 0, 0, W, H)

                var idx = -1
                var tries = 0
                while (idx < 0 && tries < 400) {
                    idx = ve.dequeueInputBuffer(10_000)
                    if (idx < 0) { drain(false); tries++ }
                }
                if (idx < 0) return Result(null, "codec")
                val img = ve.getInputImage(idx)
                if (img != null) fillYuv(img, fpx, W, H)
                ve.queueInputBuffer(idx, 0, W * H * 3 / 2, i * frameUs, 0)
                drain(false)
                if (i % 2 == 0) progress(i.toFloat() / nFrames)
            }
            /* fin */
            var idx = -1
            var t2 = 0
            while (idx < 0 && t2 < 400) { idx = ve.dequeueInputBuffer(10_000); if (idx < 0) { drain(false); t2++ } }
            if (idx >= 0) ve.queueInputBuffer(idx, 0, 0, nFrames * frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            var guard = 0
            while (!drain(true) && guard < 600) guard++
            ok = started && written > 0
            try { if (started) mux.stop() } catch (e: Exception) { ok = false }
            progress(1f)
            return Result(if (ok) vo2.uri ?: vo2.file?.let { Uri.fromFile(it) } else null, if (ok) null else "mux")
        } catch (e: Throwable) {
            return Result(null, e.message ?: e.javaClass.simpleName)
        } finally {
            try { venc?.stop() } catch (e: Exception) { }
            try { venc?.release() } catch (e: Exception) { }
            try { muxer?.release() } catch (e: Exception) { }
            try { mmr.release() } catch (e: Exception) { }
            if (vo != null) MediaSaver.finishVideo(ctx, vo, ok)
        }
    }

    private fun fillYuv(img: android.media.Image, px: IntArray, w: Int, h: Int) {
        val yp = img.planes[0]; val up = img.planes[1]; val vp = img.planes[2]
        val yb = yp.buffer; val ub = up.buffer; val vb = vp.buffer
        val ys = yp.rowStride; val yps = yp.pixelStride
        val us = up.rowStride; val ups = up.pixelStride
        val vs = vp.rowStride; val vps = vp.pixelStride
        val row = ByteArray(w)
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) {
                val p = px[o + x]
                val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
                row[x] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            }
            if (yps == 1) { yb.position(y * ys); yb.put(row, 0, w) }
            else for (x in 0 until w) yb.put(y * ys + x * yps, row[x])
            if ((y and 1) == 0) {
                val cy = y shr 1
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

    /** Decodifica la pista de audio a PCM mono 16 bits y la remuestrea a 44100 Hz (aplica la velocidad). */
    private fun decodeAudio(): ShortArray? {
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
            if (tr < 0 || fmt == null) return null
            ex.selectTrack(tr)
            dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            dec.configure(fmt, null, null, 0)
            dec.start()
            var srcRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRate
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            var mono = ShortArray(sampleRate * 20)
            var n = 0
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var stall = 0
            val maxSamples = srcRate * 60 * 15
            while (!outDone) {
                if (!inDone) {
                    val ii = dec.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val ib = dec.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(ib, 0)
                        if (sz < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { dec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = dec.dequeueOutputBuffer(info, 5_000)
                if (oi >= 0) {
                    stall = 0
                    val ob = dec.getOutputBuffer(oi)
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frames = sb.remaining() / ch
                        if (n + frames > mono.size) mono = mono.copyOf(Math.max(mono.size * 2, n + frames))
                        for (f in 0 until frames) {
                            var acc = 0
                            for (c in 0 until ch) acc += sb.get(f * ch + c).toInt()
                            mono[n++] = (acc / ch).toShort()
                        }
                    }
                    dec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                    if (n > maxSamples) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = dec.outputFormat
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER && inDone) {
                    stall++
                    if (stall > 400) outDone = true
                }
            }
            if (n == 0) return null
            /* remuestreo lineal: ratio = srcRate/44100 * speed */
            val ratio = srcRate.toDouble() / sampleRate * speed
            val outN = Math.max(1, (n / ratio).toInt())
            val res = ShortArray(outN)
            for (i in 0 until outN) {
                val p = i * ratio
                val i0 = p.toInt()
                val i1 = Math.min(n - 1, i0 + 1)
                val fr = p - i0
                res[i] = (mono[Math.min(n - 1, i0)] * (1 - fr) + mono[i1] * fr).toInt().toShort()
            }
            return res
        } finally {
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
            val fxa = AudioFx(cam.audio, fx.level, sampleRate)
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
                            fxa.process(blk, chunk)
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
