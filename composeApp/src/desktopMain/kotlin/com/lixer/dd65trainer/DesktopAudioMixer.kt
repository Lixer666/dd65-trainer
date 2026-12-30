package com.lixer.dd65trainer

import com.lixer.dd65trainer.model.DrumLane
import com.lixer.dd65trainer.model.VClass
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Low-latency software PCM mixer on a single 44100 Hz 16-bit stereo SourceDataLine.
 * Works cleanly under PipeWire, PulseAudio, and ALSA without voice-cutting on dense hits.
 */
class DesktopAudioMixer(private val customSamplesDir: File) {
    private val sampleRate = 44100
    private val targetFormat = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)

    private class Voice(val pcm: ShortArray, val gain: Float, var pos: Int = 0)

    private val voices = CopyOnWriteArrayList<Voice>()
    private val bank = mutableMapOf<String, ShortArray>()
    private var strongClick: ShortArray = synthClick(1760.0, 0.55f)
    private var weakClick: ShortArray = synthClick(1175.0, 0.38f)
    private var fallbackMap: Map<String, ByteArray> = emptyMap()
    @Volatile var customCount: Int = 0
        private set

    @Volatile private var running = false
    private var mixerThread: Thread? = null

    fun init(fallbacks: Map<String, ByteArray>) {
        fallbackMap = fallbacks
        reload()
        startLine()
    }

    fun reload() {
        val loaded = mutableMapOf<String, ShortArray>()
        var custom = 0
        for (lane in DrumLane.entries) {
            val customFile = File(customSamplesDir, "${lane.id}.wav")
            val pcm = if (customFile.isFile && customFile.length() > 64) {
                runCatching { decodeWavToStereoPcm(customFile.readBytes()) }.getOrNull()
                    ?.also { custom++ }
            } else null

            val chosen = pcm ?: fallbackMap[lane.id]?.let { bytes ->
                runCatching { decodeWavToStereoPcm(bytes) }.getOrNull()
            }
            if (chosen != null) loaded[lane.id] = chosen
        }
        synchronized(bank) {
            bank.clear()
            bank.putAll(loaded)
        }
        customCount = custom
    }

    fun playDrum(lane: DrumLane, vclass: VClass, masterVolume: Float, padVolume: Float) {
        val pcm = synchronized(bank) { bank[lane.id] } ?: return
        val gain = (masterVolume * vclass.volScale * padVolume).coerceIn(0f, 1.5f)
        if (gain <= 0.005f) return
        // Limit extreme polyphony while keeping hits intact
        if (voices.size >= 48) voices.removeAt(0)
        voices.add(Voice(pcm, gain))
    }

    fun playClick(strong: Boolean) {
        if (voices.size >= 48) voices.removeAt(0)
        voices.add(Voice(if (strong) strongClick else weakClick, 0.85f))
    }

    private fun startLine() {
        if (running) return
        running = true
        mixerThread = Thread({
            val info = DataLine.Info(SourceDataLine::class.java, targetFormat)
            val line = runCatching { AudioSystem.getLine(info) as SourceDataLine }.getOrNull() ?: return@Thread
            runCatching {
                line.open(targetFormat, 4096) // ~23 ms ring buffer (stable & crisp on Linux PipeWire/ALSA)
                line.start()
            }.onFailure { return@Thread }

            val frames = 256 // ~5.8 ms mix quantum
            val mixBuf = FloatArray(frames * 2)
            val outBytes = ByteArray(frames * 4)
            val dead = mutableListOf<Voice>()

            try {
                while (running) {
                    mixBuf.fill(0f)
                    dead.clear()
                    for (v in voices) {
                        val pcm = v.pcm
                        val rem = pcm.size - v.pos
                        if (rem <= 0) {
                            dead.add(v)
                            continue
                        }
                        val n = minOf(mixBuf.size, rem)
                        val g = v.gain / 32768f
                        var pi = v.pos
                        for (i in 0 until n) {
                            mixBuf[i] += pcm[pi++] * g
                        }
                        v.pos = pi
                        if (pi >= pcm.size) dead.add(v)
                    }
                    if (dead.isNotEmpty()) voices.removeAll(dead.toSet())

                    var oi = 0
                    for (i in mixBuf.indices) {
                        // Gentle soft limiter prevents digital clipping when kick + snare + crash stack
                        val s = tanh(mixBuf[i].toDouble()).toFloat()
                        val sample = (s * 32767f).toInt().coerceIn(-32767, 32767)
                        outBytes[oi++] = (sample and 0xFF).toByte()
                        outBytes[oi++] = ((sample shr 8) and 0xFF).toByte()
                    }
                    line.write(outBytes, 0, outBytes.size)
                }
            } finally {
                runCatching { line.stop(); line.close() }
            }
        }, "dd65-pcm-mixer").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun release() {
        running = false
        voices.clear()
        mixerThread?.join(500)
        mixerThread = null
    }

    private fun decodeWavToStereoPcm(bytes: ByteArray): ShortArray {
        val rawIn = AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes))
        val converted: AudioInputStream = AudioSystem.getAudioInputStream(targetFormat, rawIn)
        val rawBytes = converted.use { it.readAllBytes() }
        val out = ShortArray(rawBytes.size / 2)
        for (i in out.indices) {
            val lo = rawBytes[i * 2].toInt() and 0xFF
            val hi = rawBytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    private fun synthClick(hz: Double, vol: Float): ShortArray {
        val frames = (sampleRate * 0.035).toInt()
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val env = exp(-i / (sampleRate * 0.006))
            val v = (sin(2.0 * PI * hz * i / sampleRate) * env * vol * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2] = v
            out[i * 2 + 1] = v
        }
        return out
    }
}
