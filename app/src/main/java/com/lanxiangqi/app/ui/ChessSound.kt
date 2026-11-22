package com.lanxiangqi.app.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Short synthesized wooden taps and chimes. Samples live only in memory. */
class ChessSound {
    enum class Cue { MOVE, CAPTURE, CHECK, END }

    private val tracks = mutableMapOf<Cue, AudioTrack>()
    private var playing: AudioTrack? = null

    fun play(cue: Cue) {
        runCatching {
            playing?.stop()
            val track = tracks[cue] ?: createTrack(cue).also { tracks[cue] = it }
            track.reloadStaticData()
            track.play()
            playing = track
        }
    }

    fun pause() {
        runCatching { playing?.stop() }
        playing = null
    }

    fun release() {
        pause()
        tracks.values.forEach { it.release() }
        tracks.clear()
    }

    private fun createTrack(cue: Cue): AudioTrack {
        val notes = when (cue) {
            Cue.MOVE -> listOf(Note(0.0, 405.0, 46.0, 0.32, true))
            Cue.CAPTURE -> listOf(Note(0.0, 222.0, 32.0, 0.43, true), Note(0.037, 298.0, 42.0, 0.21, true))
            Cue.CHECK -> listOf(Note(0.0, 342.0, 45.0, 0.31, true), Note(0.055, 523.25, 12.0, 0.22), Note(0.12, 659.25, 14.0, 0.18))
            Cue.END -> listOf(Note(0.0, 392.0, 10.0, 0.22), Note(0.09, 493.88, 10.0, 0.21), Note(0.19, 587.33, 11.0, 0.24))
        }
        val rate = 24_000
        val duration = when (cue) {
            Cue.MOVE -> 0.15
            Cue.CAPTURE -> 0.22
            Cue.CHECK -> 0.48
            Cue.END -> 0.65
        }
        val random = Random(47)
        val samples = ShortArray((rate * duration).toInt()) { index ->
            val time = index.toDouble() / rate
            val value = notes.sumOf { note ->
                val age = time - note.start
                if (age < 0) {
                    0.0
                } else {
                    val wave = 2 * PI * note.frequency * age
                    val partial = if (note.wood) 1.73 else 2.0
                    val attack = (age * 850.0).coerceAtMost(1.0)
                    val grain = if (note.wood) (random.nextDouble() - 0.5) * exp(-age * 180) else 0.0
                    (sin(wave) * 0.75 + sin(wave * partial) * 0.2 + grain) *
                        attack * exp(-age * note.decay) * note.volume
                }
            }
            (value.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        if (track.write(samples, 0, samples.size) != samples.size) {
            track.release()
            error("Could not load chess sound")
        }
        return track
    }

    private data class Note(
        val start: Double,
        val frequency: Double,
        val decay: Double,
        val volume: Double,
        val wood: Boolean = false
    )
}
