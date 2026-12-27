package com.voxvoltera.rearpad.wake

import com.voxvoltera.rearpad.gesture.TouchAction
import com.voxvoltera.rearpad.gesture.TouchSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EvdevReaderTest {
    private val node = TouchNode("/dev/input/event13", AxisRange(0, 17295), AxisRange(0, 20367))
    private var clock = 5000L
    private val p = EvdevParser(node, 1080, 1272) { clock }
    private var t = 1000L

    private fun rec(type: Int, code: Int, value: Int): ByteArray =
        ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(t / 1000).putLong(t % 1000 * 1000)
            .putShort(type.toShort()).putShort(code.toShort()).putInt(value).array()

    private fun feed(vararg e: Triple<Int, Int, Int>): List<TouchSample> =
        e.flatMap { p.feed(rec(it.first, it.second, it.third), 24) }

    private fun slot(n: Int) = Triple(3, 0x2f, n)
    private fun track(id: Int) = Triple(3, 0x39, id)
    private fun x(v: Int) = Triple(3, 0x35, v)
    private fun y(v: Int) = Triple(3, 0x36, v)
    private val syn = Triple(0, 0, 0)

    @Test fun singleFingerDownMoveUp() {
        val down = feed(slot(0), track(7), x(0), y(0), syn)
        assertEquals(listOf(TouchAction.DOWN), down.map { it.action })
        assertEquals(5000L, down[0].timeMs) // the clock, not the record's 1000
        val move = feed(x(17295), y(20367), syn)
        assertEquals(TouchAction.MOVE, move.single().action)
        assertEquals(1079f, move[0].pointers[0].x, 0.01f)
        assertEquals(1271f, move[0].pointers[0].y, 0.01f)
        val up = feed(track(-1), syn)
        assertEquals(TouchAction.UP, up.single().action)
        assertEquals(1, up[0].pointers.size)
        assertEquals(0, up[0].actionPointerId)
    }

    @Test fun secondFingerDownAndUp() {
        feed(slot(0), track(1), x(100), y(100), syn)
        val d = feed(slot(1), track(2), x(200), y(300), syn).single()
        assertEquals(TouchAction.POINTER_DOWN, d.action)
        assertEquals(1, d.actionPointerId)
        assertEquals(listOf(0, 1), d.pointers.map { it.id })
        val u = feed(track(-1), syn).single()
        assertEquals(TouchAction.POINTER_UP, u.action)
        assertEquals(1, u.actionPointerId)
        assertEquals(2, u.pointers.size) // includes the lifting pointer
        feed(slot(0), track(-1), syn).single().let { assertEquals(TouchAction.UP, it.action) }
    }

    @Test fun slotReusedAfterRelease() {
        feed(slot(0), track(1), x(1), y(1), syn)
        feed(track(-1), syn)
        val d = feed(track(5), x(50), y(50), syn).single()
        assertEquals(TouchAction.DOWN, d.action)
        assertEquals(0, d.actionPointerId)
    }

    @Test fun synOnlyFrameEmitsNothing() {
        assertTrue(feed(syn).isEmpty())
        feed(slot(0), track(1), x(1), y(1), syn)
        assertTrue(feed(syn).isEmpty())
    }

    @Test fun scalingMapsMinMaxToPixelEdges() {
        val a = feed(slot(0), track(1), x(0), y(0), syn).single().pointers[0]
        assertEquals(0f, a.x, 0.01f); assertEquals(0f, a.y, 0.01f)
        val b = feed(x(8647), syn).single().pointers[0] // about half of 17295
        assertEquals(539.5f, b.x, 1f)
    }

    @Test fun recordSplitAcrossReads() {
        val bytes = rec(3, 0x39, 3) + rec(3, 0x35, 10) + rec(3, 0x36, 10) + rec(0, 0, 0)
        val out = p.feed(bytes, 30) + p.feed(bytes.copyOfRange(30, bytes.size), bytes.size - 30)
        assertEquals(TouchAction.DOWN, out.single().action)
    }

    @Test fun parsesGeteventP() {
        val text = """
            add device 1: /dev/input/event0
              name:     "gpio-keys"
            add device 2: /dev/input/event13
              name:     "fts_ts"
              events:
                ABS (0003): 0035  : value 0, min 0, max 17295, fuzz 0, flat 0, resolution 0
                            0036  : value 0, min 0, max 20367, fuzz 0, flat 0, resolution 0
        """.trimIndent()
        val n = parseGeteventP(text, "fts_ts")
        assertNotNull(n)
        assertEquals("/dev/input/event13", n!!.path)
        assertEquals(20367, n.y.max)
    }

    @Test fun samplesUseTheInjectedClockPerRead() {
        clock = 7777L
        assertEquals(7777L, feed(slot(0), track(1), x(1), y(1), syn).single().timeMs)
        clock = 8888L
        assertEquals(8888L, feed(x(900), syn).single().timeMs)
    }

    @Test fun synDroppedCancelsAndDiscardsUntilNextReport() {
        feed(slot(0), track(1), x(1), y(1), syn)
        val c = feed(Triple(0, 3, 0)).single()
        assertEquals(TouchAction.CANCEL, c.action)
        assertTrue(feed(slot(0), x(500), syn).isEmpty()) // discarded frame
        val d = feed(slot(0), track(2), x(5), y(5), syn).single() // slot is free again
        assertEquals(TouchAction.DOWN, d.action)
    }

    @Test fun twoLandAndTwoLiftInOneFrame() {
        val down = feed(slot(0), track(1), x(1), y(1), slot(1), track(2), x(2), y(2), syn)
        assertEquals(listOf(TouchAction.DOWN, TouchAction.POINTER_DOWN), down.map { it.action })
        val up = feed(slot(0), track(-1), slot(1), track(-1), syn)
        assertEquals(listOf(TouchAction.POINTER_UP, TouchAction.UP), up.map { it.action })
        assertEquals(listOf(0, 1), up.map { it.actionPointerId })
    }

    @Test fun landAndLiftInOneFrameLeavesNothingDown() {
        val out = feed(slot(0), track(1), x(1), y(1), track(-1), syn)
        assertEquals(listOf(TouchAction.DOWN, TouchAction.UP), out.map { it.action })
        assertEquals(TouchAction.DOWN, feed(track(2), x(3), y(3), syn).single().action) // not stuck
    }

    @Test fun malformedGeteventText() {
        assertNull(parseGeteventP("", "fts_ts"))
        assertNull(parseGeteventP("add device 1: /dev/input/event0\n  name:     \"fts_ts\"\n", "fts_ts")) // no axes
        assertNull(parseGeteventP("add device 1: /dev/input/event0\n  name:     \"other\"\n", "fts_ts"))
    }
}
