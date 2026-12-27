package com.voxvoltera.rearpad.scroll

import com.voxvoltera.rearpad.model.TouchpadSettings
import kotlin.math.abs
import kotlin.math.hypot

// action: 0 DOWN, 1 UP, 2 MOVE (same values as MotionEvent).
data class TouchOp(val action: Int, val x: Float, val y: Float)

// Turns cover finger deltas into a main-screen touch stream: gated DOWN, continuous MOVEs, UP at the clamp.
class TouchStreamPlanner(
    private val mainW: Float,
    private val mainH: Float,
    private val settings: TouchpadSettings,
    private val mainSlopPx: Float,
) {
    private val centreX = mainW / 2f
    private val centreY = mainH / 2f

    private var down = false
    private var pendX = 0f // scaled movement not yet injected (while gated)
    private var pendY = 0f
    private var lockX = true // axes allowed to move; decided at the first passing movement
    private var lockY = true
    private var decided = false
    private var curX = centreX
    private var curY = centreY

    fun begin() {
        down = false
        pendX = 0f; pendY = 0f
        lockX = true; lockY = true; decided = false
        curX = centreX; curY = centreY
    }

    fun moveBy(dx: Float, dy: Float): List<TouchOp> {
        val sx = dx * settings.speed * (if (settings.reverseHorizontal) -1f else 1f)
        val sy = dy * settings.speed * (if (settings.reverseVertical) -1f else 1f)
        pendX += sx; pendY += sy
        if (!down) {
            if (hypot(pendX, pendY) < mainSlopPx) return emptyList()
            if (!decided) {
                decided = true
                if (settings.axisLock) {
                    lockX = abs(pendX) >= abs(pendY)
                    lockY = !lockX
                }
            }
            curX = centreX; curY = centreY
            val ops = mutableListOf(TouchOp(0, curX, curY))
            down = true
            ops += advance()
            return ops
        }
        return advance()
    }

    // Applies the pending movement from the current point; clamps lift and restart from the centre.
    private fun advance(): List<TouchOp> {
        val mx = if (lockX) pendX else 0f
        val my = if (lockY) pendY else 0f
        pendX = 0f; pendY = 0f
        val rawX = curX + mx
        val rawY = curY + my
        val tx = rawX.coerceIn(0f, mainW - 1f)
        val ty = rawY.coerceIn(0f, mainH - 1f)
        curX = tx; curY = ty
        val ops = mutableListOf(TouchOp(2, tx, ty))
        if (tx != rawX || ty != rawY) {
            ops += TouchOp(1, tx, ty)
            down = false
            // The unconsumed remainder waits behind a new gate.
            pendX = rawX - tx; pendY = rawY - ty
            if (hypot(pendX, pendY) >= mainSlopPx) {
                curX = centreX; curY = centreY
                ops += TouchOp(0, curX, curY)
                down = true
                ops += advance()
            }
        }
        return ops
    }

    fun end(): List<TouchOp> {
        if (!down) return emptyList()
        down = false
        return listOf(TouchOp(1, curX, curY))
    }

    fun cancel(): List<TouchOp> = end()
}
