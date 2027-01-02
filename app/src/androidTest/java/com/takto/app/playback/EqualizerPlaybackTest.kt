package com.takto.app.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class EqualizerPlaybackTest {
    @Test
    fun preferencesAndMultipleCustomPresetsSurviveStoreRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = PlaybackPreferencesStore(context)
        val original = store.load()
        val custom = listOf(
            EqualizerPreset("test-one", "Studio", List(10) { if (it == 2) 3f else 0f }, -1f),
            EqualizerPreset("test-two", "Warm", List(10) { if (it == 0) 5f else 0f }, 1.5f),
        )
        try {
            store.save(original.copy(
                equalizerEnabled = false,
                equalizerPresetId = "test-two",
                equalizerGainsDb = List(10) { if (it == 5) -2.5f else 0f },
                equalizerPreampDb = 2f,
                customEqualizerPresets = custom,
            ))

            val restored = PlaybackPreferencesStore(context).load()
            assertEquals(false, restored.equalizerEnabled)
            assertEquals("test-two", restored.equalizerPresetId)
            assertEquals(List(10) { if (it == 5) -2.5f else 0f }, restored.equalizerGainsDb)
            assertEquals(2f, restored.equalizerPreampDb)
            assertEquals(custom, restored.customEqualizerPresets)
        } finally {
            store.save(original)
        }
    }

    @Test
    fun processorAppliesBandAndPreampGainToPcmAndKeepsOutputBelowFullScale() {
        val gains = List(10) { if (it == 5) 6f else 0f }
        val source = sinePcm(amplitude = 0.12, count = 480, frequency = 1000.0)
        val flat = process(PlaybackPreferences(equalizerEnabled = true), source)
        val boosted = process(PlaybackPreferences(
            equalizerEnabled = true,
            equalizerGainsDb = gains,
            equalizerPreampDb = 3f,
        ), source)
        val bypassed = process(PlaybackPreferences(
            equalizerEnabled = false,
            equalizerGainsDb = gains,
            equalizerPreampDb = 3f,
        ), source)

        assertTrue(rms(boosted) > rms(flat) * 1.5)
        assertEquals(rms(source.duplicate().order(ByteOrder.nativeOrder())), rms(bypassed), 0.00001)

        val loud = ByteBuffer.allocateDirect(480 * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
        repeat(480) { loud.putShort((Short.MAX_VALUE * 0.98).toInt().toShort()) }
        loud.flip()
        val limited = process(PlaybackPreferences(
            equalizerEnabled = true,
            equalizerGainsDb = List(10) { 12f },
            equalizerPreampDb = 12f,
        ), loud)
        var maximumMagnitude = 0
        while (limited.remaining() >= Short.SIZE_BYTES) {
            maximumMagnitude = maxOf(maximumMagnitude, kotlin.math.abs(limited.getShort().toInt()))
        }
        assertTrue(maximumMagnitude < Short.MAX_VALUE)
    }

    @Test
    fun disabledProcessorHandlesEmptyBufferAndAudioProcessingPipeline() {
        val processor = BuiltInEqualizerProcessor().apply {
            update(PlaybackPreferences(equalizerEnabled = false))
        }
        val pipeline = AudioProcessingPipeline(ImmutableList.of(processor))
        val format = AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT)
        pipeline.configure(format)
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(pipeline.isOperational)
        assertFalse(pipeline.getOutput().hasRemaining())

        val source = sinePcm(amplitude = 0.25, count = 480, frequency = 1000.0)
        val input = source.duplicate().order(ByteOrder.nativeOrder())
        pipeline.queueInput(input)
        assertFalse(input.hasRemaining())
        assertEquals(source.remaining(), pipeline.getOutput().remaining())

        pipeline.reset()
        pipeline.configure(format)
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertFalse(pipeline.getOutput().hasRemaining())
    }

    private fun process(preferences: PlaybackPreferences, input: ByteBuffer): ByteBuffer {
        val processor = BuiltInEqualizerProcessor().apply { update(preferences) }
        processor.configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.queueInput(input.duplicate().order(ByteOrder.nativeOrder()))
        return processor.getOutput()
    }

    private fun sinePcm(amplitude: Double, count: Int, frequency: Double): ByteBuffer =
        ByteBuffer.allocateDirect(count * Short.SIZE_BYTES).order(ByteOrder.nativeOrder()).apply {
            repeat(count) { index ->
                val value = amplitude * kotlin.math.sin(2.0 * Math.PI * frequency * index / 48_000)
                putShort((value * Short.MAX_VALUE).toInt().toShort())
            }
            flip()
        }

    private fun rms(pcm: ByteBuffer): Double {
        var sum = 0.0
        var count = 0
        while (pcm.remaining() >= Short.SIZE_BYTES) {
            val sample = pcm.getShort().toDouble() / Short.MAX_VALUE
            sum += sample * sample
            count++
        }
        return sqrt(sum / count)
    }
}
