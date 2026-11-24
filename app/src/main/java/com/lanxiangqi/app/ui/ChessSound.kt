package com.lanxiangqi.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.lanxiangqi.app.R

class ChessSound(context: Context) {
    enum class Cue(val resource: Int) {
        MOVE(R.raw.move), CAPTURE(R.raw.capture), CHECK(R.raw.check), END(R.raw.end)
    }

    private val pool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
        .build()
    private val samples = Cue.values().associateWith { pool.load(context, it.resource, 1) }
    private val streams = mutableMapOf<Cue, Int>()

    fun play(cue: Cue) {
        if (cue != Cue.MOVE) {
            for (previous in listOf(Cue.CAPTURE, Cue.CHECK, Cue.END)) {
                streams.remove(previous)?.let(pool::stop)
            }
        }
        streams[cue]?.let(pool::stop)
        streams[cue] = pool.play(samples.getValue(cue), 1f, 1f, 1, 0, 1f)
    }

    fun pause() {
        streams.values.forEach(pool::stop)
        streams.clear()
    }

    fun release() = pool.release()
}
