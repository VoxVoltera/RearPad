package com.voxvoltera.rearpad.gesture

import com.voxvoltera.rearpad.model.GestureType
import org.junit.Assert.assertEquals
import org.junit.Test

class GestureRecognizerTest {
    private val cfg = RecognizerConfig(1080f, 1272f, 24f, 0.05f, doubleTapEnabled = false)

    private fun rec(doubleTap: Boolean = false) = GestureRecognizer(cfg.copy(doubleTapEnabled = doubleTap))

    private fun p(id: Int, x: Float, y: Float) = Pointer(id, x, y)

    private fun s(action: TouchAction, t: Long, actionId: Int, vararg pts: Pointer) =
        TouchSample(action, t, pts.toList(), actionId)

    private fun down(t: Long, x: Float, y: Float) = s(TouchAction.DOWN, t, 0, p(0, x, y))
    private fun move(t: Long, x: Float, y: Float) = s(TouchAction.MOVE, t, 0, p(0, x, y))
    private fun up(t: Long, x: Float, y: Float) = s(TouchAction.UP, t, 0, p(0, x, y))

    private fun pdown(t: Long, x0: Float, y0: Float, x1: Float, y1: Float) =
        s(TouchAction.POINTER_DOWN, t, 1, p(0, x0, y0), p(1, x1, y1))

    private fun pmove(t: Long, x0: Float, y0: Float, x1: Float, y1: Float) =
        s(TouchAction.MOVE, t, 0, p(0, x0, y0), p(1, x1, y1))

    private fun pup(t: Long, x0: Float, y0: Float, x1: Float, y1: Float, actionId: Int) =
        s(TouchAction.POINTER_UP, t, actionId, p(0, x0, y0), p(1, x1, y1))

