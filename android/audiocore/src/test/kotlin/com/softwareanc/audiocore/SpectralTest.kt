package com.softwareanc.audiocore

import com.softwareanc.audiocore.dsp.DecisionDirectedSnr
import com.softwareanc.audiocore.dsp.NoiseEstimator
import com.softwareanc.audiocore.dsp.RealFft
import com.softwareanc.audiocore.dsp.SpectralDenoiser
import com.softwareanc.audiocore.dsp.Stft
import com.softwareanc.audiocore.dsp.StftWindows
import com.softwareanc.audiocore.dsp.VoiceActivityDetector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RealFftTest {
    @Test
    fun `matches a direct Fourier sum`() {
        val n = 64
        val x = whiteNoise(1.0, n)
        val fft = RealFft(n)
        val re = FloatArray(fft.bins)
        val im = FloatArray(fft.bins)
        fft.forward(x, re, im)
        for (k in 0 until fft.bins) {
            var r = 0.0
            var i = 0.0
            for (t in 0 until n) {
                r += x[t] * cos(2 * PI * k * t / n)
                i -= x[t] * sin(2 * PI * k * t / n)
            }
            assertEquals(r, re[k].toDouble(), 1e-4, "real part of bin $k")
            assertEquals(i, im[k].toDouble(), 1e-4, "imaginary part of bin $k")
        }
    }

    @Test
    fun `round trip returns the input for every supported size`() {
        for (n in listOf(8, 256, 512, 1024, 2048)) {
            val x = whiteNoise(1.0, n, seed = n)
            val fft = RealFft(n)
            val re = FloatArray(fft.bins)
            val im = FloatArray(fft.bins)
            val y = FloatArray(n)
            fft.forward(x, re, im)
            fft.inverse(re, im, y)
            for (i in 0 until n) assertEquals(x[i], y[i], 2e-6f, "size $n, sample $i")
        }
    }

    @Test
    fun `rejects sizes that are not a power of two`() {
        assertFailsWith<IllegalArgumentException> { RealFft(480) }
        assertFailsWith<IllegalArgumentException> { RealFft(4) }
    }
}

class StftTest {
    private val layouts = mapOf(
        "symmetric 1024/256" to StftWindows.symmetric(1024, 256),
        "symmetric 512/128" to StftWindows.symmetric(512, 128),
        "symmetric 512/256" to StftWindows.symmetric(512, 256),
        "low delay 1024/128, span 256" to StftWindows.lowDelay(1024, 128, 256),
        "low delay 1024/128, span 512" to StftWindows.lowDelay(1024, 128, 512),
        "low delay 512/64, span 128" to StftWindows.lowDelay(512, 64, 128),
    )

    @Test
    fun `reconstructs the input exactly after the stated delay`() {
        val x = whiteNoise(0.5, 12_800)
        for ((name, windows) in layouts) {
            val stft = Stft(windows)
            val y = inBlocks(x, windows.hop) { a, b -> stft.process(a, b) { _, _ -> } }
            val delay = windows.latencySamples
            for (i in windows.fftSize until x.size - windows.fftSize) {
                assertEquals(x[i], y[i + delay], 1e-5f, "$name, sample $i")
            }
        }
    }

    @Test
    fun `low delay windows cut the delay but not the FFT size`() {
        assertEquals(768, layouts.getValue("symmetric 1024/256").latencySamples)
        assertEquals(128, layouts.getValue("low delay 1024/128, span 256").latencySamples)
    }
}

class NoiseEstimatorTest {
    private val fps = 375f

    private fun exponentialPower(mean: Double, random: kotlin.random.Random) =
        (-mean * kotlin.math.ln(1.0 - random.nextDouble())).toFloat()

    @Test
    fun `converges to stationary noise power`() {
        val random = kotlin.random.Random(3)
        val estimator = NoiseEstimator(256, fps)
        val power = FloatArray(256)
        repeat(1500) {
            for (k in power.indices) power[k] = exponentialPower(0.01, random)
            estimator.update(power)
        }
        val errorDb = 10 * log10(estimator.noise.average() / 0.01)
        assertTrue(abs(errorDb) < 1.0, "estimate is off by $errorDb dB")
    }

    @Test
    fun `follows a 15 dB rise in noise within two seconds`() {
        val random = kotlin.random.Random(4)
        val estimator = NoiseEstimator(256, fps)
        val power = FloatArray(256)
        fun run(mean: Double, frames: Int) = repeat(frames) {
            for (k in power.indices) power[k] = exponentialPower(mean, random)
            estimator.update(power)
        }
        run(0.001, 750)
        run(0.0316, 750)
        val errorDb = 10 * log10(estimator.noise.average() / 0.0316)
        assertTrue(abs(errorDb) < 2.0, "estimate is off by $errorDb dB after the step")
    }

