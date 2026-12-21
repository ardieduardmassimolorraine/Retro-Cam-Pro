package com.retrocam.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** Sonidos reales (muestras WAV): obturador mecánico / digital / cinta, inicio y fin de grabación. */
class Sfx(ctx: Context) {
    private val pool: SoundPool
    private val ids = HashMap<String, Int>()
    private val loaded = HashSet<Int>()

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        pool = SoundPool.Builder().setMaxStreams(3).setAudioAttributes(attrs).build()
        pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded.add(id) }
        ids["mech"] = pool.load(ctx, R.raw.mech, 1)
        ids["digital"] = pool.load(ctx, R.raw.digital, 1)
        ids["tape"] = pool.load(ctx, R.raw.tape, 1)
        ids["recOn"] = pool.load(ctx, R.raw.rec_on, 1)
        ids["recOff"] = pool.load(ctx, R.raw.rec_off, 1)
    }

    fun play(kind: String, vol: Float = 1f) {
        val id = ids[kind] ?: return
        if (!loaded.contains(id)) return
        pool.play(id, vol, vol, 1, 0, 1f)
    }

    fun release() { pool.release() }
}
