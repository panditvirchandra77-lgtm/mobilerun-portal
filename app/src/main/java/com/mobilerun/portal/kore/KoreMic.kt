package com.mobilerun.portal.kore

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.mobilerun.portal.kore.live.LiveProtocol
import kotlin.math.sqrt

/**
 * Phone mic -> 16 kHz mono PCM16, 100 ms chunks, for Gemini Live. VOICE_COMMUNICATION first
 * (platform echo canceller, with MODE_IN_COMMUNICATION from KoreAudioRoute), plus AEC + NS + AGC
 * on the record session; plain MIC only if VOICE_COMMUNICATION cannot open. Port of Nebula One's KoreMic.
 */
class KoreMic(private val onChunk: (ByteArray) -> Unit) {
    @Volatile private var running = false
    @Volatile var level = 0; private set
    @Volatile var source = "-"; private set
    @Volatile var effects = "-"; private set
    private var thread: Thread? = null

    private class Opened(val rec: AudioRecord, val fx: List<AudioEffect>, val label: String)

    @SuppressLint("MissingPermission")
    private fun open(src: Int): Opened? {
        val rate = LiveProtocol.INPUT_SAMPLE_RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val made: AudioRecord? = try {
            AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
        } catch (_: Exception) {
            null
        }
        val r = made ?: return null
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        val fx = ArrayList<AudioEffect>()
        val names = ArrayList<String>()
        if (AcousticEchoCanceler.isAvailable()) try { AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true }?.let { fx.add(it); names.add("AEC") } } catch (_: Exception) {}
        if (NoiseSuppressor.isAvailable()) try { NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true }?.let { fx.add(it); names.add("NS") } } catch (_: Exception) {}
        if (AutomaticGainControl.isAvailable()) try { AutomaticGainControl.create(r.audioSessionId)?.apply { enabled = true }?.let { fx.add(it); names.add("AGC") } } catch (_: Exception) {}
        try {
            r.startRecording()
        } catch (_: Exception) {
            fx.forEach { try { it.release() } catch (_: Exception) {} }
            r.release()
            return null
        }
        return Opened(r, fx, if (names.isEmpty()) "none" else names.joinToString("+"))
    }

    /** False if no mic source could be opened (permission / busy). */
    fun start(): Boolean {
        if (running) return true
        var opened: Opened? = null
        for ((src, name) in SOURCES) {
            opened = open(src)
            if (opened != null) { source = name; break }
        }
        val o = opened ?: run { Log.w(KoreLog.TAG, "mic: no source opened"); return false }
        effects = o.label
        Log.i(KoreLog.TAG, "mic: source=$source fx=$effects")
        running = true
        thread = Thread({
            val buf = ByteArray(CHUNK)
            while (running) {
                val n = o.rec.read(buf, 0, buf.size)
                if (n <= 0) { try { Thread.sleep(10) } catch (_: InterruptedException) { break }; continue }
                val chunk = buf.copyOf(n)
                level = rms(chunk).toInt()
                onChunk(chunk)
            }
            try { o.rec.stop() } catch (_: Exception) {}
            o.fx.forEach { try { it.release() } catch (_: Exception) {} }
            try { o.rec.release() } catch (_: Exception) {}
        }, "kore-mic").apply { priority = Thread.MAX_PRIORITY; start() }
        return true
    }

    fun stop() {
        running = false
        thread = null
        level = 0
    }

    companion object {
        private const val CHUNK = LiveProtocol.INPUT_SAMPLE_RATE / 10 * 2 // 100 ms

        private val SOURCES = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
            MediaRecorder.AudioSource.MIC to "MIC",
        )

        fun rms(b: ByteArray): Double {
            var sum = 0.0
            val n = b.size / 2
            if (n == 0) return 0.0
            for (i in 0 until n) {
                val s = ((b[2 * i + 1].toInt() shl 8) or (b[2 * i].toInt() and 0xff)).toShort().toDouble()
                sum += s * s
            }
            return sqrt(sum / n)
        }
    }
}
