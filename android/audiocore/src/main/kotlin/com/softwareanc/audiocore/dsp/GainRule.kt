package com.softwareanc.audiocore.dsp

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Turns a noisy power spectrum and a noise estimate into one suppression gain per bin. */
public interface GainRule {
    /**
     * @param power noisy power per bin.
     * @param noise estimated noise power per bin.
     * @param speechPresence probability of speech per bin, 0 to 1.
     * @param floor lowest gain allowed, as a linear amplitude.
     * @param gain receives the amplitude gain per bin, from [floor] to 1.
     */
    public fun compute(
        power: FloatArray,
        noise: FloatArray,
        speechPresence: FloatArray,
        floor: Float,
        gain: FloatArray,
    )

    public fun reset()
}

/**
 * A priori SNR estimate using the decision-directed approach of Ephraim and Malah (1984). Its
 * smoothing is what keeps residual noise from breaking up into "musical" tones.
 */
public class DecisionDirectedSnr(bins: Int, framesPerSecond: Float, tuning: DenoiserTuning = DenoiserTuning()) {
    private val smoothing = smoothingCoefficient(tuning.snrTime, framesPerSecond)

    /** Clean speech power estimated for the previous frame. */
    private val previousSpeech = FloatArray(bins)

    public fun prior(k: Int, posterior: Float, noise: Float): Float =
        max(smoothing * (previousSpeech[k] / noise) + (1f - smoothing) * max(posterior - 1f, 0f), MIN_PRIOR)

    public fun commit(k: Int, gain: Float, power: Float) {
        previousSpeech[k] = gain * gain * power
    }

    public fun reset() {
        previousSpeech.fill(0f)
    }

    private companion object {
        /** -25 dB. A limit of -15 dB made no measurable difference. */
        const val MIN_PRIOR = 0.0031622776f
    }
}

/**
 * Log-spectral amplitude estimator (Ephraim and Malah, 1985) weighted by speech presence
 * (Cohen, 2002). Where speech is unlikely the gain moves smoothly to the floor, which leaves an
 * even, natural-sounding noise residue.
 */
public class LogMmseGain(
    private val bins: Int,
    framesPerSecond: Float,
    tuning: DenoiserTuning = DenoiserTuning(),
) : GainRule {
    private val snr = DecisionDirectedSnr(bins, framesPerSecond, tuning)

    override fun compute(
        power: FloatArray,
        noise: FloatArray,
        speechPresence: FloatArray,
        floor: Float,
        gain: FloatArray,
    ) {
        val logFloor = naturalLog(floor)
        for (k in 0 until bins) {
            val posterior = min(power[k] / noise[k], MAX_POSTERIOR)
            val prior = snr.prior(k, posterior, noise[k])
            val wiener = prior / (1f + prior)
            val logGain = min(naturalLog(wiener) + HalfExpIntegral.at(posterior * wiener), 0f)
            snr.commit(k, exp(logGain), power[k])
            val presence = speechPresence[k]
            gain[k] = max(exp(presence * logGain + (1f - presence) * logFloor), floor)
        }
    }

    override fun reset() {
        snr.reset()
    }

    private companion object {
        const val MAX_POSTERIOR = 1e4f
    }
}

/** Lookup table for half the exponential integral, 0.5 * E1(v), over a logarithmic grid. */
internal object HalfExpIntegral {
    private const val MIN_V = 1e-5f
    private const val MAX_V = 20f
    private const val STEPS = 1024
    private val logMin = naturalLog(MIN_V)
    private val scale = STEPS / (naturalLog(MAX_V) - logMin)
    private val table = FloatArray(STEPS + 2) {
        (0.5 * expIntegral(exp((logMin + it / scale).toDouble()))).toFloat()
    }

    fun at(v: Float): Float {
        if (v >= MAX_V) return 0f
        val position = (naturalLog(max(v, MIN_V)) - logMin) * scale
        val index = position.toInt()
        val fraction = position - index
        return table[index] + (table[index + 1] - table[index]) * fraction
    }

    /** E1(x) by series for small x and by continued fraction otherwise. */
    fun expIntegral(x: Double): Double {
        if (x < 1.0) {
            var sum = -0.5772156649015329 - kotlin.math.ln(x)
            var term = 1.0
            for (n in 1..40) {
                term *= -x / n
                sum -= term / n
            }
            return sum
        }
        var fraction = 0.0
        for (n in 60 downTo 1) fraction = n / (1.0 + n / (x + fraction))
        return exp(-x) / (x + fraction)
    }
}

/** Amplitude for a floor expressed in dB of attenuation, for example 12 dB gives 0.25. */
public fun suppressionFloor(maxSuppressionDb: Float): Float = 10f.pow(-maxSuppressionDb / 20f)
