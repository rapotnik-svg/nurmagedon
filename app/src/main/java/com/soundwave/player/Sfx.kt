package com.soundwave.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Звуки интерфейса. Синтезируются в коде, файлы не нужны. */
object Sfx {
    enum class S { CLICK, TICK, OPEN, CLOSE, ON, OFF, ERROR, SUCCESS }

    private class Note(
        val freq: Double,
        val start: Double,
        val dur: Double,
        val decay: Double = 28.0,
        val vol: Double = 1.0
    )

    private const val SR = 44100
    private val tracks = HashMap<S, AudioTrack>()
    private var ready = false

    @Volatile
    var enabled = true

    fun init(ctx: Context) {
        enabled = Prefs.sound(ctx)
        if (ready) return
        ready = true
        try {
            tracks[S.CLICK] = make(synth(0.08, Note(1760.0, 0.0, 0.07, 60.0), Note(2637.0, 0.0, 0.04, 100.0, 0.35)))
            tracks[S.TICK] = make(synth(0.04, Note(2400.0, 0.0, 0.03, 160.0, 0.6)))
            tracks[S.OPEN] = make(
                synth(0.40, Note(1046.5, 0.0, 0.25, 16.0), Note(1318.5, 0.07, 0.25, 16.0), Note(1568.0, 0.14, 0.26, 14.0))
            )
            tracks[S.CLOSE] = make(
                synth(0.40, Note(1568.0, 0.0, 0.25, 16.0), Note(1318.5, 0.07, 0.25, 16.0), Note(1046.5, 0.14, 0.26, 14.0))
            )
            tracks[S.ON] = make(synth(0.30, Note(880.0, 0.0, 0.2, 20.0), Note(1318.5, 0.08, 0.22, 18.0)))
            tracks[S.OFF] = make(synth(0.30, Note(1318.5, 0.0, 0.2, 20.0), Note(880.0, 0.08, 0.22, 18.0)))
            tracks[S.ERROR] = make(synth(0.35, Note(220.0, 0.0, 0.2, 14.0), Note(185.0, 0.1, 0.24, 12.0)))
            tracks[S.SUCCESS] = make(
                synth(0.50, Note(1046.5, 0.0, 0.25, 14.0), Note(1568.0, 0.09, 0.25, 14.0), Note(2093.0, 0.18, 0.3, 12.0))
            )
        } catch (_: Throwable) {
        }
    }

    fun play(s: S) {
        if (!enabled) return
        val t = tracks[s] ?: return
        try {
            if (t.playState != AudioTrack.PLAYSTATE_STOPPED) t.stop()
            t.reloadStaticData()
            t.play()
        } catch (_: Throwable) {
        }
    }

    private fun synth(total: Double, vararg notes: Note): ShortArray {
        val len = (total * SR).toInt()
        val buf = FloatArray(len)
        for (n in notes) {
            val s0 = (n.start * SR).toInt()
            val nl = (n.dur * SR).toInt()
            for (i in 0 until nl) {
                val idx = s0 + i
                if (idx >= len) break
                val t = i.toDouble() / SR
                val env = min(1.0, t / 0.003) * exp(-t * n.decay)
                val ph = 2.0 * PI * n.freq * t
                val v = sin(ph) + 0.3 * sin(2 * ph) + 0.1 * sin(3 * ph)
                buf[idx] += (v * env * n.vol).toFloat()
            }
        }
        val out = ShortArray(len)
        for (i in 0 until len) {
            val v = (buf[i] * 0.5f).coerceIn(-1f, 1f)
            out[i] = (v * 32767f).toInt().toShort()
        }
        return out
    }

    private fun make(data: ShortArray): AudioTrack {
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SR)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(data.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        t.write(data, 0, data.size)
        return t
    }
}
