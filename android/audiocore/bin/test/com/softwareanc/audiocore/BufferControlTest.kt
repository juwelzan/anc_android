package com.softwareanc.audiocore

import com.softwareanc.audiocore.engine.BufferController
import com.softwareanc.audiocore.engine.ElasticResampler
import com.softwareanc.audiocore.engine.FrameTime
import com.softwareanc.audiocore.engine.LatencyMath
import com.softwareanc.audiocore.engine.TimingStats
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ElasticResamplerTest {
    @Test
    fun `is transparent at ratio one`() {
        val x = whiteNoise(0.5, 1280)
        val resampler = ElasticResampler()
        val out = FloatArray(ElasticResampler.outputCapacity(x.size))
        assertEquals(x.size, resampler.process(x, x.size, out))
        for (i in 2 until x.size) assertEquals(x[i - 2], out[i])
    }

    @Test
    fun `stretches a tone without audible distortion`() {
        val resampler = ElasticResampler().apply { ratio = 1.002 }
        val x = sine(1000.0, 0.5, RATE)
        val out = FloatArray(ElasticResampler.outputCapacity(x.size))
        val n = resampler.process(x, x.size, out)
        assertEquals(RATE * 1.002, n.toDouble(), 2.0)
        // The result must be a clean tone at 1000 / 1.002 Hz, whatever its phase.
        val w = 2 * Math.PI * 1000 / 1.002 / RATE
        var residual = 0.0
        for (i in 100 until n - 1) {
            val e = out[i + 1] - 2 * kotlin.math.cos(w) * out[i] + out[i - 1]
            residual += e * e
        }
        assertTrue(kotlin.math.sqrt(residual / n) < 1e-3)
    }
}

class BufferControllerTest {
    /** Simulates an output clock that is off by [ppm] and returns the lowest and final level. */
    private fun simulate(ppm: Double): Pair<Double, Double> {
        val controller = BufferController(RATE, burst = 240, initialTarget = 960, maxTarget = 5760)
        val resampler = ElasticResampler()
        val block = FloatArray(128)
        val out = FloatArray(ElasticResampler.outputCapacity(128))
        var level = 960.0
        var lowest = level
        repeat(375 * 240) {
            resampler.ratio = controller.update(level.toInt(), 128)
            level += resampler.process(block, 128, out)
            level -= 128 * (1 + ppm / 1e6)
            lowest = minOf(lowest, level)
        }
        return lowest to level
    }

    @Test
    fun `absorbs clock differences for minutes without running dry`() {
        for (ppm in listOf(-400.0, -50.0, 0.0, 50.0, 400.0)) {
            val (lowest, final) = simulate(ppm)
            assertTrue(lowest > 600, "$ppm ppm: level fell to $lowest")
            assertTrue(abs(final - 960) < 60, "$ppm ppm: level ended at $final")
        }
    }

    @Test
    fun `raises the target after an underrun, up to the limit`() {
        val controller = BufferController(RATE, burst = 240, initialTarget = 480, maxTarget = 700)
        assertTrue(controller.onUnderrun())
        assertEquals(600, controller.target)
        assertTrue(controller.onUnderrun())
        assertEquals(700, controller.target)
        assertTrue(!controller.onUnderrun())
    }
}

class MeasurementsTest {
    @Test
    fun `end to end latency adds capture, processing and output`() {
        // Frame 0 was captured at 100 ms. 4800 frames were read; frame 4800 left at 230 ms.
        val latency = LatencyMath.endToEndMs(
            captured = FrameTime(0, 100_000_000), presented = FrameTime(4800, 230_000_000),
            framesRead = 4800, framesWritten = 4800, algorithmDelay = 128, inputRate = RATE, outputRate = RATE,
        )
        // Recorded at 100 + 100 - 2.67 ms, played at 230 ms.
        assertEquals(32.67f, latency, 0.01f)
    }

    @Test
    fun `percentiles stay within one bucket of the truth`() {
        val stats = TimingStats()
        for (i in 1..1000) stats.add(i * 1000L)
        assertEquals(1000, stats.blocks)
        assertEquals(500.5f, stats.meanMicros, 0.1f)
        assertEquals(1000f, stats.maxMicros)
        assertTrue(stats.percentileMicros(0.5f) in 500f..600f, "median ${stats.percentileMicros(0.5f)}")
        assertTrue(stats.percentileMicros(0.99f) in 990f..1000f)
        stats.reset()
        assertEquals(0f, stats.percentileMicros(0.5f))
    }
}
