package com.voxvoltera.rearpad.gesture

import com.voxvoltera.rearpad.model.GestureType
import kotlin.math.abs
import kotlin.math.sqrt

enum class TouchAction { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

data class Pointer(val id: Int, val x: Float, val y: Float)

// Coordinates are already X-mirrored; pointers includes the lifting pointer on POINTER_UP and UP.
data class TouchSample(
    val action: TouchAction,
    val timeMs: Long,
    val pointers: List<Pointer>,
    val actionPointerId: Int,
)

data class RecognizerConfig(
    val width: Float,
    val height: Float,
    val slopPx: Float,
    val edgeFraction: Float,
    val doubleTapEnabled: Boolean,
    val tripleTapEnabled: Boolean = false,
    val trackpad: Boolean = false,
    val deadLeft: Float = 0f,
    val deadRight: Float = 0f,
    val deadTop: Float = 0f,
    val deadBottom: Float = 0f,
)

sealed interface GestureEvent {
    data class ScrollStart(val dx: Float, val dy: Float) : GestureEvent
    data class ScrollBy(val dx: Float, val dy: Float) : GestureEvent
    data object ScrollEnd : GestureEvent
    data class Fired(val type: GestureType) : GestureEvent
    data class CursorBy(val dx: Float, val dy: Float) : GestureEvent
    data object Click : GestureEvent
    data class WheelBy(val dx: Float, val dy: Float) : GestureEvent
}

private const val TAP_MAX_MS = 300L
private const val DOUBLE_WINDOW_MS = 300L
private const val LONG_PRESS_MS = 500L

// Time is explicit: the caller schedules onTime() at nextDeadlineMs().
class GestureRecognizer(var config: RecognizerConfig) {
    private enum class Mode { IDLE, SINGLE, EDGE, SCROLL, TWO, LONG_FIRED, IGNORE }

    // x/y are the first tap's position; upT is the latest tap's release.
    private class PendingTap(val count: Int, val upT: Long, val x: Float, val y: Float)

    private var mode = Mode.IDLE
    private var primaryId = 0
    private var downT = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var edgeType: GestureType? = null
    private var edgeMoved = false
    private var anchorX = 0f
    private var anchorY = 0f
    private var pending: PendingTap? = null
    private val deadIds = mutableSetOf<Int>()
    private var strokeTrackpad = false
    private var wheelActive = false

    private val slop get() = config.slopPx

    fun onTouch(s: TouchSample): List<GestureEvent> {
        val out = mutableListOf<GestureEvent>()
        when (s.action) {
            TouchAction.DOWN -> s.ptr(s.actionPointerId)?.let { onDown(s.timeMs, it, out) }
            TouchAction.POINTER_DOWN -> onPointerDown(s, out)
            TouchAction.MOVE -> onMove(s, out)
            TouchAction.POINTER_UP -> onPointerUp(s.actionPointerId, out)
            TouchAction.UP -> onUp(s.timeMs, out)
            TouchAction.CANCEL -> onCancel(out)
        }
        return out
    }

    fun onTime(nowMs: Long): List<GestureEvent> {
        val out = mutableListOf<GestureEvent>()
        if (mode == Mode.SINGLE && nowMs - downT >= LONG_PRESS_MS) {
            flushPending(out)
            mode = Mode.LONG_FIRED
            out += GestureEvent.Fired(GestureType.LONG_PRESS)
        } else if (mode != Mode.SINGLE && mode != Mode.EDGE) {
            // A touch in progress may still be the double-tap partner, so the window only expires when idle.
            val wait = pending
            if (wait != null && nowMs >= wait.upT + DOUBLE_WINDOW_MS) flushPending(out)
        }
        return out
    }

    fun nextDeadlineMs(): Long? {
        val longPress = if (mode == Mode.SINGLE) downT + LONG_PRESS_MS else null
        val tapWindow = if (mode != Mode.SINGLE && mode != Mode.EDGE) pending?.let { it.upT + DOUBLE_WINDOW_MS } else null
        return listOfNotNull(longPress, tapWindow).minOrNull()
    }

    fun reset(): List<GestureEvent> {
        val out = mutableListOf<GestureEvent>()
        endScroll(out)
        mode = Mode.IDLE
        deadIds.clear()
        pending = null
        edgeType = null
        edgeMoved = false
        return out
    }

