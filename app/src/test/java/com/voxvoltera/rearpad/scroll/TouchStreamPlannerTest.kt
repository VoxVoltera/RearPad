package com.voxvoltera.rearpad.scroll

import com.voxvoltera.rearpad.model.TouchpadSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchStreamPlannerTest {
    private fun planner(s: TouchpadSettings = TouchpadSettings(speed = 1f, axisLock = false)) =
        TouchStreamPlanner(1000f, 2000f, s, 20f).also { it.begin() }

    @Test
    fun noDownBeforeMainSlop() {
        val p = planner()
        assertTrue(p.moveBy(5f, 5f).isEmpty())
        assertTrue(p.moveBy(5f, 5f).isEmpty())
    }

    @Test
    fun downAndFirstMoveTogether() {
        val p = planner()
        p.moveBy(10f, 0f)
        assertEquals(listOf(TouchOp(0, 500f, 1000f), TouchOp(2, 520f, 1000f)), p.moveBy(10f, 0f))
        assertEquals(listOf(TouchOp(2, 525f, 1000f)), p.moveBy(5f, 0f))
        assertEquals(listOf(TouchOp(1, 525f, 1000f)), p.end())
    }

    @Test
    fun endWithoutDownIsEmpty() {
        val p = planner()
        p.moveBy(3f, 3f)
        assertTrue(p.end().isEmpty())
        assertTrue(p.cancel().isEmpty())
    }

    @Test
    fun axisLockKeepsDominantAxis() {
        val p = planner(TouchpadSettings(speed = 1f, axisLock = true))
        assertEquals(listOf(TouchOp(0, 500f, 1000f), TouchOp(2, 500f, 1030f)), p.moveBy(10f, 30f))
        assertEquals(listOf(TouchOp(2, 500f, 1040f)), p.moveBy(50f, 10f))
    }

    @Test
    fun axisLockOffMovesBoth() {
        val p = planner()
        assertEquals(listOf(TouchOp(0, 500f, 1000f), TouchOp(2, 510f, 1030f)), p.moveBy(10f, 30f))
    }

    @Test
    fun clampLiftsAndRestartsFromCentre() {
        val p = planner(TouchpadSettings(speed = 1f, axisLock = true))
        p.moveBy(0f, 30f) // DOWN at centre, now y=1030
        val ops = p.moveBy(0f, 1500f) // target 2530, clamp 1999, remainder 531
        assertEquals(
            listOf(
                TouchOp(2, 500f, 1999f), TouchOp(1, 500f, 1999f),
                TouchOp(0, 500f, 1000f), TouchOp(2, 500f, 1531f),
            ),
            ops,
        )
        assertEquals(listOf(TouchOp(1, 500f, 1531f)), p.end())
    }

    @Test
    fun reverseFlags() {
        val p = planner(TouchpadSettings(speed = 2f, axisLock = false, reverseHorizontal = true, reverseVertical = true))
        assertEquals(listOf(TouchOp(0, 500f, 1000f), TouchOp(2, 480f, 980f)), p.moveBy(10f, 10f))
    }

    @Test
    fun cancelAfterDownEmitsUp() {
        val p = planner()
        p.moveBy(30f, 0f)
        assertEquals(listOf(TouchOp(1, 530f, 1000f)), p.cancel())
    }

    @Test
    fun clampRemainderBelowSlopOnlyLifts() {
        val p = planner(TouchpadSettings(speed = 1f, axisLock = true))
        p.moveBy(0f, 30f) // y=1030
        // target 2009, clamp 1999, remainder 10 < slop 20
        assertEquals(listOf(TouchOp(2, 500f, 1999f), TouchOp(1, 500f, 1999f)), p.moveBy(0f, 979f))
        assertTrue(p.end().isEmpty())
    }

    @Test
    fun horizontalClamp() {
        val p = planner(TouchpadSettings(speed = 1f, axisLock = true))
        p.moveBy(30f, 0f) // x=530
        assertEquals(
            listOf(TouchOp(2, 999f, 1000f), TouchOp(1, 999f, 1000f), TouchOp(0, 500f, 1000f), TouchOp(2, 531f, 1000f)),
            p.moveBy(500f, 0f),
        )
    }
}
