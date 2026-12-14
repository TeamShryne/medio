package com.teamshryne.medio.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.*

/**
 * 5-band parametric EQ as a Media3 BaseAudioProcessor (RBJ biquads:
 * lowshelf 60Hz, peaking 230/910/3600, highshelf 14kHz + preamp).
 * Lives inside ExoPlayer's audio sink, so it behaves identically on
 * every device with no system effect HAL involved. 16-bit PCM only;
 * other formats are rejected so the sink renegotiates cleanly.
 */
@OptIn(UnstableApi::class)
class EqProcessor : BaseAudioProcessor() {

    private class Stage(var b0: Float, var b1: Float, var b2: Float, var a1: Float, var a2: Float) {
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }
        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    @Volatile var enabled = false
    @Volatile var gainsDb: FloatArray = FloatArray(5)
        set(value) { field = value.copyOf(); rebuild() }
    @Volatile var preamp: Float = 0f
        set(value) { field = value.coerceIn(-15f, 15f) }

    private var sampleRate = 0
    private var channels = 1
    @Volatile private var stages: List<Stage> = emptyList()

    @Synchronized
    private fun rebuild() {
        if (sampleRate <= 0) return
        val freqs = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
        val q = 0.9f
        stages = (0 until 5).map { i ->
            val gainDb = gainsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2 * PI * freqs[i] / sampleRate
            val cosW = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW / (2 * q)
            val coeffs: DoubleArray = when (i) {
                0 -> {
                    val al = alpha * sqrt(2.0)
                    doubleArrayOf(
                        a * ((a + 1) - (a - 1) * cosW + 2 * sqrt(a) * al),
                        2 * a * ((a - 1) - (a + 1) * cosW),
                        a * ((a + 1) - (a - 1) * cosW - 2 * sqrt(a) * al),
                        (a + 1) + (a - 1) * cosW + 2 * sqrt(a) * al,
                        -2 * ((a - 1) + (a + 1) * cosW),
                        (a + 1) + (a - 1) * cosW - 2 * sqrt(a) * al,
                    )
                }
                4 -> {
                    val al = alpha * sqrt(2.0)
                    doubleArrayOf(
                        a * ((a + 1) + (a - 1) * cosW + 2 * sqrt(a) * al),
                        -2 * a * ((a - 1) + (a + 1) * cosW),
                        a * ((a + 1) + (a - 1) * cosW - 2 * sqrt(a) * al),
                        (a + 1) - (a - 1) * cosW + 2 * sqrt(a) * al,
                        2 * ((a - 1) - (a + 1) * cosW),
                        (a + 1) - (a - 1) * cosW - 2 * sqrt(a) * al,
                    )
                }
                else -> doubleArrayOf(
                    1 + alpha * a, -2 * cosW, 1 - alpha * a,
                    1 + alpha / a, -2 * cosW, 1 - alpha / a,
                )
            }
            val inv = 1.0 / coeffs[3]
            Stage(
                (coeffs[0] * inv).toFloat(), (coeffs[1] * inv).toFloat(), (coeffs[2] * inv).toFloat(),
                (coeffs[4] * inv).toFloat(), (coeffs[5] * inv).toFloat(),
            )
        }
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount > 2) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        synchronized(this) { rebuild(); stages.forEach { it.reset() } }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (!enabled || stages.isEmpty()) {
            output.put(inputBuffer)
        } else {
            val preampLin = 10.0.pow(preamp / 20.0)
            val snapshot = stages
            while (inputBuffer.hasRemaining()) {
                for (c in 0 until channels) {
                    if (!inputBuffer.hasRemaining()) break
                    var v = inputBuffer.short.toDouble() / 32768.0 * preampLin
                    for (st in snapshot) v = st.process(v.toFloat()).toDouble()
                    output.putShort((v.coerceIn(-1.0, 1.0) * 32767).roundToInt().toShort())
                }
            }
        }
        output.flip()
    }

    override fun onFlush() { synchronized(this) { stages.forEach { it.reset() } } }

    override fun onReset() {
        sampleRate = 0
        synchronized(this) { stages.forEach { it.reset() } }
    }
}

/** Preset gain sets (dB) per band [60, 230, 910, 3.6k, 14k] + preamp. */
object EqPresets {
    data class Preset(val name: String, val gains: FloatArray, val preamp: Float)

    val all: List<Preset> = listOf(
        Preset("Flat", floatArrayOf(0f, 0f, 0f, 0f, 0f), 0f),
        Preset("Bass Boost", floatArrayOf(7f, 4f, 0f, -1f, -2f), -3f),
        Preset("Treble Boost", floatArrayOf(-2f, -1f, 0f, 4f, 7f), -3f),
        Preset("Vocal", floatArrayOf(-3f, 1f, 5f, 4f, 1f), -2f),
        Preset("Rock", floatArrayOf(5f, 2f, -1f, 3f, 6f), -3f),
        Preset("Jazz", floatArrayOf(4f, 2f, 0f, 2f, 4f), -2f),
        Preset("Classical", floatArrayOf(2f, 0f, -1f, 0f, 3f), 0f),
        Preset("Electronic", floatArrayOf(6f, 1f, -2f, 2f, 5f), -4f),
        Preset("Loudness", floatArrayOf(5f, 3f, 1f, 3f, 5f), -2f),
        Preset("Late Night", floatArrayOf(-2f, 0f, 3f, 2f, -3f), -6f),
    )

    fun byName(name: String): Preset = all.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: all[0]
}
