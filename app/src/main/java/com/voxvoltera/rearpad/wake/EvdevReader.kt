package com.voxvoltera.rearpad.wake

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.voxvoltera.rearpad.gesture.Pointer
import com.voxvoltera.rearpad.gesture.TouchAction
import com.voxvoltera.rearpad.gesture.TouchSample
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AxisRange(val min: Int, val max: Int)

class TouchNode(val path: String, val x: AxisRange, val y: AxisRange)

// Finds `name` in the output of `getevent -p` (all devices); /proc/bus/input/devices is not readable by the shell uid.
fun parseGeteventP(text: String, name: String): TouchNode? {
    for (block in text.split("add device ").drop(1)) {
        if (!Regex("""name:\s+"${Regex.escape(name)}"""").containsMatchIn(block)) continue
        val path = block.substringBefore('\n').substringAfter(": ").trim()
        fun axis(code: String, label: String): AxisRange? =
            Regex("""(?:$code|$label)\s*:.*min (-?\d+), max (-?\d+)""").find(block)
                ?.let { AxisRange(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        return TouchNode(
            path,
            axis("0035", "ABS_MT_POSITION_X") ?: return null,
            axis("0036", "ABS_MT_POSITION_Y") ?: return null,
        )
    }
    return null
}

// Multitouch type B state machine: events in, TouchSamples out at each SYN_REPORT.
// Coordinates are scaled to 0..width-1 / 0..height-1 and NOT mirrored. Pointer ids are slot numbers.
// Assumes the sensor's axes already match the display's portrait orientation (display rotation 0).
// feed() stamps samples with `clock` (uptime ms), not the record time: raw evdev fds use CLOCK_REALTIME, but the
// recognizer's timers run on SystemClock.uptimeMillis().
class EvdevParser(
    private val node: TouchNode,
    private val width: Int,
    private val height: Int,
    private val clock: () -> Long = { android.os.SystemClock.uptimeMillis() },
) {
    private class Slot { var active = false; var x = 0; var y = 0; var moved = false }

    private val slots = Array(MAX_SLOTS) { Slot() }
    private var slot = 0
    private val ops = ArrayList<Pair<Int, Boolean>>() // slot to isDown, in arrival order this frame
    private val carry = ByteBuffer.allocate(RECORD).order(ByteOrder.LITTLE_ENDIAN)

    // Accepts any chunking of the byte stream.
    fun feed(bytes: ByteArray, len: Int): List<TouchSample> {
        val out = ArrayList<TouchSample>()
        val now = clock()
        val b = ByteBuffer.wrap(bytes, 0, len).order(ByteOrder.LITTLE_ENDIAN)
        while (b.hasRemaining()) {
            carry.put(b.get())
            if (!carry.hasRemaining()) {
                carry.flip()
                carry.getLong(); carry.getLong() // record timestamp: wrong clock, see class comment
                val type = carry.getShort().toInt() and 0xffff
                val code = carry.getShort().toInt() and 0xffff
                out += event(now, type, code, carry.getInt())
                carry.clear()
            }
        }
        return out
    }

    fun event(timeMs: Long, type: Int, code: Int, value: Int): List<TouchSample> {
        if (type == EV_SYN) {
            if (code == SYN_DROPPED) return dropAll(timeMs)
            if (code != SYN_REPORT) return emptyList()
            if (dropping) { dropping = false; return emptyList() } // the frame that follows SYN_DROPPED is discarded
            return flush(timeMs)
        }
        if (type != EV_ABS || dropping) return emptyList()
        when (code) {
            ABS_MT_SLOT -> slot = value
            ABS_MT_TRACKING_ID -> if (slot in slots.indices) {
                val s = slots[slot]
                val now = ops.lastOrNull { it.first == slot }?.second ?: s.active // includes ops pending in this frame
                if (value < 0 && now) ops += slot to false
                else if (value >= 0 && !now) ops += slot to true
            }
            ABS_MT_POSITION_X -> if (slot in slots.indices) slots[slot].let { it.x = value; it.moved = true }
            ABS_MT_POSITION_Y -> if (slot in slots.indices) slots[slot].let { it.y = value; it.moved = true }
        }
        return emptyList()
    }

    private fun scale(v: Int, a: AxisRange, size: Int): Float =
        ((v - a.min).toFloat() * (size - 1) / (a.max - a.min)).coerceIn(0f, (size - 1).toFloat())

    private fun pointers() =
        down.map {
            Pointer(it, scale(slots[it].x, node.x, width), scale(slots[it].y, node.y, height))
        }

    private var dropping = false

    // Kernel buffer overflow: cancel what is down, forget everything, ignore events up to the next SYN_REPORT.
    private fun dropAll(t: Long): List<TouchSample> {
        val out = if (down.isEmpty()) emptyList() else listOf(TouchSample(TouchAction.CANCEL, t, pointers(), down.first()))
        ops.clear(); down.clear()
        slots.forEach { it.active = false; it.moved = false }
        dropping = true
        return out
    }

    private val down = sortedSetOf<Int>() // slots currently touching, as reported to the consumer

    private fun flush(t: Long): List<TouchSample> {
        val out = ArrayList<TouchSample>()
        val changed = HashSet<Int>()
        for ((i, isDown) in ops) {
            changed += i
            if (isDown) {
                slots[i].active = true
                down += i
                out += TouchSample(if (down.size == 1) TouchAction.DOWN else TouchAction.POINTER_DOWN, t, pointers(), i)
            } else {
                out += TouchSample(if (down.size == 1) TouchAction.UP else TouchAction.POINTER_UP, t, pointers(), i)
                down -= i
                slots[i].active = false
            }
        }
        ops.clear()
        if (down.any { it !in changed && slots[it].moved }) out += TouchSample(TouchAction.MOVE, t, pointers(), down.first())
        slots.forEach { it.moved = false }
        return out
    }

    companion object {
        const val RECORD = 24
        private const val MAX_SLOTS = 16
        private const val EV_SYN = 0
        private const val EV_ABS = 3
        private const val SYN_REPORT = 0
        private const val SYN_DROPPED = 3
        private const val ABS_MT_SLOT = 0x2f
        private const val ABS_MT_POSITION_X = 0x35
        private const val ABS_MT_POSITION_Y = 0x36
        private const val ABS_MT_TRACKING_ID = 0x39
    }
}

// Reads one evdev node on its own thread until stop(). Shell-process only (uses Os directly).
class EvdevReader(
    private val node: TouchNode,
    width: Int,
    height: Int,
    private val onSample: (TouchSample) -> Unit,
    private val onEnd: (String) -> Unit, // read failed; not called after stop()
) {
    private val parser = EvdevParser(node, width, height)
    @Volatile private var running = true
    private var thread: Thread? = null

    // Opens the node and tries to grab it; returns a description of the grab result, or throws if it can't be opened.
    fun start(): String {
        val fd = Os.open(node.path, OsConstants.O_RDONLY, 0)
        val grab = grab(fd)
        thread = Thread({ loop(fd) }, "rearpad-evdev").apply { isDaemon = true; start() }
        return grab
    }

    fun stop() {
        running = false
        thread?.join(1_000) // the thread closes the fd (which also releases the grab)
    }

    private fun loop(fd: FileDescriptor) {
        val buf = ByteArray(RECORD_BATCH * EvdevParser.RECORD)
        try {
            val poll = arrayOf(StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() })
            while (running) {
                if (Os.poll(poll, POLL_MS) == 0) continue
                val n = Os.read(fd, buf, 0, buf.size)
                if (n <= 0) throw ErrnoException("read", OsConstants.ENODEV)
                parser.feed(buf, n).forEach(onSample)
            }
        } catch (e: Exception) {
            if (running) { running = false; onEnd(e.toString()) }
        } finally {
            runCatching { Os.close(fd) }
        }
    }

    private fun grab(fd: FileDescriptor): String = try {
        // Hidden libcore ioctlInt(fd, cmd) passes a pointer to an int; EVIOCGRAB treats any non-zero argument as "grab".
        val os = Class.forName("libcore.io.Libcore").getField("os").get(null)!!
        os.javaClass.getMethod("ioctlInt", FileDescriptor::class.java, Int::class.javaPrimitiveType).invoke(os, fd, EVIOCGRAB)
        "grabbed"
    } catch (e: Throwable) {
        "grab failed: ${e.cause ?: e}"
    }

    companion object {
        private const val EVIOCGRAB = 0x40044590
        private const val RECORD_BATCH = 64
        private const val POLL_MS = 200
    }
}
