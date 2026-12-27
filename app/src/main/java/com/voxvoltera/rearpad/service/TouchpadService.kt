package com.voxvoltera.rearpad.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.voxvoltera.rearpad.action.ActionRunner
import com.voxvoltera.rearpad.gesture.GestureEvent
import com.voxvoltera.rearpad.gesture.GestureRecognizer
import com.voxvoltera.rearpad.gesture.Pointer
import com.voxvoltera.rearpad.gesture.RecognizerConfig
import com.voxvoltera.rearpad.gesture.TouchAction
import com.voxvoltera.rearpad.gesture.TouchSample
import com.voxvoltera.rearpad.model.Action
import com.voxvoltera.rearpad.model.GestureType
import com.voxvoltera.rearpad.model.TouchpadSettings
import com.voxvoltera.rearpad.model.actionFor
import com.voxvoltera.rearpad.scroll.TouchOp
import com.voxvoltera.rearpad.scroll.TouchStreamPlanner
import com.voxvoltera.rearpad.settings.SettingsStore
import com.voxvoltera.rearpad.wake.CoverWaker
import com.voxvoltera.rearpad.wake.ITouchCallback
import com.voxvoltera.rearpad.wake.ShizukuStatus
import kotlin.math.max

private const val TAG = "Rearpad"
private const val MAIN_DISPLAY_ID = 0
private const val COVER_DISPLAY_ID = CoverWaker.COVER_DISPLAY_ID
private const val WHEEL_PX_PER_NOTCH = 40f
private const val WAKE_WINDOW_MS = 60_000L
private const val WAKE_LIMIT = 3
private const val MIN_SLOP_PX = 24f

enum class TouchpadState { OFF, ON, NO_ACCESSIBILITY, NO_SHIZUKU, NO_COVER }

// The tile and the service both go through here; the service reports its own state back.
object TouchpadController {
    private val _state = MutableStateFlow(TouchpadState.OFF)
    val state: StateFlow<TouchpadState> = _state.asStateFlow()

    internal fun set(s: TouchpadState) {
        Log.i(TAG, "state -> $s")
        _state.value = s
    }

    // Decided by the service's session, not the published state, which lags while a wake is in flight.
    fun toggle(context: Context) = setOn(context, TouchpadService.instance?.isUp != true)

    fun setOn(context: Context, on: Boolean) {
        val service = TouchpadService.instance
        if (service == null) {
            set(TouchpadState.NO_ACCESSIBILITY)
            return
        }
        if (on) service.turnOn() else service.turnOff()
    }
}

