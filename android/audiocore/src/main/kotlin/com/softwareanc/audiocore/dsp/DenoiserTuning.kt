package com.softwareanc.audiocore.dsp

/**
 * Constants of the noise reduction algorithm. The defaults were chosen with the benchmark in
 * `tools/benchmark`; docs/DSP_ALGORITHMS.md lists the numbers, including options that were tried
 * and dropped.
 *
 * @property snrTime memory of the a priori SNR estimate, in seconds. Shorter follows speech onsets
 *   better, longer hides musical noise.
 * @property presencePriorDb SNR that speech is assumed to have when judging whether it is present.
 * @property noiseTime memory of the noise estimate, in seconds.
 * @property pauseGainTime smoothing of the gains over time while no voice is present, in seconds.
 *   Removes musical noise in pauses without touching speech.
 * @property noisePriorDb like [presencePriorDb], but used to keep speech out of the noise estimate.
 *   The unbiased value is 15 dB; 10 dB underestimates noise by about 1 dB and keeps more speech.
 * @property minimumSmoothing smoothing ahead of the minimum tracker, in seconds. It must be short
 *   enough for the level to fall to the noise floor between two words.
 * @property minimumWindow time after which power that never dropped counts as noise, in seconds.
 * @property minOverMinimum lowest ratio of the noise estimate to the recent minimum, as a power
 *   ratio. It makes up for part of the 9 dB described below, which speeds up reaction to new noise.
 * @property maxOverMinimum highest ratio of the noise estimate to the recent minimum, as a power
 *   ratio. In steady noise the minimum lies about 9 dB below the mean, so this must exceed 8.
 */
public data class DenoiserTuning(
    val snrTime: Float = 0.05f,
    val presencePriorDb: Float = 8f,
    val noiseTime: Float = 0.4f,
    val pauseGainTime: Float = 0.06f,
    val noisePriorDb: Float = 10f,
    val minimumSmoothing: Float = 0.01f,
    val minimumWindow: Float = 1.5f,
    val minOverMinimum: Float = 4f,
    val maxOverMinimum: Float = 16f,
)
