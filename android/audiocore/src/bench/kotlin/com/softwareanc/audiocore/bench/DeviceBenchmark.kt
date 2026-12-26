package com.softwareanc.audiocore.bench

import com.softwareanc.audiocore.engine.TimingStats
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.audiocore.pipeline.VoicePipeline
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Measures the time to process one block, second by second, to show how long the runtime needs to
 * compile the code. Runs on a phone without installing anything, see tools/benchmark/device_dsp.sh.
 */
public fun main() {
    val rate = 48_000
    val random = Random(1)
    val signal = FloatArray(rate * 2) { (0.1 * sin(2 * PI * 180 * it / rate) * (it / 9000 % 2) + 0.02 * random.nextDouble(-1.0, 1.0)).toFloat() }
    for (mode in listOf(ProcessingMode.BALANCED, ProcessingMode.STRONG)) {
        val pipeline = VoicePipeline(rate, ProcessingConfig.preset(mode))
        val input = FloatArray(pipeline.block)
        val output = FloatArray(pipeline.block)
        val available = 1e6f * pipeline.block / rate
        val stats = TimingStats()
        var position = 0
        repeat(12) { second ->
            stats.reset()
            repeat(rate / pipeline.block) {
                signal.copyInto(input, 0, position, position + input.size)
                position = (position + input.size) % (signal.size - input.size)
                val start = System.nanoTime()
                pipeline.process(input, output)
                stats.add(System.nanoTime() - start)
            }
            if (second < 4 || second == 11) println(
                "$mode second $second: mean ${stats.meanMicros.toInt()} us, 99 % under ${stats.percentileMicros(0.99f).toInt()} us, " +
                    "longest ${stats.maxMicros.toInt()} us of $available us",
            )
        }
    }
}