    @Test
    fun `does not absorb a loud burst of speech into the noise estimate`() {
        val random = kotlin.random.Random(5)
        val estimator = NoiseEstimator(64, fps)
        val power = FloatArray(64)
        repeat(750) {
            for (k in power.indices) power[k] = exponentialPower(0.001, random)
            estimator.update(power)
        }
        val before = estimator.noise.average()
        repeat(75) {
            for (k in power.indices) power[k] = exponentialPower(1.0, random)
            estimator.update(power)
        }
        val riseDb = 10 * log10(estimator.noise.average() / before)
        assertTrue(riseDb < 6.0, "200 ms of speech 30 dB above the noise raised the estimate by $riseDb dB")
    }
}

class SpectralDenoiserTest {
    private fun denoiser(suppressionDb: Float) =
        SpectralDenoiser(RATE, StftWindows.lowDelay(1024, 128, 256)).apply { maxSuppressionDb = suppressionDb }

    @Test
    fun `zero suppression is a pure delay`() {
        val d = denoiser(0f)
        val x = syllables(0.3, 48_000)
        val y = inBlocks(x, d.hop) { a, b -> d.process(a, b) }
        assertTrue(siSdr(x, y, d.latencySamples, 4_800) > 80.0)
    }

    @Test
    fun `lowers steady noise by nearly the requested amount`() {
        val d = denoiser(18f)
        val x = whiteNoise(0.02, 4 * RATE)
        val y = inBlocks(x, d.hop) { a, b -> d.process(a, b) }
        val reduction = levelDb(x, 2 * RATE) - levelDb(y, 2 * RATE)
        assertTrue(reduction in 14.0..18.5, "reduced noise by $reduction dB, asked for 18 dB")
    }

    @Test
    fun `improves the signal to distortion ratio of a noisy voice-like signal`() {
        val d = denoiser(18f)
        val clean = syllables(0.2, 6 * RATE)
        val noise = whiteNoise(0.03, clean.size)
        val noisy = FloatArray(clean.size) { clean[it] + noise[it] }
        val y = inBlocks(noisy, d.hop) { a, b -> d.process(a, b) }
        val before = siSdr(clean, noisy, 0, RATE)
        val after = siSdr(clean, y, d.latencySamples, RATE)
        assertTrue(after > before + 6.0, "SI-SDR went from $before dB to $after dB")
    }

    @Test
    fun `stays finite and recovers after digital silence`() {
        val d = denoiser(24f)
        val x = FloatArray(RATE) + syllables(0.2, RATE) + FloatArray(RATE)
        val y = inBlocks(x, d.hop) { a, b -> d.process(a, b) }
        assertTrue(y.all { it.isFinite() })
        assertTrue(levelDb(y, RATE, 2 * RATE) > levelDb(x, RATE, 2 * RATE) - 3.0)
    }
}

class VoiceActivityDetectorTest {
    @Test
    fun `is quiet on noise and active on a voice-like signal`() {
        val d = SpectralDenoiser(RATE, StftWindows.lowDelay(1024, 128, 256))
        val noise = whiteNoise(0.01, 4 * RATE)
        var noiseActive = 0
        var frames = 0
        inBlocks(noise, d.hop) { a, b ->
            d.process(a, b)
            if (frames++ > 375 && d.voice.isActive) noiseActive++
        }
        assertTrue(noiseActive < 11, "false alarm in $noiseActive of ${frames - 375} noise frames")

        val voice = syllables(0.2, noise.size)
        val mix = FloatArray(noise.size) { noise[it] + voice[it] }
        var hits = 0
        var voiced = 0
        var t = 0
        inBlocks(mix, d.hop) { a, b ->
            d.process(a, b)
            val cycle = (t * d.hop.toDouble() / RATE) % 0.6
            if (cycle in 0.08..0.30) {
                voiced++
                if (d.voice.isActive) hits++
            }
            t++
        }
        assertTrue(hits > voiced * 0.95, "detected $hits of $voiced voiced frames")
    }

    @Test
    fun `probability resets`() {
        val v = VoiceActivityDetector(513, RATE, 1024, 375f)
        v.update(FloatArray(513) { 100f }, FloatArray(513) { 1f })
        assertTrue(v.probability > 0f)
        v.reset()
        assertEquals(0f, v.probability)
    }
}

class DecisionDirectedSnrTest {
    @Test
    fun `never falls below minus 25 dB`() {
        val snr = DecisionDirectedSnr(1, 375f)
        assertEquals(0.0031622776f, snr.prior(0, 0f, 1f))
    }
}
