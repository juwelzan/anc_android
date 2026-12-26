package com.softwareanc.audiocore.bench

import com.softwareanc.audiocore.dsp.Environment
import com.softwareanc.audiocore.dsp.EnvironmentAnalyzer
import com.softwareanc.audiocore.dsp.HumFilter
import com.softwareanc.audiocore.dsp.SpectralDenoiser
import com.softwareanc.audiocore.dsp.StftWindows

/** Runs the environment analysis alone, with access to its features. */
public class EnvironmentProbe {
    private val windows = StftWindows.lowDelay(1024, 128, 256)
    private val denoiser = SpectralDenoiser(RATE, windows).apply { maxSuppressionDb = 17f }
    private val hum = HumFilter(RATE).apply { prepare(windows.hop) }
    private val analyzer = EnvironmentAnalyzer(RATE, 1024, 2f / (windows.analysis.sumOf { it.toDouble() * it }.toFloat() * 1024), RATE.toFloat() / windows.hop)

    /** Calls [report] ten times a second, starting after four seconds. */
    public fun run(samples: FloatArray, report: (Environment, FloatArray) -> Unit) {
        val a = FloatArray(windows.hop)
        var i = 0
        while (i + a.size <= samples.size) {
            samples.copyInto(a, 0, i, i + a.size)
            hum.process(a, a.size)
            denoiser.process(a, a)
            analyzer.update(denoiser.power, denoiser.estimator.noise, denoiser.voice.isActive, hum.mainsHz > 0f)
            i += a.size
            if (i > 4 * RATE && i / a.size % 37 == 0) {
                val features = floatArrayOf(analyzer.noiseDb, analyzer.lowShare, analyzer.variationDb, analyzer.lowVariationDb, analyzer.sparsity, analyzer.confidence)
                report(analyzer.environment, features)
            }
        }
    }

    private companion object {
        const val RATE = 48_000
    }
}
