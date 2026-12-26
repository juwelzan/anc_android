package com.softwareanc.audiocore.bench

import com.softwareanc.audiocore.dsp.DenoiserTuning
import com.softwareanc.audiocore.dsp.GainRule
import com.softwareanc.audiocore.dsp.LogMmseGain
import com.softwareanc.audiocore.dsp.SpectralDenoiser
import com.softwareanc.audiocore.dsp.StftWindows
import java.io.File

/** One processing setup to compare. [create] returns a fresh processor for every file. */
public class Variant(public val name: String, public val create: () -> BlockProcessor)

public class BlockProcessor(
    public val block: Int,
    public val latencySamples: Int,
    public val process: (input: FloatArray, output: FloatArray) -> Unit,
)

private const val RATE = 48_000

private fun denoiser(
    windows: StftWindows,
    suppressionDb: Float = 18f,
    tuning: DenoiserTuning = DenoiserTuning(),
    rule: (Int, Float, DenoiserTuning) -> GainRule = ::LogMmseGain,
): BlockProcessor {
    val d = SpectralDenoiser(RATE, windows, tuning, rule).apply { maxSuppressionDb = suppressionDb }
    return BlockProcessor(d.hop, d.latencySamples, d::process)
}

private fun stageComparison(): List<Variant> {
    val reference = { StftWindows.lowDelay(1024, 128, 256) }
    return listOf(
        Variant("rule: spectral subtraction") { denoiser(reference(), rule = { bins, _, _ -> SpectralSubtraction(bins) }) },
        Variant("rule: Wiener") { denoiser(reference(), rule = ::WienerGain) },
        Variant("rule: log-MMSE") { denoiser(reference()) },
        Variant("window: symmetric 512, 10.7 ms") { denoiser(StftWindows.symmetric(512, 128)) },
        Variant("window: symmetric 1024, 21.3 ms") { denoiser(StftWindows.symmetric(1024, 256)) },
        Variant("window: symmetric 2048, 42.7 ms") { denoiser(StftWindows.symmetric(2048, 512)) },
        Variant("window: low delay 1024, 5.3 ms") { denoiser(StftWindows.lowDelay(1024, 128, 256)) },
        Variant("window: low delay 1024, 10.7 ms") { denoiser(StftWindows.lowDelay(1024, 128, 512)) },
        Variant("window: low delay 2048, 10.7 ms") { denoiser(StftWindows.lowDelay(2048, 256, 512)) },
    )
}

/** Varies one constant at a time around the defaults. */
private fun tuningSweep(): List<Variant> {
    val base = DenoiserTuning()
    val tunings = mapOf(
        "base" to base,
        "snrTime 0.05" to base.copy(snrTime = 0.05f),
        "snrTime 0.1" to base.copy(snrTime = 0.1f),
        "snrTime 0.4" to base.copy(snrTime = 0.4f),
        "minPrior -15" to base.copy(minPriorDb = -15f),
        "presencePrior 10" to base.copy(presencePriorDb = 10f),
        "presencePrior 20" to base.copy(presencePriorDb = 20f),
        "noiseTime 0.15" to base.copy(noiseTime = 0.15f),
        "noiseTime 0.4" to base.copy(noiseTime = 0.4f),
        "presenceSpread 1" to base.copy(presenceSpread = 1),
        "presenceSpread 3" to base.copy(presenceSpread = 3),
        "speechRelief 6" to base.copy(speechReliefDb = 6f),
    )
    return tunings.map { (name, tuning) ->
        Variant(name) { denoiser(StftWindows.lowDelay(1024, 128, 256), tuning = tuning) }
    }
}

/** Combines the best constants, then compares windows again with those. */
private fun combinations(): List<Variant> {
    val a = DenoiserTuning(snrTime = 0.05f, presencePriorDb = 10f, noiseTime = 0.4f)
    val fast = { StftWindows.lowDelay(1024, 128, 256) }
    return listOf(
        Variant("A") { denoiser(fast(), tuning = a) },
        Variant("A prior 7") { denoiser(fast(), tuning = a.copy(presencePriorDb = 7f)) },
        Variant("A noise 0.25") { denoiser(fast(), tuning = a.copy(noiseTime = 0.25f)) },
        Variant("A snr 0.03 prior 8") { denoiser(fast(), tuning = a.copy(snrTime = 0.03f, presencePriorDb = 8f)) },
        Variant("A relief 4") { denoiser(fast(), tuning = a.copy(speechReliefDb = 4f)) },
        Variant("A window 2048, 5.3 ms") { denoiser(StftWindows.lowDelay(2048, 128, 256), tuning = a) },
        Variant("A window 2048, 10.7 ms") { denoiser(StftWindows.lowDelay(2048, 128, 512), tuning = a) },
        Variant("A window 1024, 10.7 ms") { denoiser(StftWindows.lowDelay(1024, 128, 512), tuning = a) },
    )
}

private val suites = mapOf("stages" to ::stageComparison, "tuning" to ::tuningSweep, "combinations" to ::combinations)

/** Renders one file and removes the known delay, so the scorer can compare sample by sample. */
public fun render(input: FloatArray, processor: BlockProcessor): FloatArray {
    val block = processor.block
    val blocks = (input.size + processor.latencySamples + block - 1) / block
    val padded = input.copyOf(blocks * block)
    val output = FloatArray(padded.size)
    val a = FloatArray(block)
    val b = FloatArray(block)
    for (i in 0 until blocks) {
        padded.copyInto(a, 0, i * block, (i + 1) * block)
        processor.process(a, b)
        b.copyInto(output, i * block)
    }
    return output.copyOfRange(processor.latencySamples, processor.latencySamples + input.size)
}

public fun main(args: Array<String>) {
    require(args.size == 3 && args[2] in suites) { "Usage: <corpus folder> <output folder> <${suites.keys.joinToString("|")}>" }
    val inputs = File(args[0], "noisy").listFiles { f -> f.extension == "wav" }!!.sorted()
    val outputRoot = File(args[1])
    val variants = suites.getValue(args[2])()
    variants.parallelStream().forEach { variant ->
        val folder = File(outputRoot, variant.name.replace("/", "-")).apply { mkdirs() }
        val start = System.nanoTime()
        var samples = 0L
        for (file in inputs) {
            val wav = WavFile.read(file)
            samples += wav.samples.size
            WavFile(wav.sampleRate, render(wav.samples, variant.create())).write(File(folder, file.name))
        }
        val speed = samples.toDouble() / RATE / ((System.nanoTime() - start) / 1e9)
        println("%-36s %6.0f x real time".format(variant.name, speed))
    }
}