class TouchpadService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: TouchpadService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy { SettingsStore(this) }
    private val waker by lazy { CoverWaker(this) }
    private val messages by lazy { MessageOverlay(this) }
    private val actions by lazy { ActionRunner(this, messages) }
    private val wakeTimes = ArrayDeque<Long>()

    private var settings = TouchpadSettings()
    private var coverWidth = 0f

    // Session state: the overlay and recognizer exist only while it is up.
    private var overlay: View? = null
    private var recognizer: GestureRecognizer? = null
    private var planner: TouchStreamPlanner? = null // one per stroke, built with the settings at stroke start
    private var downTime = 0L
    private var mainW = 0f
    private var mainH = 0f
    private var mainSlop = 0f
    private var trackpad = false
    private var cursorRemX = 0f
    private var cursorRemY = 0f
    private var wheelRemX = 0f
    private var wheelRemY = 0f
    @Volatile private var streaming = false // main thread writes; the direct sensor stream feeds the recognizer, not the overlay
    private var streamGen = 0 // bumped per session so a late start result can't touch a newer stream
    private var wakingView: View? = null // the initial wake is in flight; a cover-off event then is expected

    private val timer = Runnable {
        val rec = recognizer
        if (rec != null) {
            handle(rec.onTime(SystemClock.uptimeMillis()))
            scheduleTimer()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayManager().getDisplay(displayId)?.state != Display.STATE_OFF) return
            when (displayId) {
                MAIN_DISPLAY_ID -> turnOff()
                COVER_DISPLAY_ID -> if (overlay != null) rewakeCover()
            }
        }
    }

    override fun onServiceConnected() {
        instance = this
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope.launch { store.flow.collect { applySettings(it) } }
        displayManager().registerDisplayListener(displayListener, handler)
        TouchpadController.set(TouchpadState.OFF)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        tearDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        tearDown()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    val isUp get() = overlay != null

    fun turnOn() {
        if (overlay != null) return
        TouchpadController.set(TouchpadState.OFF) // clears a stale NO_*; a failure below sets it again
        val status = waker.status()
        if (status != ShizukuStatus.READY) {
            if (status == ShizukuStatus.NO_PERMISSION) waker.requestPermission()
            TouchpadController.set(TouchpadState.NO_SHIZUKU)
            return
        }
        val mainDisplay = displayManager().getDisplay(MAIN_DISPLAY_ID)
        val coverDisplay = displayManager().getDisplay(COVER_DISPLAY_ID)
        if (mainDisplay == null || coverDisplay == null) {
            TouchpadController.set(TouchpadState.NO_COVER)
            return
        }

        val coverCtx = createDisplayContext(coverDisplay)
            .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        val wm = coverCtx.getSystemService(WindowManager::class.java)
        val coverBounds = wm.currentWindowMetrics.bounds
        val mainBounds = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        coverWidth = coverBounds.width().toFloat()
        mainW = mainBounds.width().toFloat()
        mainH = mainBounds.height().toFloat()
        mainSlop = ViewConfiguration.get(createDisplayContext(mainDisplay)).scaledTouchSlop * 1.5f
        val slop = max(MIN_SLOP_PX, ViewConfiguration.get(coverCtx).scaledTouchSlop.toFloat())

        val view = View(coverCtx).apply {
            setBackgroundColor(Color.BLACK)
            setOnTouchListener { _, ev -> onMotion(ev) }
        }
        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.OPAQUE,
        )
        try {
            wm.addView(view, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "addView failed", e)
            TouchpadController.set(TouchpadState.NO_COVER)
            return
        }
        overlay = view
        trackpad = false
        recognizer = GestureRecognizer(
            withSettings(
                RecognizerConfig(
                    width = coverBounds.width().toFloat(),
                    height = coverBounds.height().toFloat(),
                    slopPx = slop,
                    edgeFraction = 0f,
                    doubleTapEnabled = false,
                ),
                settings,
            ),
        )

        waker.prewarm()
        wakingView = view
        scope.launch {
            if (overlay !== view) return@launch // already turned off
            val woke = waker.wakeCover()
            if (wakingView === view) wakingView = null
            if (overlay !== view) return@launch // turned off while waking
            if (woke) {
                startStream(view, coverBounds.width(), coverBounds.height())
                TouchpadController.set(TouchpadState.ON)
            } else {
                endSession()
                TouchpadController.set(TouchpadState.NO_SHIZUKU)
            }
        }
    }

    fun turnOff() {
        if (overlay == null) return
        endSession()
        TouchpadController.set(TouchpadState.OFF)
    }

    private fun tearDown() {
        turnOff()
        scope.cancel()
        displayManager().unregisterDisplayListener(displayListener)
        waker.release()
        messages.dismiss()
        instance = null
        TouchpadController.set(TouchpadState.OFF)
    }

    // Removes the overlay, lifts any stroke that is down and drops the virtual mouse.
    private fun endSession() {
        val view = overlay ?: return
        overlay = null
        handler.removeCallbacks(timer)
        streamGen++
        waker.stopTouchStream() // also covers a start still in flight: it is queued behind that start
        streaming = false
        val rec = recognizer
        recognizer = null
        if (rec != null) handle(rec.reset())
        planner?.let { inject(it.cancel()) }
        planner = null
        if (trackpad) {
            trackpad = false
            waker.mouseClose()
        }
        view.context.getSystemService(WindowManager::class.java).removeViewImmediate(view)
    }

    private fun rewakeCover() {
        val now = SystemClock.elapsedRealtime()
        while (wakeTimes.isNotEmpty() && now - wakeTimes.first() > WAKE_WINDOW_MS) wakeTimes.removeFirst()
        if (wakingView != null && wakingView === overlay) return
        if (wakeTimes.size >= WAKE_LIMIT) {
            Log.w(TAG, "cover kept turning off; touchpad turned off")
            toast("Cover kept turning off")
            turnOff()
            return
        }
        wakeTimes.addLast(now)
        Log.i(TAG, "cover turned off while on; waking it again")
        scope.launch { waker.wakeCover() }
    }

    private fun applySettings(s: TouchpadSettings) {
        settings = s
        recognizer?.let { it.config = withSettings(it.config, s) }
    }

    private fun withSettings(c: RecognizerConfig, s: TouchpadSettings) = c.copy(
        edgeFraction = s.edgeFraction,
        doubleTapEnabled = s.actionFor(GestureType.DOUBLE_TAP) != Action.None,
        tripleTapEnabled = s.actionFor(GestureType.TRIPLE_TAP) != Action.None,
        trackpad = trackpad,
        deadLeft = s.deadLeft, deadRight = s.deadRight, deadTop = s.deadTop, deadBottom = s.deadBottom,
    )

    private fun toggleTrackpad() {
        val rec = recognizer ?: return
        trackpad = !trackpad
        cursorRemX = 0f; cursorRemY = 0f; wheelRemX = 0f; wheelRemY = 0f
        rec.config = rec.config.copy(trackpad = trackpad)
        if (trackpad) waker.mouseOpen() else waker.mouseClose()
        toast(if (trackpad) "Trackpad mode" else "Scroll mode")
    }

    // Frames arrive on a binder thread; they are handed to the main thread before touching the recognizer.
    private val touchCallback = object : ITouchCallback.Stub() {
        override fun onFrame(sample: TouchSample?) {
            handler.post {
                if (!streaming) return@post
                if (sample == null) { streamLost(); return@post }
                val rec = recognizer ?: return@post
                val mirrored = sample.copy(pointers = sample.pointers.map { it.copy(x = coverWidth - it.x) })
                handle(rec.onTouch(mirrored))
                scheduleTimer()
            }
        }
    }

    private fun startStream(view: View, w: Int, h: Int) {
        val gen = ++streamGen
        waker.startTouchStream(touchCallback, w, h, onLost = { handler.post { if (gen == streamGen) streamLost() } }) { ok ->
            handler.post {
                if (gen != streamGen || overlay !== view) return@post // the session's own stop is already queued
                if (ok) {
                    recognizer?.let { handle(it.reset()) } // drop any overlay stroke in progress
                    streaming = true
                } else Log.w(TAG, "touch stream unavailable; using overlay touches")
            }
        }
    }

    // Falls back to the overlay's own touches.
    private fun streamLost() {
        if (!streaming) return
        Log.w(TAG, "touch stream lost; using overlay touches")
        streaming = false
        waker.stopTouchStream()
        recognizer?.let { handle(it.reset()) }
    }

    // Motion is mirrored to the main screen's point of view before the recognizer sees it.
    private fun onMotion(ev: MotionEvent): Boolean {
        val rec = recognizer ?: return true
        if (streaming) return true
        val action = when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> TouchAction.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> TouchAction.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> TouchAction.MOVE
            MotionEvent.ACTION_POINTER_UP -> TouchAction.POINTER_UP
            MotionEvent.ACTION_UP -> TouchAction.UP
            MotionEvent.ACTION_CANCEL -> TouchAction.CANCEL
            else -> return true
        }
        val pointers = List(ev.pointerCount) {
            Pointer(ev.getPointerId(it), coverWidth - ev.getX(it), ev.getY(it))
        }
        val sample = TouchSample(action, ev.eventTime, pointers, ev.getPointerId(ev.actionIndex))
        handle(rec.onTouch(sample))
        scheduleTimer()
        return true
    }

    private fun scheduleTimer() {
        handler.removeCallbacks(timer)
        val deadline = recognizer?.nextDeadlineMs() ?: return
        handler.postDelayed(timer, max(0L, deadline - SystemClock.uptimeMillis()))
    }

    private fun handle(events: List<GestureEvent>) {
        for (e in events) {
            if (settings.debugLogging) Log.d(TAG, "gesture $e")
            when (e) {
                is GestureEvent.ScrollStart -> {
                    val p = TouchStreamPlanner(mainW, mainH, settings, mainSlop).also { it.begin() }
                    planner = p
                    inject(p.moveBy(e.dx, e.dy))
                }
                is GestureEvent.ScrollBy -> planner?.let { inject(it.moveBy(e.dx, e.dy)) }
                GestureEvent.ScrollEnd -> {
                    planner?.let { inject(it.end()) }
                    planner = null
                }
                is GestureEvent.Fired -> {
                    val a = settings.actionFor(e.type)
                    if (a == Action.ToggleTrackpad) toggleTrackpad() else actions.run(a)
                }
                is GestureEvent.CursorBy -> {
                    cursorRemX += e.dx * settings.cursorSpeed
                    cursorRemY += e.dy * settings.cursorSpeed
                    val ix = cursorRemX.toInt()
                    val iy = cursorRemY.toInt()
                    cursorRemX -= ix; cursorRemY -= iy
                    if (ix != 0 || iy != 0) waker.mouseMove(ix, iy)
                }
                GestureEvent.Click -> waker.mouseClick()
                is GestureEvent.WheelBy -> {
                    wheelRemX -= e.dx / WHEEL_PX_PER_NOTCH * (if (settings.reverseHorizontal) -1f else 1f) // content follows the fingers
                    wheelRemY += e.dy / WHEEL_PX_PER_NOTCH * (if (settings.reverseVertical) -1f else 1f)
                    val h = wheelRemX.toInt()
                    val v = wheelRemY.toInt()
                    wheelRemX -= h; wheelRemY -= v
                    if (h != 0 || v != 0) waker.mouseWheel(v, h)
                }
            }
        }
    }

    private fun inject(ops: List<TouchOp>) {
        for (op in ops) {
            if (op.action == 0) downTime = SystemClock.uptimeMillis()
            if (settings.debugLogging) Log.d(TAG, "touch ${op.action} (${op.x},${op.y})")
            waker.injectTouch(op.action, op.x, op.y, downTime)
        }
    }

    private fun displayManager() = getSystemService(DisplayManager::class.java)

    private fun toast(text: String) = messages.show(text)
}
