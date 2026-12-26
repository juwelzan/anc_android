package com.softwareanc.software_anc.overlay

import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.CapsuleMotion
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.software_anc.MainActivity
import com.softwareanc.software_anc.service.AppEvent
import com.softwareanc.software_anc.service.AppEventType
import com.softwareanc.software_anc.service.SmartAudioController
import kotlin.math.roundToInt

/**
 * Decides when the floating control is on screen, where it is and what its buttons do.
 *
 * Lives in the service, so it does not need the app's screen. Without the overlay permission it does
 * nothing, and notification, tile and app keep working.
 */
class CapsuleController(service: Context, private val controller: SmartAudioController) :
    SmartAudioController.Listener, CapsuleActions {

    private val context: Context = if (Build.VERSION.SDK_INT >= 30) {
        val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        service.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else {
        service
    }
    private val windows = context.getSystemService(WindowManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var view: CapsuleView? = null
    private var expanded = false
    private var moving = false
    private var pillWidth = 0

    /** The user hid it. Comes back with the next connection or session. */
    private var hidden = false

    /** Nothing is running, so it leaves the screen soon. */
    private var timedOut = false
    private var screenOn = true
    private var lastPhase = Phase.DISABLED

    private val layout = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "Software ANC control"
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
    }

    private val permissionWatcher = AppOpsManager.OnOpChangedListener { _, _ -> main.post(::update) }
    private val screenWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            updateMeters()
        }
    }

    fun attach() {
        lastPhase = controller.state.phase
        controller.addListener(this)
        appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permissionWatcher)
        context.registerReceiver(screenWatcher, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        update()
    }

    fun detach() {
        controller.removeListener(this)
        appOps.stopWatchingMode(permissionWatcher)
        context.unregisterReceiver(screenWatcher)
        main.removeCallbacksAndMessages(null)
        remove()
    }

    // --- When it shows ------------------------------------------------------------------------

    override fun onAppEvent(event: AppEvent) {
        if (event.type == AppEventType.DEVICE_CONNECTED || event.type == AppEventType.ENGINE_STARTING) hidden = false
    }

    override fun onStateChanged() {
        val phase = controller.state.phase
        if (phase != lastPhase) {
            lastPhase = phase
            timedOut = false
            main.removeCallbacks(timeout)
            val seconds = controller.settings.capsule.autoHideSeconds
            if (phase in RESTING && seconds > 0) main.postDelayed(timeout, seconds * 1000L)
        }
        update()
    }

    private val timeout = Runnable {
        timedOut = true
        if (!expanded) update()
    }

    private val wanted: Boolean
        get() {
            val settings = controller.settings.capsule
            val state = controller.state
            if (!settings.enabled || hidden || !Settings.canDrawOverlays(context)) return false
            return when (state.phase) {
                Phase.DISABLED, Phase.MONITORING, Phase.PERMISSION_REQUIRED -> expanded
                in RESTING -> expanded || (!timedOut && (settings.showOnConnect || settings.autoHideSeconds == 0))
                Phase.HEADPHONE_DETECTED, Phase.BLUETOOTH_DETECTED -> settings.showOnConnect
                else -> true
            }
        }

    private fun update() {
        if (!wanted) return remove()
        val settings = controller.settings
        val view = view ?: add() ?: return
        view.alpha = settings.capsule.opacity
        view.show(controller.state, settings)
        if (!expanded && !moving) placePill()
        updateMeters()
    }

    private fun add(): CapsuleView? {
        val created = CapsuleView(context, this)
        created.show(controller.state, controller.settings)
        pillWidth = created.pillWidth
        placeAt(created, fractionX(), fractionY())
        try {
            windows.addView(created, layout)
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "Android refused the floating control: ${e.message}")
            return null
        }
        view = created
        controller.overlayVisible = true
        if (controller.settings.capsule.startExpanded) main.post { if (view === created && !expanded) toggleExpanded() }
        return created
    }

    private fun remove() {
        val old = view ?: return
        view = null
        expanded = false
        moving = false
        updateMeters()
        windows.removeView(old)
        controller.overlayVisible = false
    }

    fun onConfigurationChanged() {
        if (view == null) return
        // Rebuilt, because text size, density and free space may all be different now.
        remove()
        update()
    }

    // --- Meters -------------------------------------------------------------------------------

    private val motion get() = controller.settings.capsule.motion
    private val metersRunning get() = view != null && screenOn && controller.state.phase == Phase.ACTIVE && motion != CapsuleMotion.OFF

    private val tick = object : Runnable {
        override fun run() {
            if (!metersRunning) return
            view?.show(controller.engine.live)
            main.postDelayed(this, if (motion == CapsuleMotion.REDUCED) 400L else if (expanded) 66L else 120L)
        }
    }

    private fun updateMeters() {
        main.removeCallbacks(tick)
        controller.engine.setViewing(this, metersRunning)
        if (metersRunning) main.post(tick) else if (controller.state.phase == Phase.ACTIVE) view?.show(controller.engine.live)
    }

    // --- Where it is --------------------------------------------------------------------------

    private val landscape get() = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private fun fractionX() = controller.store.capsulePosition(landscape)?.first ?: 0.5f
    private fun fractionY() = controller.store.capsulePosition(landscape)?.second ?: 0f

    /** The part of the screen that neither system bars nor a camera cutout cover. */
    private fun freeArea(): Rect {
        val margin = (6 * context.resources.displayMetrics.density).roundToInt()
        val area = if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            Rect(metrics.bounds).apply { set(left + insets.left, top + insets.top, right - insets.right, bottom - insets.bottom) }
        } else {
            val metrics = context.resources.displayMetrics
            val bar = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            Rect(0, if (bar != 0) context.resources.getDimensionPixelSize(bar) else 0, metrics.widthPixels, metrics.heightPixels)
        }
        area.inset(margin, margin)
        return area
    }

    private fun placeAt(view: CapsuleView, x: Float, y: Float) {
        val area = freeArea()
        layout.width = pillWidth
        layout.height = view.pillHeight
        layout.x = area.left + ((area.width() - pillWidth) * x).roundToInt()
        layout.y = area.top + ((area.height() - view.pillHeight) * y).roundToInt()
    }

    private fun placePill() {
        val view = view ?: return
        pillWidth = view.pillWidth
        placeAt(view, fractionX(), fractionY())
        windows.updateViewLayout(view, layout)
    }

    override fun dragBy(dx: Float, dy: Float) {
        val view = view ?: return
        val area = freeArea()
        layout.x = (layout.x + dx.roundToInt()).coerceIn(area.left, (area.right - layout.width).coerceAtLeast(area.left))
        layout.y = (layout.y + dy.roundToInt()).coerceIn(area.top, (area.bottom - layout.height).coerceAtLeast(area.top))
        windows.updateViewLayout(view, layout)
    }

    override fun dragEnded() {
        val view = view ?: return
        val area = freeArea()
        val centerX = layout.x + layout.width / 2f
        val freeX = (area.width() - pillWidth).coerceAtLeast(1)
        val freeY = (area.height() - view.pillHeight).coerceAtLeast(1)
        controller.store.saveCapsulePosition(
            landscape, ((centerX - pillWidth / 2f - area.left) / freeX).coerceIn(0f, 1f), ((layout.y - area.top).toFloat() / freeY).coerceIn(0f, 1f),
        )
    }

    // --- What it does -------------------------------------------------------------------------

    private val animationMillis: Long
        get() = when (motion) {
            CapsuleMotion.FULL -> 340
            CapsuleMotion.REDUCED -> 140
            CapsuleMotion.OFF -> 0
        }

    override fun toggleExpanded() {
        if (expanded) return collapse()
        val view = view ?: return
        expanded = true
        moving = true
        val area = freeArea()
        val pillX = layout.x
        val pillY = layout.y
        val width = area.width().coerceAtMost((344 * context.resources.displayMetrics.density).roundToInt())
        layout.width = width
        layout.height = view.panelHeight(width).coerceAtMost(area.height())
        layout.x = (pillX + pillWidth / 2 - width / 2).coerceIn(area.left, area.right - width)
        layout.y = pillY.coerceIn(area.top, (area.bottom - layout.height).coerceAtLeast(area.top))
        windows.updateViewLayout(view, layout)
        view.animateTo(true, (pillX - layout.x).toFloat(), (pillY - layout.y).toFloat(), animationMillis) {
            moving = false
            update()
        }
        updateMeters()
    }

    override fun collapse() {
        val view = view ?: return
        if (!expanded) return
        expanded = false
        moving = true
        val panelX = layout.x
        val panelY = layout.y
        pillWidth = view.pillWidth
        placeAt(view, fractionX(), fractionY())
        val pillX = layout.x
        val pillY = layout.y
        // The window keeps the panel's size until the animation is over.
        view.animateTo(false, (pillX - panelX).toFloat(), (pillY - panelY).toFloat(), animationMillis) {
            moving = false
            update()
        }
    }

    override fun startOrPause() {
        val state = controller.state
        controller.send(if (state.usesMicrophone || state.phase == Phase.RECOVERING) Event.UserPause else Event.UserStart)
    }

    override fun stop() = controller.send(Event.UserStop)

    override fun openApp() {
        collapse()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun hide() {
        hidden = true
        update()
    }

    override fun disable() = controller.updateSettings { it.copy(capsule = it.capsule.copy(enabled = false)) }

    override fun setMode(mode: ProcessingMode) = controller.updateSettings { it.withSound(controller.state.device, ProcessingConfig.preset(mode)) }

    override fun setStrength(strength: Float) = controller.updateSettings {
        val sound = it.soundFor(controller.state.device)
        it.withSound(controller.state.device, sound.copy(mode = ProcessingMode.CUSTOM, strength = strength.coerceIn(0f, 1f)))
    }

    private companion object {
        const val TAG = "SmartAudio"
        val RESTING = setOf(Phase.STANDBY, Phase.OS_RESTRICTED, Phase.ERROR, Phase.PAUSED, Phase.DEVICE_DISCONNECTED)
    }
}
