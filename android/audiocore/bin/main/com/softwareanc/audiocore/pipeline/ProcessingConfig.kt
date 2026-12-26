package com.softwareanc.audiocore.pipeline

/** Ready-made processing setups. Each one is a complete [ProcessingConfig]. */
public enum class ProcessingMode { NATURAL, BALANCED, STRONG, STUDIO, CUSTOM }

/**
 * Everything the user can change about the sound. Immutable: the pipeline swaps in a whole new
 * object between two audio blocks, so a session never sees half of a change.
 *
 * Construction fails for values outside the ranges, which are the same ones the settings screen
 * shows.
 */
public data class ProcessingConfig(
    val mode: ProcessingMode = ProcessingMode.BALANCED,
    /** Noise reduction strength, 0 (off) to 1. */
    val strength: Float = 0.65f,
    /** Voice clarity: equaliser and gentle compression, 0 (off) to 1. */
    val voiceEnhancement: Float = 0.25f,
    val highPassHz: Float = 80f,
    val gateEnabled: Boolean = false,
    val gateThresholdDb: Float = -60f,
    /** Keeps speech at an even loudness. */
    val autoLevel: Boolean = false,
    val outputGainDb: Float = 0f,
    /** Lets the environment analysis adjust strength and high-pass filter. */
    val adaptive: Boolean = true,
) {
    init {
        requireIn("strength", strength, STRENGTH)
        requireIn("voiceEnhancement", voiceEnhancement, VOICE_ENHANCEMENT)
        requireIn("highPassHz", highPassHz, HIGH_PASS_HZ)
        requireIn("gateThresholdDb", gateThresholdDb, GATE_THRESHOLD_DB)
        requireIn("outputGainDb", outputGainDb, OUTPUT_GAIN_DB)
    }

    /** Largest attenuation of noise, in dB. */
    public val maxSuppressionDb: Float get() = strength * FULL_SUPPRESSION_DB

    public companion object {
        public const val FULL_SUPPRESSION_DB: Float = 26f
        public val STRENGTH: ClosedFloatingPointRange<Float> = 0f..1f
        public val VOICE_ENHANCEMENT: ClosedFloatingPointRange<Float> = 0f..1f
        public val HIGH_PASS_HZ: ClosedFloatingPointRange<Float> = 40f..300f
        public val GATE_THRESHOLD_DB: ClosedFloatingPointRange<Float> = -80f..-30f
        public val OUTPUT_GAIN_DB: ClosedFloatingPointRange<Float> = -20f..20f

        public fun preset(mode: ProcessingMode): ProcessingConfig = when (mode) {
            ProcessingMode.NATURAL -> ProcessingConfig(mode, strength = 0.4f, voiceEnhancement = 0f, highPassHz = 70f)
            ProcessingMode.BALANCED -> ProcessingConfig(mode)
            ProcessingMode.STRONG -> ProcessingConfig(mode, strength = 0.95f, highPassHz = 100f, gateEnabled = true)
            ProcessingMode.STUDIO -> ProcessingConfig(mode, voiceEnhancement = 0.5f, highPassHz = 90f, autoLevel = true)
            ProcessingMode.CUSTOM -> ProcessingConfig(mode)
        }

        private fun requireIn(name: String, value: Float, range: ClosedFloatingPointRange<Float>) {
            require(value.isFinite() && value in range) { "$name must be from ${range.start} to ${range.endInclusive}, was $value" }
        }
    }
}
