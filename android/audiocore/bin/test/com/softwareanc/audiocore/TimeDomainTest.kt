package com.softwareanc.audiocore

import com.softwareanc.audiocore.dsp.AutomaticGainControl
import com.softwareanc.audiocore.dsp.Biquad
import com.softwareanc.audiocore.dsp.BiquadCoefficients
import com.softwareanc.audiocore.dsp.Compressor
import com.softwareanc.audiocore.dsp.GainRamp
import com.softwareanc.audiocore.dsp.Limiter
import com.softwareanc.audiocore.dsp.NoiseGate
import com.softwareanc.audiocore.dsp.peakLevel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val BLOCK = 128
private const val BLOCKS_PER_SECOND = RATE.toFloat() / BLOCK

private fun processed(input: FloatArray, process: (FloatArray, Int) -> Unit): FloatArray =
    inBlocks(input, BLOCK) { a, b ->
        a.copyInto(b)
        process(b, BLOCK)
    }

class BiquadTest {
    private fun measuredGainDb(coefficients: BiquadCoefficients, frequency: Double): Double {
        val x = sine(frequency, 0.5, RATE)
        val filter = Biquad(coefficients)
        val y = processed(x) { b, n -> filter.process(b, n) }
        return levelDb(y, RATE / 2) - levelDb(x, RATE / 2)
    }

    @Test
    fun `measured response matches the design`() {
        val designs = mapOf(
            "high-pass" to BiquadCoefficients.highPass(100f, BiquadCoefficients.BUTTERWORTH_Q, RATE),
            "low-pass" to BiquadCoefficients.lowPass(4000f, BiquadCoefficients.BUTTERWORTH_Q, RATE),
            "peaking" to BiquadCoefficients.peaking(3000f, 1f, 6f, RATE),
            "high shelf" to BiquadCoefficients.highShelf(6000f, 4f, RATE),
        )
        for ((name, design) in designs) {
            for (f in listOf(50.0, 100.0, 1000.0, 3000.0, 9000.0)) {
                assertEquals(design.responseDb(f.toFloat(), RATE).toDouble(), measuredGainDb(design, f), 0.2, "$name at $f Hz")
            }
        }
    }

    @Test
    fun `high-pass is 3 dB down at its corner`() {
        val design = BiquadCoefficients.highPass(100f, BiquadCoefficients.BUTTERWORTH_Q, RATE)
        assertEquals(-3.01f, design.responseDb(100f, RATE), 0.05f)
    }

    @Test
    fun `notch removes its frequency and leaves neighbours`() {
        val design = BiquadCoefficients.notch(150f, 30f, RATE)
        assertTrue(measuredGainDb(design, 150.0) < -40)
        assertTrue(measuredGainDb(design, 200.0) > -0.2)
    }

    @Test
    fun `changing coefficients does not click`() {
        val filter = Biquad(BiquadCoefficients.highPass(80f, 0.707f, RATE))
        val x = sine(300.0, 0.5, RATE)
        var block = 0
        val y = processed(x) { b, n ->
            if (block++ == 100) filter.set(BiquadCoefficients.highPass(200f, 0.707f, RATE))
            filter.process(b, n)
        }
        val largestStep = (RATE / 10 until RATE).maxOf { abs(y[it] - y[it - 1]) }
        assertTrue(largestStep < 0.03f, "largest sample step was $largestStep")
    }

    @Test
    fun `rejects frequencies above Nyquist`() {
        assertFailsWith<IllegalArgumentException> { BiquadCoefficients.lowPass(24_000f, 0.7f, RATE) }
    }
}

class DynamicsTest {
    @Test
    fun `limiter never exceeds its ceiling`() {
        val limiter = Limiter(RATE)
        val x = whiteNoise(4.0, RATE)
        val y = processed(x) { b, n -> limiter.process(b, n) }
        assertTrue(peakLevel(y, y.size) <= limiter.ceiling + 1e-6f)
    }

    @Test
    fun `limiter leaves normal levels untouched`() {
        val limiter = Limiter(RATE)
        val x = sine(1000.0, 0.5, RATE / 4)
        val y = processed(x) { b, n -> limiter.process(b, n) }
        for (i in 0 until x.size / BLOCK * BLOCK) assertEquals(x[i], y[i])
    }

    @Test
    fun `gate closes by its range and opens for voice`() {
        val gate = NoiseGate(BLOCKS_PER_SECOND).apply { thresholdDb = -50f; rangeDb = 12f }
        val x = whiteNoise(0.001, 2 * RATE)
        val closed = processed(x) { b, n -> gate.process(b, n, voiceActive = false) }
        assertEquals(-12.0, levelDb(closed, RATE, RATE * 3 / 2) - levelDb(x, RATE, RATE * 3 / 2), 0.5)
        val open = processed(x) { b, n -> gate.process(b, n, voiceActive = true) }
        assertEquals(0.0, levelDb(open, RATE, RATE * 3 / 2) - levelDb(x, RATE, RATE * 3 / 2), 0.1)
    }

    @Test
    fun `compressor follows its static curve`() {
        val compressor = Compressor(BLOCKS_PER_SECOND).apply { thresholdDb = -24f; ratio = 3f }
        val x = sine(1000.0, 0.5, RATE)
        val y = processed(x) { b, n -> compressor.process(b, n) }
        val input = levelDb(x, RATE / 2, RATE * 3 / 4)
        val expected = -24 + (input + 24) / 3
        assertEquals(expected, levelDb(y, RATE / 2, RATE * 3 / 4), 0.5)
    }

    @Test
    fun `gain control raises quiet speech but ignores pauses`() {
        val agc = AutomaticGainControl(BLOCKS_PER_SECOND).apply { enabled = true }
        val quiet = sine(300.0, 0.03, 4 * RATE)
        processed(quiet) { b, n -> agc.process(b, n, voiceActive = false) }
        assertEquals(0f, agc.currentGainDb)
        processed(quiet) { b, n -> agc.process(b, n, voiceActive = true) }
        assertEquals(11.5f, agc.currentGainDb, 0.6f)
    }

    @Test
    fun `gain ramp reaches the target without a jump`() {
        val ramp = GainRamp()
        val block = FloatArray(BLOCK) { 1f }
        ramp.apply(block, BLOCK, 0f)
        assertEquals(0f, block.last(), 1e-6f)
        assertTrue((1 until BLOCK).all { abs(block[it] - block[it - 1]) < 0.01f })
    }
}
