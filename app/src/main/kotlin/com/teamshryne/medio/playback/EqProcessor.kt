package com.teamshryne.medio.playback

import androidx.annotation.FloatRange
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * 5-band parametric EQ as a Media3 AudioProcessor with an RBJ biquad
 * chain (lowshelf 60Hz, peaking 230/910/3600, highshelf 14kHz) + preamp.
 * Gains in dB, clamped to [-12, +12]; preamp [-15, +15]. Soft clipping
 * guard via tanh-free hard clamp (values beyond int16 range clamp) —
 * preamp defaults keep most material clean; presets are conservative.
 */
@UnstableApi
class EqProcessor : AudioProcessor {

    // RBJ biquad coefficients per stage.
    private data class Stage(var b0: Float = 1f, var b1: Float = 0f, var b2: Float = 0f, var a0: Float = 1f, var a1: Float = 0f, var a2: Float = 0f) {
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }
        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    private val stages = Array(5) { Stage() }
    private var preampDb = 0f
    @Volatile var enabled = false

    private var inputFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private val buffer = AudioProcessor.AudioBuffer()

    // gains: [60, 230, 910, 3600, 14000] dB
    @Volatile var gainsDb: FloatArray = FloatArray(5)
        set(value) {
            field = value.copyOf()
            recompute()
        }

    @Volatile var preamp: Float = 0f
        set(value) {
            field = value.coerceIn(-15f, 15f)
            recompute()
        }

    private fun recompute() {
        val sr = inputFormat.sampleRate.takeIf { it > 0 } ?: 48000
        val freqs = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
        val q = 0.9f
        for (i in 0 until 5) {
            val gainDb = gainsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            val a = 10f.pow(gainDb / 40f)
            val w0 = 2 * PI * freqs[i] / sr
            val cosW = cos(w0).toFloat()
            val sinW = sin(w0).toFloat()
            val alpha = (sinW / (2 * q)).toFloat()
            val (b0, b1, b2, a0, a1, a2) = when (i) {
                0 -> { // lowshelf
                    val alpha2 = alpha * sqrt(2f)
                    floatArrayOf(
                        a * ((a + 1) - (a - 1) * cosW + 2 * sqrt(a) * alpha2),
                        2 * a * ((a - 1) - (a + 1) * cosW),
                        a * ((a + 1) - (a - 1) * cosW - 2 * sqrt(a) * alpha2),
                        (a + 1) + (a - 1) * cosW + 2 * sqrt(a) * alpha2,
                        -2 * ((a - 1) + (a + 1) * cosW),
                        (a + 1) + (a - 1) * cosW - 2 * sqrt(a) * alpha2,
                    )
                }
                4 -> { // highshelf
                    val alpha2 = alpha * sqrt(2f)
                    floatArrayOf(
                        a * ((a + 1) + (a - 1) * cosW + 2 * sqrt(a) * alpha2),
                        -2 * a * ((a - 1) + (a + 1) * cosW),
                        a * ((a + 1) + (a - 1) * cosW - 2 * sqrt(a) * alpha2),
                        (a + 1) - (a - 1) * cosW + 2 * sqrt(a) * alpha2,
                        2 * ((a - 1) - (a + 1) * cosW),
                        (a + 1) - (a - 1) * cosW - 2 * sqrt(a) * alpha2,
                    )
                }
                else -> floatArrayOf( // peaking
                    1 + alpha * a,
                    -2 * cosW,
                    1 - alpha * a,
                    1 + alpha / a,
                    -2 * cosW,
                    1 - alpha / a,
                )
            }
            val inv = 1f / a0
            stages[i] = Stage(b0 * inv, b1 * inv, b2 * inv, 1f, a1 * inv, a2 * inv)
        }
    }

    override fun configure(inputFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputFormat == AudioProcessor.AudioFormat.NOT_SET ||
            (inputFormat.encoding == C.ENCODING_PCM_16BIT || inputFormat.encoding == C.ENCODING_PCM_FLOAT)
        if (!supported) return AudioProcessor.AudioFormat.NOT_SET
        this.inputFormat = inputFormat
        outputFormat = inputFormat
        recompute()
        stages.forEach { it.reset() }
        return outputFormat
    }

    override fun isActive(): Boolean = enabled && inputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!isActive()) {
            buffer.data = inputBuffer
            buffer.position = inputBuffer.position()
            buffer.limit = inputBuffer.limit()
            buffer.size = inputBuffer.remaining()
            return
        }
        val out = ByteBuffer.allocateDirect(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        val preampLin = 10f.pow(preampDb / 20f)
        val channels = max(1, inputFormat.channelCount)
        if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) {
            val fb = inputBuffer.asFloatBuffer()
            val ob = out.asFloatBuffer()
            val frame = FloatArray(channels)
            while (fb.hasRemaining()) {
                fb.get(frame)
                for (c in frame.indices) {
                    var v = frame[c] * preampLin
                    for (st in stages) v = st.process(v)
                    frame[c] = v.coerceIn(-1f, 1f)
                }
                ob.put(frame)
            }
            out.position(inputBuffer.remaining())
        } else {
            val sb = inputBuffer.asShortBuffer()
            val ob = out.asShortBuffer()
            val frame = ShortArray(channels)
            while (sb.hasRemaining()) {
                sb.get(frame)
                for (c in frame.indices) {
                    var v = frame[c].toFloat() / 32768f * preampLin
                    for (st in stages) v = st.process(v)
                    frame[c] = (v.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                }
                ob.put(frame)
            }
            out.position(inputBuffer.remaining())
        }
        out.flip()
        buffer.data = out
        buffer.position = out.position()
        buffer.limit = out.limit()
        buffer.size = out.remaining()
    }

    override fun getOutput(): ByteBuffer = buffer.data ?: java.nio.ByteBuffer.allocate(0)

    override fun getOutputFormat(): AudioProcessor.AudioFormat = outputFormat

    override fun reset() {
        stages.forEach { it.reset() }
    }

    override fun flush() {
        stages.forEach { it.reset() }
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
