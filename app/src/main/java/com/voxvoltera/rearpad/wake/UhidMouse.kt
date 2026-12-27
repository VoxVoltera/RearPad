package com.voxvoltera.rearpad.wake

import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Virtual HID mouse via /dev/uhid (writable by the shell uid). Closing the fd destroys the device.
class UhidMouse {
    private var out: FileOutputStream? = null

    @Synchronized
    fun open(): Boolean {
        if (out != null) return true
        val stream = try { FileOutputStream("/dev/uhid") } catch (_: Exception) { return false }
        val ev = event(UHID_CREATE2)
        ev.position(4)
        ev.put("Rearpad Mouse".toByteArray())
        ev.position(4 + 128 + 64)
        ev.put("rearpad-mouse".toByteArray()) // uniq
        ev.position(4 + 256)
        ev.putShort(DESCRIPTOR.size.toShort())
        ev.putShort(BUS_VIRTUAL.toShort())
        ev.putInt(0x1d6b); ev.putInt(0x0104); ev.putInt(1); ev.putInt(0) // vendor, product, version, country
        ev.put(DESCRIPTOR)
        return try {
            stream.write(ev.array())
            out = stream
            true
        } catch (_: Exception) {
            runCatching { stream.close() }
            false
        }
    }

    // Deltas beyond a signed byte are split across several reports; buttons repeat on each.
    @Synchronized
    fun report(buttons: Int, dx: Int, dy: Int, wheel: Int, hwheel: Int): Boolean {
        val stream = out ?: return false
        var x = dx; var y = dy; var w = wheel; var h = hwheel
        try {
            do {
                val cx = x.coerceIn(-127, 127); val cy = y.coerceIn(-127, 127)
                val cw = w.coerceIn(-127, 127); val ch = h.coerceIn(-127, 127)
                x -= cx; y -= cy; w -= cw; h -= ch
                val ev = event(UHID_INPUT2)
                ev.position(4)
                ev.putShort(5)
                ev.put((buttons and 7).toByte()).put(cx.toByte()).put(cy.toByte()).put(cw.toByte()).put(ch.toByte())
                stream.write(ev.array())
            } while (x != 0 || y != 0 || w != 0 || h != 0)
        } catch (_: Exception) {
            return false
        }
        return true
    }

    @Synchronized
    fun close() {
        val stream = out ?: return
        out = null
        runCatching { stream.write(event(UHID_DESTROY).array()) }
        runCatching { stream.close() }
    }

    private fun event(type: Int): ByteBuffer =
        ByteBuffer.allocate(EVENT_SIZE).order(ByteOrder.LITTLE_ENDIAN).putInt(type)

    private companion object {
        const val UHID_DESTROY = 1
        const val UHID_CREATE2 = 11
        const val UHID_INPUT2 = 12
        const val BUS_VIRTUAL = 0x06
        const val EVENT_SIZE = 4380

        // 3 buttons, X/Y/wheel relative 8-bit, then AC Pan (horizontal) 8-bit.
        val DESCRIPTOR = byteArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x09, 0x01, 0xA1.toByte(), 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x03, 0x75, 0x01, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(), 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81.toByte(), 0x25, 0x7F, 0x75, 0x08, 0x95.toByte(), 0x03, 0x81.toByte(), 0x06,
            0x05, 0x0C, 0x0A, 0x38, 0x02, 0x95.toByte(), 0x01, 0x81.toByte(), 0x06,
            0xC0.toByte(), 0xC0.toByte(),
        )
    }
}