    private fun onDown(t: Long, p: Pointer, out: MutableList<GestureEvent>) {
        // A DOWN during a scroll means the UP was lost; close the stroke so the consumer is not left scrolling.
        endScroll(out)
        deadIds.clear()
        if (inDeadZone(p.x, p.y)) { // a resting palm must not break a tap sequence in progress
            primaryId = p.id
            mode = Mode.IGNORE
            return
        }
        val wait = pending
        val isSecondTap = wait != null && wait.count < 3 && t < wait.upT + DOUBLE_WINDOW_MS && !far(p.x - wait.x, p.y - wait.y, 3 * slop)
        if (wait != null && !isSecondTap) flushPending(out)
        primaryId = p.id
        downT = t
        downX = p.x
        downY = p.y
        lastX = p.x
        lastY = p.y
        edgeType = edgeOf(p.x, p.y)
        edgeMoved = false
        mode = if (edgeType != null) Mode.EDGE else Mode.SINGLE
    }

    private fun onPointerDown(s: TouchSample, out: MutableList<GestureEvent>) {
        val np = s.ptr(s.actionPointerId)
        if (np != null && inDeadZone(np.x, np.y)) {
            deadIds += np.id
            return
        }
        when (mode) {
            Mode.SINGLE -> {
                flushPending(out)
                setAnchor(live(s.pointers))
                wheelActive = false
                mode = Mode.TWO
            }
            Mode.EDGE, Mode.LONG_FIRED, Mode.TWO -> {
                flushPending(out)
                mode = Mode.IGNORE
            }
            // A second finger during a one-finger scroll is ignored; scroll keeps tracking the first finger.
            else -> Unit
        }
    }

    private fun onMove(s: TouchSample, out: MutableList<GestureEvent>) {
        when (mode) {
            Mode.SINGLE -> {
                val p = s.ptr(primaryId) ?: return
                val dx = p.x - downX
                val dy = p.y - downY
                if (far(dx, dy, slop)) {
                    flushPending(out)
                    mode = Mode.SCROLL
                    strokeTrackpad = config.trackpad
                    lastX = p.x
                    lastY = p.y
                    // The cursor gets only the movement beyond slop: the slop distance itself would be one big jump.
                    out += if (strokeTrackpad) {
                        val k = 1f - slop / sqrt(dx * dx + dy * dy)
                        GestureEvent.CursorBy(dx * k, dy * k)
                    } else GestureEvent.ScrollStart(dx, dy)
                }
            }
            Mode.EDGE -> {
                val p = s.ptr(primaryId) ?: return
                val dx = p.x - downX
                val dy = p.y - downY
                if (far(dx, dy, slop)) edgeMoved = true
                val type = edgeType ?: return
                if (awayFromEdge(type, dx, dy) > 4 * slop) {
                    flushPending(out)
                    mode = Mode.IGNORE
                    out += GestureEvent.Fired(type)
                }
            }
            Mode.SCROLL -> {
                val p = s.ptr(primaryId) ?: return
                val dx = p.x - lastX
                val dy = p.y - lastY
                if (dx != 0f || dy != 0f) out += if (strokeTrackpad) GestureEvent.CursorBy(dx, dy) else GestureEvent.ScrollBy(dx, dy)
                lastX = p.x
                lastY = p.y
            }
            Mode.TWO -> {
                val ps = live(s.pointers)
                val dx = centroidX(ps) - anchorX
                val dy = centroidY(ps) - anchorY
                if (config.trackpad) {
                    if (wheelActive || far(dx, dy, slop)) {
                        wheelActive = true
                        if (dx != 0f || dy != 0f) out += GestureEvent.WheelBy(dx, dy)
                        anchorX += dx
                        anchorY += dy
                    }
                } else if (far(dx, dy, 4 * slop)) {
                    mode = Mode.IGNORE
                    out += GestureEvent.Fired(twoFingerType(dx, dy))
                }
            }
            else -> Unit
        }
    }

    private fun onPointerUp(id: Int, out: MutableList<GestureEvent>) {
        if (deadIds.remove(id)) return
        when (mode) {
            Mode.TWO -> mode = Mode.IGNORE
            Mode.SCROLL -> if (id == primaryId) {
                endScroll(out)
                mode = Mode.IGNORE
            }
            else -> Unit
        }
    }

