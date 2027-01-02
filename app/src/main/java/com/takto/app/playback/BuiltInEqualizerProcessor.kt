package com.takto.app.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** Stateful ten-band peaking EQ that runs on decoded PCM in Media3's audio sink. */
@UnstableApi
internal class BuiltInEqualizerProcessor : BaseAudioProcessor() {
    @Volatile
    private var configuration = PlaybackPreferences()

    private var appliedConfiguration: PlaybackPreferences? = null
    private var sampleRate = 0
    private var channelCount = 0
    private var sampleEncoding = C.ENCODING_INVALID
    private var preampGain = 1.0
    private val frequencies = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    private val coefficients = DoubleArray(BAND_COUNT * COEFFICIENTS_PER_BAND)
    private var delay = DoubleArray(0)

    fun update(preferences: PlaybackPreferences) {
        configuration = preferences
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0 ||
            (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
                inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        sampleEncoding = inputAudioFormat.encoding
        delay = DoubleArray(BAND_COUNT * channelCount * 2)
        appliedConfiguration = null
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        delay.fill(0.0)
        appliedConfiguration = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inputSize = inputBuffer.remaining()
        if (inputSize == 0) return
        val output = replaceOutputBuffer(inputSize)
        val current = configuration
        if (current !== appliedConfiguration) {
            updateCoefficients(current)
            appliedConfiguration = current
        }
        if (!current.equalizerEnabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        if (sampleEncoding == C.ENCODING_PCM_FLOAT) {
            var sampleIndex = 0
            while (inputBuffer.remaining() >= Float.SIZE_BYTES) {
                output.putFloat(limit(inputSample(inputBuffer.getFloat().toDouble(), sampleIndex++, preampGain)).toFloat())
            }
        } else {
            var sampleIndex = 0
            while (inputBuffer.remaining() >= Short.SIZE_BYTES) {
                val value = inputBuffer.getShort().toDouble() / Short.MAX_VALUE
                val processed = limit(inputSample(value, sampleIndex++, preampGain)).coerceIn(-1.0, 1.0)
                output.putShort((processed * Short.MAX_VALUE).toInt().toShort())
            }
        }
        output.flip()
    }

    private fun inputSample(value: Double, interleavedIndex: Int, gain: Double): Double {
        var sample = value * gain
        val channel = interleavedIndex % channelCount
        repeat(BAND_COUNT) { band ->
            val offset = band * COEFFICIENTS_PER_BAND
            val stateOffset = (band * channelCount + channel) * 2
            val output = coefficients[offset] * sample + delay[stateOffset]
            delay[stateOffset] = coefficients[offset + 1] * sample -
                coefficients[offset + 3] * output + delay[stateOffset + 1]
            delay[stateOffset + 1] = coefficients[offset + 2] * sample -
                coefficients[offset + 4] * output
            sample = output
        }
        return sample
    }

    private fun updateCoefficients(preferences: PlaybackPreferences) {
        coefficients.fill(0.0)
        preampGain = 10.0.pow(preferences.equalizerPreampDb.coerceIn(-12f, 12f) / 20.0)
        // Preserve filter memory while controls move; clearing it here would create a click.
        repeat(BAND_COUNT) { band ->
            val offset = band * COEFFICIENTS_PER_BAND
            val gain = preferences.equalizerGainsDb.getOrElse(band) { 0f }.coerceIn(-12f, 12f)
            if (gain == 0f || frequencies[band] >= sampleRate / 2.0) {
                coefficients[offset] = 1.0
                return@repeat
            }
            val omega = 2.0 * PI * frequencies[band] / sampleRate
            val alpha = sin(omega) / (2.0 * QUALITY_FACTOR)
            val amplitude = 10.0.pow(gain / 40.0)
            val a0 = 1.0 + alpha / amplitude
            coefficients[offset] = (1.0 + alpha * amplitude) / a0
            coefficients[offset + 1] = (-2.0 * cos(omega)) / a0
            coefficients[offset + 2] = (1.0 - alpha * amplitude) / a0
            coefficients[offset + 3] = (-2.0 * cos(omega)) / a0
            coefficients[offset + 4] = (1.0 - alpha / amplitude) / a0
        }
        if (!preferences.equalizerEnabled) delay.fill(0.0)
    }

    private fun limit(sample: Double): Double {
        val magnitude = kotlin.math.abs(sample)
        if (magnitude <= LIMIT_THRESHOLD) return sample
        // A soft knee keeps boosted peaks below full scale without hard clipping.
        val excess = magnitude - LIMIT_THRESHOLD
        val limited = LIMIT_THRESHOLD + excess / (1.0 + excess / LIMIT_KNEE)
        return sign(sample) * limited
    }

    private companion object {
        const val BAND_COUNT = 10
        const val COEFFICIENTS_PER_BAND = 5
        const val QUALITY_FACTOR = 1.0
        const val LIMIT_THRESHOLD = 0.98
        const val LIMIT_KNEE = 0.02
    }
}
