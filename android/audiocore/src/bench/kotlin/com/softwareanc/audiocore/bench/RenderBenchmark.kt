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
        "default" to base,
        "snrTime 0.02" to base.copy(snrTime = 0.02f),
        "presencePrior 5" to base.copy(presencePriorDb = 5f),
        "presencePrior 12" to base.copy(presencePriorDb = 12f),
        "noiseTime 0.1" to base.copy(noiseTime = 0.1f),
        "pauseGainTime 0" to base.copy(pauseGainTime = 0f),
        "noisePrior 15" to base.copy(noisePriorDb = 15f),
        "minimum tracker off" to base.copy(minimumWindow = 1000f),
        "maxOverMinimum 10" to base.copy(maxOverMinimum = 10f),
        "maxOverMinimum 32" to base.copy(maxOverMinimum = 32f),
        "maxOverMinimum off" to base.copy(maxOverMinimum = 1e9f),
        "minimum smoothing 0.1" to base.copy(minimumSmoothing = 0.1f),
    )
    return tunings.map { (name, tuning) ->
        Variant(name) { denoiser(StftWindows.lowDelay(1024, 128, 256), tuning = tuning) }
    }
}

private fun bounds(): List<Variant> = listOf(1f, 2f, 4f, 6f).map { ratio ->
    Variant("minOverMinimum $ratio") {
        denoiser(StftWindows.lowDelay(1024, 128, 256), tuning = DenoiserTuning(minOverMinimum = ratio))
    }
}

private val suites = mapOf("bounds" to ::bounds, "stages" to ::stageComparison, "tuning" to ::tuningSweep)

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