    private fun onUp(t: Long, out: MutableList<GestureEvent>) {
        val quick = t - downT < TAP_MAX_MS
        when (mode) {
            Mode.SINGLE -> if (quick) completeTap(t, out) else flushPending(out)
            Mode.EDGE -> if (quick && !edgeMoved) completeTap(t, out) else flushPending(out)
            Mode.SCROLL -> endScroll(out)
            else -> Unit
        }
        deadIds.clear()
        mode = Mode.IDLE
    }

    private fun onCancel(out: MutableList<GestureEvent>) {
        endScroll(out)
        flushPending(out)
        deadIds.clear()
        mode = Mode.IDLE
    }

    // Only called for a tap that is within slop and under TAP_MAX_MS.
    private fun completeTap(upT: Long, out: MutableList<GestureEvent>) {
        val wait = pending
        val count = (wait?.count ?: 0) + 1
        val c = config
        when {
            count == 3 -> {
                pending = null
                out += GestureEvent.Fired(GestureType.TRIPLE_TAP)
            }
            count == 1 && !c.doubleTapEnabled && !c.tripleTapEnabled -> out += tapEvent()
            count == 2 && !c.tripleTapEnabled -> {
                pending = null
                out += GestureEvent.Fired(GestureType.DOUBLE_TAP)
            }
            else -> pending = PendingTap(count, upT, wait?.x ?: downX, wait?.y ?: downY)
        }
    }

    // Taps that never became a double/triple are emitted on their own.
    private fun flushPending(out: MutableList<GestureEvent>) {
        val wait = pending ?: return
        pending = null
        if (wait.count == 2 && config.doubleTapEnabled) out += GestureEvent.Fired(GestureType.DOUBLE_TAP)
        else repeat(wait.count) { out += tapEvent() }
    }

    private fun tapEvent(): GestureEvent =
        if (config.trackpad) GestureEvent.Click else GestureEvent.Fired(GestureType.TAP)

    private fun endScroll(out: MutableList<GestureEvent>) {
        if (mode == Mode.SCROLL && !strokeTrackpad) out += GestureEvent.ScrollEnd
    }

    private fun inDeadZone(x: Float, y: Float): Boolean = with(config) {
        x < deadLeft * width || x > width - deadRight * width || y < deadTop * height || y > height - deadBottom * height
    }

    private fun live(ps: List<Pointer>) = ps.filter { it.id !in deadIds }

    private fun setAnchor(ps: List<Pointer>) {
        anchorX = centroidX(ps)
        anchorY = centroidY(ps)
    }

    private fun edgeOf(x: Float, y: Float): GestureType? {
        val strip = config.edgeFraction * config.width
        val c = config
        return when {
            x < c.deadLeft * c.width + strip -> GestureType.EDGE_LEFT
            x > c.width - c.deadRight * c.width - strip -> GestureType.EDGE_RIGHT
            y < c.deadTop * c.height + strip -> GestureType.EDGE_TOP
            y > c.height - c.deadBottom * c.height - strip -> GestureType.EDGE_BOTTOM
            else -> null
        }
    }

    private fun awayFromEdge(type: GestureType, dx: Float, dy: Float): Float = when (type) {
        GestureType.EDGE_LEFT -> dx
        GestureType.EDGE_RIGHT -> -dx
        GestureType.EDGE_TOP -> dy
        else -> -dy
    }

    private fun twoFingerType(dx: Float, dy: Float): GestureType =
        if (abs(dx) >= abs(dy)) {
            if (dx > 0) GestureType.TWO_FINGER_RIGHT else GestureType.TWO_FINGER_LEFT
        } else {
            if (dy > 0) GestureType.TWO_FINGER_DOWN else GestureType.TWO_FINGER_UP
        }

    private fun far(dx: Float, dy: Float, limit: Float) = dx * dx + dy * dy > limit * limit

    private fun TouchSample.ptr(id: Int): Pointer? = pointers.firstOrNull { it.id == id }

    private fun centroidX(ps: List<Pointer>) = ps.map { it.x }.average().toFloat()
    private fun centroidY(ps: List<Pointer>) = ps.map { it.y }.average().toFloat()
}
