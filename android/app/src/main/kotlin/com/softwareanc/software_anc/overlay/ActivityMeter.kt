package com.softwareanc.software_anc.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.softwareanc.software_anc.R
import com.softwareanc.software_anc.audio.LiveStatus
import kotlin.math.max

/**
 * Shows measured sound as bars, one per group of frequency bands. The bright part of a bar is what
 * reaches the headphones, the part above it is what was removed. Redraws only when new data arrives.
 */
class ActivityMeter(context: Context, private val bars: Int) : View(context) {
    private val kept = FloatArray(bars)
    private val removed = FloatArray(bars)
    private val voice = context.getColor(R.color.voice_bright)
    private val noise = context.getColor(R.color.noise_bright)
    private val resting = 0x55FFFFFF
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var active = false

    fun show(live: LiveStatus?) {
        if (live == null && !active) return
        active = live != null
        for (bar in 0 until bars) {
            if (live == null) {
                kept[bar] = 0f
                removed[bar] = 0f
                continue
            }
            var output = 0f
            var input = 0f
            val first = bar * live.inputBands.size / bars
            val last = (bar + 1) * live.inputBands.size / bars
            for (band in first until last) {
                output = max(output, height(live.outputBands[band]))
                input = max(input, height(live.inputBands[band]))
            }
            kept[bar] = max(output, kept[bar] * FALL)
            removed[bar] = max(max(input, output), removed[bar] * FALL)
        }
        invalidate()
    }

    private fun height(db: Float) = ((db - FLOOR_DB) / (TOP_DB - FLOOR_DB)).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        val step = width.toFloat() / bars
        val stroke = step * 0.5f
        val middle = height / 2f
        val reach = middle - stroke / 2
        paint.strokeWidth = stroke
        for (bar in 0 until bars) {
            val x = step * (bar + 0.5f)
            if (active && removed[bar] > kept[bar] + 0.02f) {
                paint.color = noise
                paint.alpha = 150
                canvas.drawLine(x, middle - removed[bar] * reach, x, middle + removed[bar] * reach, paint)
            }
            paint.color = if (active) voice else resting
            canvas.drawLine(x, middle - kept[bar] * reach, x, middle + max(kept[bar] * reach, 0.01f), paint)
        }
    }

    private companion object {
        const val FLOOR_DB = -85f
        const val TOP_DB = -25f
        const val FALL = 0.72f
    }
}