    @Test
    fun tapFiresImmediatelyWithoutDoubleTap() {
        val r = rec()
        assertEquals(emptyList<GestureEvent>(), r.onTouch(down(0, 500f, 600f)))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TAP)), r.onTouch(up(120, 505f, 603f)))
    }

    @Test
    fun tinyMoveIsStillTap() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(move(50, 520f, 600f)))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TAP)), r.onTouch(up(200, 520f, 600f)))
    }

    @Test
    fun slowTapIsNothing() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(350, 500f, 600f)))
    }

    @Test
    fun tapDeferredWhenDoubleTapEnabled() {
        val r = rec(doubleTap = true)
        r.onTouch(down(0, 500f, 600f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(100, 500f, 600f)))
        assertEquals(400L, r.nextDeadlineMs())
        assertEquals(listOf(GestureEvent.Fired(GestureType.TAP)), r.onTime(400))
    }

    @Test
    fun doubleTap() {
        val r = rec(doubleTap = true)
        val all = mutableListOf<GestureEvent>()
        all += r.onTouch(down(0, 500f, 600f))
        all += r.onTouch(up(100, 500f, 600f))
        all += r.onTouch(down(200, 505f, 600f))
        all += r.onTouch(up(260, 505f, 600f))
        all += r.onTime(1000)
        assertEquals(listOf(GestureEvent.Fired(GestureType.DOUBLE_TAP)), all)
    }

    @Test
    fun doubleTapTooFarApartIsTwoTaps() {
        val r = rec(doubleTap = true)
        assertEquals(emptyList<GestureEvent>(), r.onTouch(down(0, 500f, 600f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(100, 500f, 600f)))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TAP)), r.onTouch(down(200, 700f, 600f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(260, 700f, 600f)))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TAP)), r.onTime(560))
    }

    @Test
    fun longPress() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        assertEquals(500L, r.nextDeadlineMs())
        assertEquals(listOf(GestureEvent.Fired(GestureType.LONG_PRESS)), r.onTime(500))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(600, 500f, 600f)))
    }

    @Test
    fun slowDragIsScrollNotLongPress() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        assertEquals(listOf(GestureEvent.ScrollStart(0f, -40f)), r.onTouch(move(100, 500f, 560f)))
        assertEquals(emptyList<GestureEvent>(), r.onTime(600))
    }

    @Test
    fun scrollStream() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(move(100, 500f, 560f))
        assertEquals(listOf(GestureEvent.ScrollBy(0f, 10f)), r.onTouch(move(200, 500f, 570f)))
        assertEquals(listOf(GestureEvent.ScrollEnd), r.onTouch(up(300, 500f, 570f)))
    }

    @Test
    fun secondFingerDuringScrollIsIgnored() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        assertEquals(listOf(GestureEvent.ScrollStart(0f, -40f)), r.onTouch(move(100, 500f, 560f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pdown(150, 500f, 560f, 900f, 600f)))
        val events = mutableListOf<GestureEvent>()
        events += r.onTouch(pmove(200, 500f, 760f, 900f, 800f))
        events += r.onTouch(pup(250, 500f, 760f, 900f, 800f, actionId = 1))
        events += r.onTouch(move(300, 500f, 770f))
        assertEquals(listOf(GestureEvent.ScrollBy(0f, 200f), GestureEvent.ScrollBy(0f, 10f)), events)
    }

    @Test
    fun twoFingerSwipeUp() {
        val r = rec()
        assertEquals(emptyList<GestureEvent>(), r.onTouch(down(0, 400f, 800f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pdown(10, 400f, 800f, 700f, 800f)))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TWO_FINGER_UP)), r.onTouch(pmove(100, 400f, 650f, 700f, 650f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pmove(150, 400f, 600f, 700f, 600f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pup(200, 400f, 600f, 700f, 600f, actionId = 0)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(s(TouchAction.UP, 210, 1, p(1, 700f, 600f))))
    }

    @Test
    fun twoFingerSwipeRightDominantAxis() {
        val r = rec()
        r.onTouch(down(0, 400f, 800f))
        r.onTouch(pdown(10, 400f, 800f, 700f, 800f))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TWO_FINGER_RIGHT)), r.onTouch(pmove(100, 550f, 840f, 850f, 840f)))
    }

    @Test
    fun firstFingerLiftsFirstInTwoFinger() {
        val r = rec()
        r.onTouch(down(0, 400f, 800f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pdown(10, 400f, 800f, 700f, 800f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pup(20, 400f, 800f, 700f, 800f, actionId = 0)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(s(TouchAction.MOVE, 100, 1, p(1, 900f, 800f))))
    }

    @Test
    fun edgeSwipeLeft() {
        val r = rec()
        r.onTouch(down(0, 20f, 600f))
        assertEquals(listOf(GestureEvent.Fired(GestureType.EDGE_LEFT)), r.onTouch(move(100, 150f, 600f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(move(150, 300f, 600f)))
    }

    @Test
    fun edgeSwipeAlongEdgeDoesNothing() {
        val r = rec()
        r.onTouch(down(0, 20f, 600f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(move(100, 30f, 900f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(200, 30f, 900f)))
    }

    @Test
    fun edgeTopAndBottom() {
        val top = rec()
        top.onTouch(down(0, 500f, 20f))
        assertEquals(listOf(GestureEvent.Fired(GestureType.EDGE_TOP)), top.onTouch(move(100, 500f, 170f)))

        val bottom = rec()
        bottom.onTouch(down(0, 500f, 1260f))
        assertEquals(listOf(GestureEvent.Fired(GestureType.EDGE_BOTTOM)), bottom.onTouch(move(100, 500f, 1110f)))
    }

    @Test
    fun cancelEndsScroll() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(move(100, 500f, 560f))
        assertEquals(listOf(GestureEvent.ScrollEnd), r.onTouch(s(TouchAction.CANCEL, 150, 0, p(0, 500f, 560f))))
    }

    @Test
    fun downDuringScrollEndsScroll() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(move(100, 500f, 560f))
        assertEquals(listOf(GestureEvent.ScrollEnd), r.onTouch(down(300, 500f, 400f)))
    }

    @Test
    fun resetDuringScrollEndsScroll() {
        val r = rec()
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(move(100, 500f, 560f))
        assertEquals(listOf(GestureEvent.ScrollEnd), r.reset())
        assertEquals(emptyList<GestureEvent>(), r.reset())
    }

    @Test
    fun cancelFlushesPendingTap() {
        val r = rec(doubleTap = true)
        r.onTouch(down(0, 500f, 600f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(100, 500f, 600f)))
        assertEquals(
            listOf(GestureEvent.Fired(GestureType.TAP)),
            r.onTouch(s(TouchAction.CANCEL, 150, 0, p(0, 500f, 600f))),
        )
        assertEquals(null, r.nextDeadlineMs())
    }

    @Test
    fun nonZeroPrimaryPointerIdScrolls() {
        val r = rec()
        r.onTouch(s(TouchAction.DOWN, 0, 3, p(3, 500f, 600f)))
        assertEquals(listOf(GestureEvent.ScrollStart(0f, -40f)), r.onTouch(s(TouchAction.MOVE, 100, 3, p(3, 500f, 560f))))
        assertEquals(listOf(GestureEvent.ScrollBy(0f, 10f)), r.onTouch(s(TouchAction.MOVE, 200, 3, p(3, 500f, 570f))))
        assertEquals(listOf(GestureEvent.ScrollEnd), r.onTouch(s(TouchAction.UP, 300, 3, p(3, 500f, 570f))))
    }

    @Test
    fun secondTouchHeldPastTapWindowStillDoubleTaps() {
        val r = rec(doubleTap = true)
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(up(100, 500f, 600f))
        r.onTouch(down(200, 505f, 600f))
        assertEquals(700L, r.nextDeadlineMs())
        assertEquals(emptyList<GestureEvent>(), r.onTime(400))
        assertEquals(listOf(GestureEvent.Fired(GestureType.DOUBLE_TAP)), r.onTouch(up(450, 505f, 600f)))
    }

    // ---- Revision 2 ----
    private fun rec2(
        double: Boolean = false, triple: Boolean = false, trackpad: Boolean = false,
        l: Float = 0f, r: Float = 0f, tp: Float = 0f, b: Float = 0f,
    ) = GestureRecognizer(
        cfg.copy(
            doubleTapEnabled = double, tripleTapEnabled = triple, trackpad = trackpad,
            deadLeft = l, deadRight = r, deadTop = tp, deadBottom = b,
        ),
    )

    private fun tap(r: GestureRecognizer, t: Long, x: Float = 500f, y: Float = 600f): List<GestureEvent> {
        r.onTouch(down(t, x, y))
        return r.onTouch(up(t + 50, x, y))
    }

    @Test
    fun tripleTap() {
        val r = rec2(double = true, triple = true)
        assertEquals(emptyList<GestureEvent>(), tap(r, 0))
        assertEquals(emptyList<GestureEvent>(), tap(r, 200))
        assertEquals(550L, r.nextDeadlineMs())
        assertEquals(listOf(GestureEvent.Fired(GestureType.TRIPLE_TAP)), tap(r, 400, 540f))
        assertEquals(null, r.nextDeadlineMs())
    }

    @Test
    fun doubleTapDeferredWhenTripleEnabled() {
        val r = rec2(double = true, triple = true)
        tap(r, 0)
        assertEquals(emptyList<GestureEvent>(), tap(r, 200))
        assertEquals(emptyList<GestureEvent>(), r.onTime(400))
        assertEquals(listOf(GestureEvent.Fired(GestureType.DOUBLE_TAP)), r.onTime(550))
    }

    @Test
    fun tripleOnlyTwoTapsEmitTwoTaps() {
        val r = rec2(triple = true)
        tap(r, 0)
        tap(r, 200)
        assertEquals(
            listOf(GestureEvent.Fired(GestureType.TAP), GestureEvent.Fired(GestureType.TAP)),
            r.onTime(550),
        )
    }

    @Test
    fun trackpadClickWaitsForTripleWindow() {
        val r = rec2(triple = true, trackpad = true)
        assertEquals(emptyList<GestureEvent>(), tap(r, 0))
        assertEquals(emptyList<GestureEvent>(), r.onTime(200))
        assertEquals(listOf(GestureEvent.Click), r.onTime(350))
    }

    @Test
    fun deadZoneTouchIgnored() {
        val r = rec2(l = 0.1f)
        assertEquals(emptyList<GestureEvent>(), r.onTouch(down(0, 50f, 600f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(move(10, 200f, 600f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(50, 200f, 600f)))
        assertEquals(listOf(GestureEvent.Fired(GestureType.TAP)), tap(r, 500, 500f))
    }

    @Test
    fun deadZoneTouchDoesNotBreakDoubleTap() {
        val r = rec2(double = true, l = 0.1f)
        val all = mutableListOf<GestureEvent>()
        all += tap(r, 0)
        all += r.onTouch(down(100, 50f, 600f)) // resting palm in the dead zone
        all += r.onTouch(up(150, 50f, 600f))
        all += tap(r, 200)
        all += r.onTime(1000)
        assertEquals(listOf(GestureEvent.Fired(GestureType.DOUBLE_TAP)), all)
    }

    @Test
    fun deadZoneSecondFingerIgnored() {
        val r = rec2(r = 0.1f)
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(pdown(10, 500f, 600f, 1050f, 600f))
        // still a one-finger gesture: moving the first finger scrolls, no two-finger swipe
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pmove(20, 500f, 600f, 1050f, 300f)))
        assertEquals(
            listOf(GestureEvent.ScrollStart(0f, -100f)),
            r.onTouch(pmove(30, 500f, 500f, 1050f, 300f)),
        )
    }

    @Test
    fun edgeStripStartsInsideDeadZone() {
        // dead zone 108px, strip 54px: edge is 108..162
        val r = rec2(l = 0.1f)
        r.onTouch(down(0, 120f, 600f))
        assertEquals(
            listOf(GestureEvent.Fired(GestureType.EDGE_LEFT)),
            r.onTouch(move(50, 120f + 4 * 24f + 5f, 600f)),
        )
        val r2 = rec2(l = 0.1f)
        r2.onTouch(down(0, 170f, 600f))
        assertEquals(
            listOf(GestureEvent.ScrollStart(30f, 0f)),
            r2.onTouch(move(50, 200f, 600f)),
        )
    }

    @Test
    fun trackpadMoveGivesCursorBy() {
        val r = rec2(trackpad = true)
        r.onTouch(down(0, 500f, 600f))
        // only the part beyond the 24 px slop is sent, so the cursor doesn't jump by the slop distance
        val first = r.onTouch(move(10, 530f, 600f)).single() as GestureEvent.CursorBy
        assertEquals(6f, first.dx, 0.01f)
        assertEquals(0f, first.dy, 0.01f)
        assertEquals(listOf(GestureEvent.CursorBy(5f, -7f)), r.onTouch(move(20, 535f, 593f)))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(up(30, 535f, 593f)))
        assertEquals(emptyList<GestureEvent>(), r.reset())
    }

    @Test
    fun trackpadTapGivesClick() {
        val r = rec2(trackpad = true)
        assertEquals(listOf(GestureEvent.Click), tap(r, 0))
    }

    @Test
    fun trackpadTwoFingerGivesWheel() {
        val r = rec2(trackpad = true)
        r.onTouch(down(0, 500f, 600f))
        r.onTouch(pdown(10, 500f, 600f, 600f, 600f))
        assertEquals(emptyList<GestureEvent>(), r.onTouch(pmove(20, 500f, 610f, 600f, 610f)))
        assertEquals(listOf(GestureEvent.WheelBy(0f, 40f)), r.onTouch(pmove(30, 500f, 640f, 600f, 640f)))
        assertEquals(listOf(GestureEvent.WheelBy(0f, 10f)), r.onTouch(pmove(40, 500f, 650f, 600f, 650f)))
    }

    @Test
    fun trackpadEdgeSwipeStillFires() {
        val r = rec2(trackpad = true)
        r.onTouch(down(0, 10f, 600f))
        assertEquals(listOf(GestureEvent.Fired(GestureType.EDGE_LEFT)), r.onTouch(move(50, 120f, 600f)))
    }
}
