package com.softwareanc.audiocore

import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.audiocore.pipeline.Telemetry
import com.softwareanc.audiocore.pipeline.TelemetryFrame
import com.softwareanc.audiocore.pipeline.VoicePipeline
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TelemetryTest {
    private fun run(rate: Int, seconds: Double, signal: FloatArray, telemetry: Telemetry, pipeline: VoicePipeline) {
        val input = FloatArray(pipeline.block)
        val output = FloatArray(pipeline.block)
        var frames = 0L
        for (block in 0 until (seconds * rate / pipeline.block).toInt()) {
            for (i in input.indices) input[i] = signal[(block * pipeline.block + i) % signal.size]
            pipeline.process(input, output)
            frames += pipeline.block
            telemetry.onBlock(1000L, frames, frames)
        }
    }

    @Test
    fun `reports about twenty frames a second at every rate`() {
        for (rate in VoicePipeline.SUPPORTED_SAMPLE_RATES) {
            val pipeline = VoicePipeline(rate)
            val telemetry = Telemetry(pipeline)
            run(rate, 2.0, sine(1000.0, 0.5, rate), telemetry, pipeline)
            assertTrue(telemetry.latest().sequence in 34..46, "$rate Hz: ${telemetry.latest().sequence} frames in 2 s")
        }
    }

    @Test
    fun `shows a tone in the right band and at the right level`() {
        val pipeline = VoicePipeline(RATE, ProcessingConfig.preset(ProcessingMode.NATURAL).copy(strength = 0f))
        val telemetry = Telemetry(pipeline)
        val tone = sine(1000.0, 1.0, RATE)
        for (i in tone.indices) tone[i] *= 0.1f / tone.max()
        run(RATE, 1.0, tone, telemetry, pipeline)
        val frame = telemetry.latest()
        val loudest = frame.inputBands.indices.maxBy { frame.inputBands[it] }
        // Bands are spaced evenly on a logarithmic scale from 80 Hz to 12 kHz.
        val expected = (32 * Math.log(1000.0 / 80) / Math.log(150.0)).toInt()
        assertTrue(abs(loudest - expected) <= 1, "band $loudest, expected $expected")
        assertEquals(-23f, frame.inputDb, 0.5f)
        assertEquals(0.1f, frame.inputWave[0], 0.01f)
    }

    @Test
    fun `a reader never sees a frame that is still being written`() {
        val pipeline = VoicePipeline(16_000)
        val telemetry = Telemetry(pipeline)
        var done = false
        var last = 0L
        val reader = thread {
            while (!done) {
                val frame = telemetry.latest()
                check(frame.sequence >= last) { "went back from $last to ${frame.sequence}" }
                // Both values are written together, so a torn frame would show a difference.
                check(frame.framesRead == frame.framesWritten)
                last = frame.sequence
            }
        }
        run(16_000, 60.0, whiteNoise(1.0, 3).copyOf(16_000), telemetry, pipeline)
        done = true
        reader.join()
        assertTrue(last > 0 && telemetry.latest().inputBands.size == TelemetryFrame.BANDS)
    }
}
