package com.voxvoltera.rearpad.wake

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

// Runs in Shizuku's shell-uid process, so `input` and input injection are allowed.
class WakeUserService : IWakeService.Stub() {
    private val mouse = UhidMouse()

    private val injectTarget: Pair<Any, java.lang.reflect.Method>? by lazy {
        // Same route as scrcpy: InputManagerGlobal on Android 14+, InputManager before.
        runCatching {
            val cls = Class.forName("android.hardware.input.InputManagerGlobal")
            val inst = cls.getMethod("getInstance").invoke(null)!!
            inst to cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private val setDisplayId by lazy {
        runCatching { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }.getOrNull()
    }

    override fun wakeDisplay(displayId: Int): Int {
        val process = ProcessBuilder("input", "-d", displayId.toString(), "keyevent", "KEYCODE_WAKEUP")
            .redirectErrorStream(true)
            .redirectOutput(File("/dev/null"))
            .start()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return -1
        }
        return process.exitValue()
    }

    override fun injectTouch(action: Int, x: Float, y: Float, downTime: Long): Boolean {
        val (target, method) = injectTarget ?: return false
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x; this.y = y; pressure = 1f; size = 1f
        })
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        return try {
            setDisplayId?.invoke(event, 0)
            method.invoke(target, event, 0) as? Boolean ?: false // mode 0 = async
        } catch (_: Exception) {
            false
        } finally {
            event.recycle()
        }
    }

    override fun mouseOpen(): Boolean = mouse.open()

    override fun mouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int, hwheel: Int): Boolean =
        mouse.report(buttons, dx, dy, wheel, hwheel)

    override fun mouseClose() = mouse.close()

    private var reader: EvdevReader? = null // guarded by this
    private var streamCallback: Pair<IBinder, IBinder.DeathRecipient>? = null // guarded by this

    @Synchronized
    override fun startTouchStream(callback: IBinder, width: Int, height: Int): Boolean {
        stopTouchStream()
        val node = runCatching {
            val p = ProcessBuilder("getevent", "-p").redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            p.waitFor()
            parseGeteventP(text, COVER_TOUCH_NAME)
        }.getOrNull()
        if (node == null) {
            Log.w(TAG, "touch stream: no input node named $COVER_TOUCH_NAME")
            return false
        }
        val cb = ITouchCallback.Stub.asInterface(callback)
        var self: EvdevReader? = null
        val r = EvdevReader(node, width, height, { s ->
            try { cb.onFrame(s) } catch (_: Exception) { stopFromReader(self) } // dead binder: the death recipient also fires
        }, { why ->
            Log.w(TAG, "touch stream ended: $why")
            runCatching { cb.onFrame(null) }
        })
        self = r
        val grab = try {
            r.start()
        } catch (e: Exception) {
            Log.w(TAG, "touch stream: cannot open ${node.path}", e)
            return false
        }
        val death = IBinder.DeathRecipient { Log.i(TAG, "touch callback died"); stopTouchStream() }
        try {
            callback.linkToDeath(death, 0)
        } catch (_: Exception) {
            r.stop()
            return false
        }
        reader = r
        streamCallback = callback to death
        Log.i(TAG, "touch stream started: ${node.path} x=${node.x.min}..${node.x.max} y=${node.y.min}..${node.y.max} " +
            "-> ${width}x$height, $grab")
        return true
    }

    // The reader thread can't join itself; and a stale reader must not stop a newer stream.
    private fun stopFromReader(r: EvdevReader?) = Thread { synchronized(this) { if (reader === r) stopTouchStream() } }.start()

    @Synchronized
    override fun stopTouchStream() {
        streamCallback?.let { (b, d) -> runCatching { b.unlinkToDeath(d, 0) } }
        streamCallback = null
        reader?.stop()
        reader = null
    }

    override fun destroy() {
        stopTouchStream()
        mouse.close()
        exitProcess(0)
    }

    private companion object {
        const val TAG = "Rearpad"
        const val COVER_TOUCH_NAME = "fts_ts"
    }
}
