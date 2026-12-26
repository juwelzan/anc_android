package com.softwareanc.software_anc.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.softwareanc.audiocore.engine.DeviceKind
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.engine.SmartSettings
import com.softwareanc.audiocore.engine.SmartState
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.software_anc.R
import com.softwareanc.software_anc.audio.LiveStatus
import com.softwareanc.software_anc.service.StatusText
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the user can do in the floating control. */
interface CapsuleActions {
    fun toggleExpanded()
    fun collapse()
    fun startOrPause()
    fun stop()
    fun openApp()
    fun hide()
    fun disable()
    fun setMode(mode: ProcessingMode)
    fun setStrength(strength: Float)
    fun dragBy(dx: Float, dy: Float)
    fun dragEnded()
}

/**
 * The floating control: a small pill that grows into a panel. Only draws and reports touches; see
 * [CapsuleController] for when and where it appears.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class CapsuleView(context: Context, private val actions: CapsuleActions) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    private val surface = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF101616.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2EFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val shape = RectF()
    private val clip = Path()

    // Where the pill sits inside the window while the panel opens or closes.
    private val pill = RectF()
    private var openness = 0f
    private var animator: ValueAnimator? = null

    private val pillIcon = icon(R.drawable.ic_wired, 18)
    private val pillText = text(14f, Color.WHITE, medium = true).apply {
        maxWidth = dp(150)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val pillMeter = ActivityMeter(context, 7)
    private val compact = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(16), 0)
        addView(icon(R.drawable.ic_status, 20).apply { imageTintList = ColorStateList.valueOf(context.getColor(R.color.voice_bright)) })
        addView(pillIcon, spaced(dp(18), dp(18), left = 8))
        addView(pillText, spaced(left = 8))
        addView(pillMeter, spaced(dp(38), dp(22), left = 10))
        contentDescription = context.getString(R.string.action_expand)
    }

    private val title = text(17f, Color.WHITE, medium = true).apply { oneLine() }
    private val detail = text(13f, MUTED).apply { oneLine() }
    private val meter = ActivityMeter(context, 32)
    private val meterText = text(13f, MUTED)
    private val input = text(13f, Color.WHITE).apply { oneLine() }
    private val output = text(13f, Color.WHITE).apply { oneLine() }
    private val strengthText = text(13f, Color.WHITE, medium = true)
    private val strength = SeekBar(context).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(context.getColor(R.color.voice_bright))
        thumbTintList = progressTintList
        progressBackgroundTintList = ColorStateList.valueOf(0x66FFFFFF)
        contentDescription = context.getString(R.string.capsule_strength)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                strengthText.text = context.getString(R.string.capsule_percent, value)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = actions.setStrength(bar.progress / 100f)
        })
    }
    private val modes = listOf(ProcessingMode.NATURAL, ProcessingMode.BALANCED, ProcessingMode.STRONG, ProcessingMode.STUDIO)
        .associateWith { mode ->
            text(12.5f, Color.WHITE).apply {
                text = context.getString(StatusText.modeName(mode)).substringBefore(' ')
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setOnClickListener { actions.setMode(mode) }
            }
        }
    private val primary = button(R.string.action_start, filled = true) { actions.startOrPause() }
    private val stop = button(R.string.action_stop, filled = false) { actions.stop() }

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(8))
        visibility = View.INVISIBLE
        addView(row {
            addView(column(title, detail), weighted())
            addView(icon(R.drawable.ic_close, 20).apply {
                setPadding(dp(12), dp(12), dp(4), dp(12))
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(44))
                contentDescription = context.getString(R.string.action_collapse)
                setOnClickListener { actions.collapse() }
            })
        })
        addView(meter, spaced(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), top = 6))
        addView(meterText, spaced(top = 4))
        addView(row {
            addView(column(text(12f, MUTED).apply { setText(R.string.capsule_microphone) }, input), weighted())
            addView(column(text(12f, MUTED).apply { setText(R.string.capsule_output) }, output), weighted())
        }, spaced(ViewGroup.LayoutParams.MATCH_PARENT, top = 12))
        addView(row { modes.values.forEach { addView(it, weighted().apply { setMargins(dp(2), 0, dp(2), 0) }) } },
            spaced(ViewGroup.LayoutParams.MATCH_PARENT, top = 14))
        addView(row {
            addView(text(13f, MUTED).apply { setText(R.string.capsule_strength) }, weighted())
            addView(strengthText)
        }, spaced(ViewGroup.LayoutParams.MATCH_PARENT, top = 12))
        addView(strength, spaced(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))
        addView(row {
            addView(primary, weighted().apply { marginEnd = dp(8) })
            addView(stop, weighted())
        }, spaced(ViewGroup.LayoutParams.MATCH_PARENT, top = 6))
        addView(row {
            addView(link(R.string.action_open_app) { actions.openApp() }, weighted())
            addView(link(R.string.action_hide) { actions.hide() }, weighted())
            addView(link(R.string.action_disable_capsule) { actions.disable() }, weighted(1.6f))
        }, spaced(ViewGroup.LayoutParams.MATCH_PARENT, top = 4))
    }

    init {
        setWillNotDraw(false)
        addView(panel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(compact, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(PILL_HEIGHT)))
        val drag = DragOrTap()
        compact.setOnTouchListener(drag)
        // The free area of the panel moves the window as well.
        panel.setOnTouchListener(drag)
    }

    val pillWidth: Int
        get() {
            compact.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.makeMeasureSpec(dp(PILL_HEIGHT), MeasureSpec.EXACTLY))
            return compact.measuredWidth
        }
    val pillHeight: Int = dp(PILL_HEIGHT)

    fun panelHeight(width: Int): Int {
        panel.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
        return panel.measuredHeight
    }

    // --- Content ------------------------------------------------------------------------------

    fun show(state: SmartState, settings: SmartSettings) {
        val text = StatusText.of(context, state, settings)
        val device = state.device ?: state.connected.lastOrNull()
        pillIcon.setImageResource(
            when (device?.kind) {
                DeviceKind.BLUETOOTH -> R.drawable.ic_bluetooth
                DeviceKind.USB -> R.drawable.ic_usb
                else -> R.drawable.ic_wired
            },
        )
        pillText.text = if (state.phase == Phase.ACTIVE) device?.name else text.title
        pillText.setTextColor(if (state.phase == Phase.ERROR) context.getColor(R.color.noise_bright) else Color.WHITE)
        pillMeter.visibility = if (state.phase == Phase.ACTIVE) View.VISIBLE else View.GONE
        title.text = text.title
        detail.text = text.detail
        output.text = device?.name ?: "–"
        val sound = settings.soundFor(state.device)
        for ((mode, view) in modes) {
            val chosen = mode == sound.mode
            view.background = rounded(if (chosen) 0xFF24514A.toInt() else 0x14FFFFFF, 12)
            view.setTextColor(if (chosen) Color.WHITE else 0xFFC9D3D1.toInt())
            view.isSelected = chosen
        }
        if (!strength.isPressed) strength.progress = (sound.strength * 100).roundToInt()
        strengthText.text = context.getString(R.string.capsule_percent, strength.progress)
        val running = state.usesMicrophone || state.phase == Phase.RECOVERING
        primary.setText(
            when {
                running -> R.string.action_pause
                state.phase == Phase.PAUSED || state.phase == Phase.INTERRUPTED -> R.string.action_resume
                else -> R.string.action_start
            },
        )
        stop.isEnabled = state.inSession || state.phase == Phase.DEVICE_DISCONNECTED
        stop.alpha = if (stop.isEnabled) 1f else 0.4f
        if (state.phase != Phase.ACTIVE) show(live = null)
    }

    fun show(live: LiveStatus?) {
        if (openness < 1f) pillMeter.show(live)
        if (openness == 0f) return
        meter.show(live)
        input.text = live?.inputName ?: context.getString(R.string.capsule_closed)
        meterText.text = when {
            live == null -> context.getString(R.string.status_microphone_off)
            live.voiceActive -> context.getString(R.string.capsule_voice)
            live.reductionDb >= 1f -> context.getString(R.string.capsule_noise, live.reductionDb.roundToInt())
            else -> context.getString(R.string.capsule_silent)
        }
        meterText.setTextColor(if (live?.voiceActive == true) context.getColor(R.color.voice_bright) else MUTED)
    }

    // --- Growing and shrinking ----------------------------------------------------------------

    /** Animates between pill and panel. [pillX] and [pillY] locate the pill inside the window. */
    fun animateTo(expanded: Boolean, pillX: Float, pillY: Float, millis: Long, onEnd: () -> Unit) {
        animator?.cancel()
        pill.set(pillX, pillY, pillX + compact.measuredWidth, pillY + pillHeight)
        compact.translationX = pillX
        compact.translationY = pillY
        panel.visibility = View.VISIBLE
        compact.visibility = View.VISIBLE
        val target = if (expanded) 1f else 0f
        val finish = {
            setOpenness(target)
            panel.visibility = if (expanded) View.VISIBLE else View.INVISIBLE
            compact.visibility = if (expanded) View.INVISIBLE else View.VISIBLE
            if (!expanded) {
                compact.translationX = 0f
                compact.translationY = 0f
                pill.offsetTo(0f, 0f)
            }
            onEnd()
        }
        if (millis == 0L) return finish()
        animator = ValueAnimator.ofFloat(openness, target).apply {
            duration = millis
            interpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
            addUpdateListener { setOpenness(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) finish()
                }
            })
            start()
        }
    }

    private fun setOpenness(value: Float) {
        openness = value
        compact.alpha = (1f - value * 2.5f).coerceIn(0f, 1f)
        panel.alpha = ((value - 0.3f) / 0.7f).coerceIn(0f, 1f)
        invalidate()
    }

    override fun draw(canvas: Canvas) {
        val right = if (openness == 0f) width.toFloat() else pill.right
        val bottom = if (openness == 0f) height.toFloat() else pill.bottom
        fun between(from: Float, to: Float) = from + (to - from) * openness
        val inset = density / 2
        shape.set(between(pill.left, 0f) + inset, between(pill.top, 0f) + inset, between(right, width.toFloat()) - inset, between(bottom, height.toFloat()) - inset)
        val radius = between(pillHeight / 2f, dp(26).toFloat())
        clip.rewind()
        clip.addRoundRect(shape, radius, radius, Path.Direction.CW)
        val saved = canvas.save()
        canvas.clipPath(clip)
        canvas.drawPaint(surface)
        super.draw(canvas)
        canvas.restoreToCount(saved)
        canvas.drawRoundRect(shape, radius, radius, edge)
    }

    /** Tells taps from drags, so that the pill can be moved without opening it. */
    private inner class DragOrTap : OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var dragging = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    lastX = startX
                    lastY = startY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(event.rawX - startX) > slop || abs(event.rawY - startY) > slop)) dragging = true
                    if (dragging) {
                        actions.dragBy(event.rawX - lastX, event.rawY - lastY)
                        lastX = event.rawX
                        lastY = event.rawY
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) actions.dragEnded() else if (view === compact) actions.toggleExpanded()
                MotionEvent.ACTION_CANCEL -> if (dragging) actions.dragEnded()
            }
            return true
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && openness > 0f) actions.collapse()
        return super.onTouchEvent(event)
    }

    // --- Building blocks ----------------------------------------------------------------------

    private fun text(size: Float, color: Int, medium: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (medium) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    private fun TextView.oneLine() {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun icon(drawable: Int, size: Int) = ImageView(context).apply {
        setImageResource(drawable)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private fun button(label: Int, filled: Boolean, onClick: () -> Unit) =
        text(14.5f, if (filled) 0xFF08211C.toInt() else Color.WHITE, medium = true).apply {
            setText(label)
            gravity = Gravity.CENTER
            minHeight = dp(46)
            background = ripple(rounded(if (filled) context.getColor(R.color.voice_bright) else 0x1FFFFFFF, 23))
            setOnClickListener { onClick() }
        }

    private fun link(label: Int, onClick: () -> Unit) = text(12.5f, 0xFFC9D3D1.toInt()).apply {
        setText(label)
        gravity = Gravity.CENTER
        minHeight = dp(44)
        background = ripple(null)
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun ripple(content: GradientDrawable?) =
        RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), content, content ?: rounded(Color.WHITE, 12))

    private fun row(content: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        content()
    }

    private fun column(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach(::addView)
    }

    private fun weighted(weight: Float = 1f) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)

    private fun spaced(
        width: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        left: Int = 0,
        top: Int = 0,
    ) = LinearLayout.LayoutParams(width, height).apply { setMargins(dp(left), dp(top), 0, 0) }

    private companion object {
        const val PILL_HEIGHT = 44
        const val MUTED = 0xFF9DABA9.toInt()
    }
}
