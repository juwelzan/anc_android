package com.softwareanc.audiocore

import com.softwareanc.audiocore.dsp.Biquad
import com.softwareanc.audiocore.dsp.BiquadCoefficients
import com.softwareanc.audiocore.dsp.HumFilter
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.audiocore.pipeline.VoicePipeline
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private fun VoicePipeline.run(input: FloatArray): FloatArray = inBlocks(input, block) { a, b -> process(a, b) }

class ProcessingConfigTest {
    @Test
    fun `every preset is valid and distinct`() {
        val presets = ProcessingMode.entries.map(ProcessingConfig::preset)
        assertEquals(presets.size, presets.map { it.copy(mode = ProcessingMode.CUSTOM) to it.mode }.toSet().size)
    }

    @Test
    fun `rejects values outside the range and values that are not numbers`() {
        assertFailsWith<IllegalArgumentException> { ProcessingConfig(strength = 1.01f) }
        assertFailsWith<IllegalArgumentException> { ProcessingConfig(outputGainDb = 60f) }
        assertFailsWith<IllegalArgumentException> { ProcessingConfig(highPassHz = 0f) }
        assertFailsWith<IllegalArgumentException> { ProcessingConfig(gateThresholdDb = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { ProcessingConfig(strength = Float.POSITIVE_INFINITY) }
    }
}

class VoicePipelineTest {
    @Test
    fun `works at every supported sample rate with a delay under 11 ms`() {
        for (rate in VoicePipeline.SUPPORTED_SAMPLE_RATES) {
            val pipeline = VoicePipeline(rate)
            val out = pipeline.run(syllables(0.2, 2 * rate, rate))
            assertTrue(out.all { it.isFinite() }, "$rate Hz")
            assertTrue(levelDb(out, rate) > -40, "$rate Hz is silent")
            val delayMs = 1000f * (pipeline.latencySamples + pipeline.block) / rate
            assertTrue(delayMs < 11f, "$rate Hz has a delay of $delayMs ms")
        }
    }

    @Test
    fun `reduces noise and keeps the voice in every mode`() {
        val noise = whiteNoise(0.01, 6 * RATE)
        val voice = syllables(0.2, noise.size)
        for (mode in ProcessingMode.entries) {
            val config = ProcessingConfig.preset(mode).copy(adaptive = false)
            val noiseOnly = VoicePipeline(RATE, config).run(noise)
            val drop = levelDb(noise, 3 * RATE) - levelDb(noiseOnly, 3 * RATE)
            assertTrue(drop > config.maxSuppressionDb * 0.7f - 4, "$mode reduced noise by only $drop dB")
            val mixed = VoicePipeline(RATE, config).run(FloatArray(noise.size) { noise[it] + voice[it] })
            val change = levelDb(mixed, 3 * RATE) - levelDb(voice, 3 * RATE)
            assertTrue(change in -4.0..6.0, "$mode changed the voice level by $change dB")
        }
    }

    @Test
    fun `bypass plays the original with the same delay`() {
        val pipeline = VoicePipeline(RATE).apply { bypass = true }
        val x = syllables(0.2, 2 * RATE)
        assertTrue(siSdr(x, pipeline.run(x), pipeline.latencySamples, RATE / 2) > 80.0)
    }

    @Test
    fun `muted output is silent while metering continues`() {
        val pipeline = VoicePipeline(RATE).apply { muted = true }
        val out = pipeline.run(whiteNoise(0.01, 2 * RATE))
        assertTrue(out.all { it == 0f }, "output is not silent")
        assertTrue(pipeline.noiseDb > -80f, "noise level reads ${pipeline.noiseDb} dB")
    }

    @Test
    fun `survives invalid and extreme input`() {
        val pipeline = VoicePipeline(RATE, ProcessingConfig.preset(ProcessingMode.STUDIO))
        val x = syllables(0.2, 3 * RATE)
        x[RATE] = Float.NaN
        x[RATE + 1] = Float.POSITIVE_INFINITY
        for (i in RATE + 100 until RATE + 400) x[i] = 50f
        val out = pipeline.run(x)
        assertTrue(out.all { it.isFinite() && abs(it) <= 0.892f })
        assertEquals(2L, pipeline.invalidSamples)
        assertTrue(levelDb(out, 2 * RATE) > -40, "did not recover after the disturbance")
    }

    @Test
    fun `changing settings while running does not click`() {
        val pipeline = VoicePipeline(RATE)
        val modes = ProcessingMode.entries
        var count = 0
        val out = inBlocks(sine(200.0, 0.2, 4 * RATE), pipeline.block) { a, b ->
            if (++count % 150 == 0) pipeline.config = ProcessingConfig.preset(modes[count / 150 % modes.size])
            if (count % 400 == 0) pipeline.bypass = !pipeline.bypass
            pipeline.process(a, b)
        }
        val largestStep = (RATE until out.size).maxOf { abs(out[it] - out[it - 1]) }
        assertTrue(largestStep < 0.05f, "largest sample step was $largestStep")
    }

    @Test
    fun `does not allocate while processing`() {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val pipeline = VoicePipeline(RATE, ProcessingConfig.preset(ProcessingMode.STUDIO))
        val signal = syllables(0.1, 4 * RATE)
        val a = FloatArray(pipeline.block)
        val b = FloatArray(pipeline.block)
        fun pass() {
            var i = 0
            while (i + a.size <= signal.size) {
                System.arraycopy(signal, i, a, 0, a.size)
                pipeline.process(a, b)
                i += a.size
            }
        }
        repeat(3) { pass() }
        val id = @Suppress("DEPRECATION") Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(id)
        pass()
        val bytes = threads.getThreadAllocatedBytes(id) - before
        val blocks = signal.size / a.size
        assertTrue(bytes < 256, "$bytes bytes allocated in $blocks blocks")
    }
}

class HumFilterTest {
    private fun hum(mains: Double, count: Int) = FloatArray(count) { i ->
        (1..8).sumOf { kotlin.math.sin(2 * Math.PI * mains * it * i / RATE) * 0.05 / it }.toFloat()
    }

    @Test
    fun `finds and removes 50 and 60 Hz hum`() {
        for (mains in listOf(50.0, 60.0)) {
            val filter = HumFilter(RATE).apply { prepare(128) }
            val x = hum(mains, 6 * RATE)
            val y = inBlocks(x, 128) { a, b -> a.copyInto(b); filter.process(b, 128) }
            assertEquals(mains.toFloat(), filter.mainsHz)
            val drop = levelDb(x, 4 * RATE) - levelDb(y, 4 * RATE)
            assertTrue(drop > 25, "$mains Hz hum was lowered by only $drop dB")
        }
    }

    @Test
    fun `ignores steady voices and noise`() {
        val steady = FloatArray(6 * RATE) { i -> (1..12).sumOf { kotlin.math.sin(2 * Math.PI * 100.0 * it * i / RATE) * 0.05 / it }.toFloat() }
        for ((name, x) in mapOf("steady 100 Hz tone" to steady, "syllables" to syllables(0.2, 6 * RATE), "noise" to whiteNoise(0.1, 6 * RATE))) {
            val filter = HumFilter(RATE).apply { prepare(128) }
            inBlocks(x, 128) { a, b ->
                a.copyInto(b)
                filter.process(b, 128)
                assertEquals(0f, filter.mainsHz, name)
            }
        }
    }
}

class HowlGuardTest {
    /** Closes the loop: what is played reaches the microphone again after [delay] samples. */
    private fun loop(gain: Float, delay: Int, resonance: Biquad?): Pair<VoicePipeline, FloatArray> {
        val pipeline = VoicePipeline(RATE, ProcessingConfig.preset(ProcessingMode.NATURAL).copy(outputGainDb = 6f))
        val played = FloatArray(12 * RATE + delay)
        val room = whiteNoise(0.002, 12 * RATE)
        val a = FloatArray(pipeline.block)
        val b = FloatArray(pipeline.block)
        var i = 0
        while (i + a.size <= room.size) {
            for (j in a.indices) a[j] = (room[i + j] + gain * played[i + j]).coerceIn(-1f, 1f)
            pipeline.process(a, b)
            resonance?.process(b, b.size)
            for (j in b.indices) played[min(i + j + delay, played.size - 1)] = b[j]
            i += a.size
        }
        return pipeline to played
    }

    @Test
    fun `stops feedback from a loudspeaker`() {
        val rooms = mapOf(
            "flat" to null,
            "resonant" to Biquad(BiquadCoefficients.peaking(2500f, 4f, 15f, RATE)),
        )
        for ((name, resonance) in rooms) {
            val gainDb = if (resonance == null) 12f else 0f
            val (pipeline, played) = loop(10f.pow(gainDb / 20f), delay = RATE / 8, resonance)
            val slices = played.size / 4800
            val loud = (0 until slices).count { levelDb(played, it * 4800, (it + 1) * 4800) > -20 }
            assertTrue(pipeline.howlDetections > 0, "$name: feedback was not detected")
            assertTrue(loud < slices / 2, "$name: loud for $loud of $slices slices, ${pipeline.howlDetections} detections")
        }
    }

    @Test
    fun `does not trigger on voice, noise or speech over hum`() {
        val voice = syllables(0.3, 8 * RATE)
        val hum = FloatArray(voice.size) { i -> (1..8).sumOf { kotlin.math.sin(2 * Math.PI * 60 * it * i / RATE) * 0.02 }.toFloat() }
        val both = FloatArray(voice.size) { voice[it] + hum[it] }
        for (x in listOf(voice, whiteNoise(0.5, 8 * RATE), hum, both)) {
            val pipeline = VoicePipeline(RATE)
            pipeline.run(x)
            assertEquals(0, pipeline.howlDetections)
        }
    }
}
