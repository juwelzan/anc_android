package com.softwareanc.audiocore.dsp

/**
 * Constants of the noise reduction algorithm. The defaults were chosen by the benchmark in
 * `tools/benchmark`; see docs/DSP_ALGORITHMS.md for the numbers.
 *
 * @property snrTime memory of the a priori SNR estimate, in seconds.
 * @property minPriorDb lowest a priori SNR considered.
 * @property presencePriorDb SNR that speech is assumed to have when judging whether it is present.
 * @property noiseTime memory of the noise estimate, in seconds.
 * @property presenceSpread bins on each side averaged before judging speech presence.
 * @property speechReliefDb how much the suppression limit is relaxed while a voice is active.
 */
public data class DenoiserTuning(
    val snrTime: Float = 0.2f,
    val minPriorDb: Float = -25f,
    val presencePriorDb: Float = 15f,
    val noiseTime: Float = 0.072f,
    val presenceSpread: Int = 0,
    val speechReliefDb: Float = 0f,
)
