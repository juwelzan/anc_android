package com.softwareanc.audiocore.bench

import com.softwareanc.audiocore.dsp.DecisionDirectedSnr
import com.softwareanc.audiocore.dsp.DenoiserTuning
import com.softwareanc.audiocore.dsp.GainRule
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Power spectral subtraction with over-subtraction (Berouti et al., 1979). */
public class SpectralSubtraction(private val bins: Int, private val oversubtraction: Float = 2f) : GainRule {
    override fun compute(power: FloatArray, noise: FloatArray, speechPresence: FloatArray, floor: Float, gain: FloatArray) {
        for (k in 0 until bins) {
            gain[k] = max(sqrt(max(1f - oversubtraction * noise[k] / max(power[k], 1e-20f), 0f)), floor)
        }
    }

    override fun reset() {}
}

/** Wiener filter driven by a decision-directed a priori SNR. */
public class WienerGain(private val bins: Int, framesPerSecond: Float, tuning: DenoiserTuning) : GainRule {
    private val snr = DecisionDirectedSnr(bins, framesPerSecond, tuning)

    override fun compute(power: FloatArray, noise: FloatArray, speechPresence: FloatArray, floor: Float, gain: FloatArray) {
        for (k in 0 until bins) {
            val prior = snr.prior(k, min(power[k] / noise[k], 1e4f), noise[k])
            val g = prior / (1f + prior)
            snr.commit(k, g, power[k])
            gain[k] = max(g, floor)
        }
    }

    override fun reset() {
        snr.reset()
    }
}
