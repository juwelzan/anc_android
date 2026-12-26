package com.softwareanc.audiocore.bench

import com.softwareanc.audiocore.dsp.DenoiserTuning
import com.softwareanc.audiocore.dsp.GainRule
import com.softwareanc.audiocore.dsp.LogMmseGain
import com.softwareanc.audiocore.dsp.SpectralDenoiser
import com.softwareanc.audiocore.dsp.StftWindows
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.audiocore.pipeline.VoicePipeline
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

/** The complete chain as shipped. */
private fun modes(): List<Variant> {
    fun variant(name: String, config: ProcessingConfig) = Variant(name) {
        val p = VoicePipeline(RATE, config)
        BlockProcessor(p.block, p.latencySamples, p::process)
    }
    return ProcessingMode.entries.filter { it != ProcessingMode.CUSTOM }.map { variant("mode ${it.name.lowercase()}", ProcessingConfig.preset(it)) } +
        variant("mode balanced, not adaptive", ProcessingConfig(adaptive = false)) +
        variant("mode balanced, no voice clarity", ProcessingConfig(voiceEnhancement = 0f))
}

private val suites = mapOf("modes" to ::modes, "stages" to ::stageComparison, "tuning" to ::tuningSweep)

/** Prints which environment the analyzer named for each noise type, and the features behind it. */
private fun reportEnvironments(folder: File) {
    val files = folder.listFiles { f -> f.extension == "wav" }!!.sorted()
    println("%-14s %-34s %6s %6s %6s %6s %6s %6s".format("condition", "share of time named", "noise", "low", "var", "lowvar", "sparse", "conf"))
    for ((condition, group) in files.groupBy { it.name.substringBeforeLast("_") }) {
        val named = sortedMapOf<String, Int>()
        val features = DoubleArray(6)
        var count = 0
        for (file in group) {
            val probe = EnvironmentProbe()
            probe.run(WavFile.read(file).samples) { environment, values ->
                named.merge(environment.name.lowercase(), 1, Int::plus)
                for (i in values.indices) features[i] += values[i].toDouble()
                count++
            }
        }
        val shares = named.entries.sortedByDescending { it.value }.take(3).joinToString(" ") { "${it.key} ${100 * it.value / count}%" }
        println("%-14s %-34s ".format(condition, shares) + features.joinToString(" ") { "%6.2f".format(it / count) })
    }
}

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
    if (args[2] == "modes") reportEnvironments(File(args[0], "noisy"))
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
