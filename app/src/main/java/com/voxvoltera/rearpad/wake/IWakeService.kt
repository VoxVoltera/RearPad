package com.voxvoltera.rearpad.wake

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel

// Hand-written equivalent of the AIDL stub, so the project has no Java sources.
interface IWakeService : IInterface {
    fun wakeDisplay(displayId: Int): Int
    fun injectTouch(action: Int, x: Float, y: Float, downTime: Long): Boolean
    fun mouseOpen(): Boolean
    fun mouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int, hwheel: Int): Boolean
    fun mouseClose()
    fun startTouchStream(callback: IBinder, width: Int, height: Int): Boolean
    fun stopTouchStream()
    fun destroy()

    abstract class Stub : Binder(), IWakeService {
        init {
            attachInterface(this, DESCRIPTOR)
        }

        override fun asBinder(): IBinder = this

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            when (code) {
                INTERFACE_TRANSACTION -> {
                    reply?.writeString(DESCRIPTOR)
                    return true
                }
                TRANSACTION_WAKE_DISPLAY -> {
                    data.enforceInterface(DESCRIPTOR)
                    val result = wakeDisplay(data.readInt())
                    reply?.writeNoException()
                    reply?.writeInt(result)
                    return true
                }
                TRANSACTION_INJECT_TOUCH -> {
                    data.enforceInterface(DESCRIPTOR)
                    val ok = injectTouch(data.readInt(), data.readFloat(), data.readFloat(), data.readLong())
                    reply?.writeNoException()
                    reply?.writeInt(if (ok) 1 else 0)
                    return true
                }
                TRANSACTION_MOUSE_OPEN -> {
                    data.enforceInterface(DESCRIPTOR)
                    val ok = mouseOpen()
                    reply?.writeNoException()
                    reply?.writeInt(if (ok) 1 else 0)
                    return true
                }
                TRANSACTION_MOUSE_REPORT -> {
                    data.enforceInterface(DESCRIPTOR)
                    val ok = mouseReport(data.readInt(), data.readInt(), data.readInt(), data.readInt(), data.readInt())
                    reply?.writeNoException()
                    reply?.writeInt(if (ok) 1 else 0)
                    return true
                }
                TRANSACTION_MOUSE_CLOSE -> {
                    data.enforceInterface(DESCRIPTOR)
                    mouseClose()
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_START_TOUCH_STREAM -> {
                    data.enforceInterface(DESCRIPTOR)
                    val ok = startTouchStream(data.readStrongBinder(), data.readInt(), data.readInt())
                    reply?.writeNoException()
                    reply?.writeInt(if (ok) 1 else 0)
                    return true
                }
                TRANSACTION_STOP_TOUCH_STREAM -> {
                    data.enforceInterface(DESCRIPTOR)
                    stopTouchStream()
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_DESTROY -> {
                    data.enforceInterface(DESCRIPTOR)
                    reply?.writeNoException()
                    destroy()
                    return true
                }
            }
            return super.onTransact(code, data, reply, flags)
        }

        companion object {
            const val DESCRIPTOR = "com.voxvoltera.rearpad.IWakeService"
            const val TRANSACTION_WAKE_DISPLAY = IBinder.FIRST_CALL_TRANSACTION
            const val TRANSACTION_INJECT_TOUCH = IBinder.FIRST_CALL_TRANSACTION + 1
            const val TRANSACTION_MOUSE_OPEN = IBinder.FIRST_CALL_TRANSACTION + 2
            const val TRANSACTION_MOUSE_REPORT = IBinder.FIRST_CALL_TRANSACTION + 3
            const val TRANSACTION_MOUSE_CLOSE = IBinder.FIRST_CALL_TRANSACTION + 4
            const val TRANSACTION_START_TOUCH_STREAM = IBinder.FIRST_CALL_TRANSACTION + 5
            const val TRANSACTION_STOP_TOUCH_STREAM = IBinder.FIRST_CALL_TRANSACTION + 6
            const val TRANSACTION_DESTROY = 16777114

            fun asInterface(obj: IBinder?): IWakeService? {
                if (obj == null) return null
                (obj.queryLocalInterface(DESCRIPTOR) as? IWakeService)?.let { return it }
                return Proxy(obj)
            }
        }
    }

    class Proxy(private val remote: IBinder) : IWakeService {
        override fun asBinder(): IBinder = remote

        override fun wakeDisplay(displayId: Int): Int {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR)
                data.writeInt(displayId)
                remote.transact(Stub.TRANSACTION_WAKE_DISPLAY, data, reply, 0)
                reply.readException()
                return reply.readInt()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        // Writes the args, transacts, and returns the reply's int (or 0 when there is no reply int).
        private fun call(code: Int, readResult: Boolean, write: Parcel.() -> Unit): Int {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR)
                data.write()
                remote.transact(code, data, reply, 0)
                reply.readException()
                return if (readResult) reply.readInt() else 0
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun injectTouch(action: Int, x: Float, y: Float, downTime: Long): Boolean =
            call(Stub.TRANSACTION_INJECT_TOUCH, true) {
                writeInt(action); writeFloat(x); writeFloat(y); writeLong(downTime)
            } != 0

        override fun mouseOpen(): Boolean = call(Stub.TRANSACTION_MOUSE_OPEN, true) {} != 0

        override fun mouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int, hwheel: Int): Boolean =
            call(Stub.TRANSACTION_MOUSE_REPORT, true) {
                writeInt(buttons); writeInt(dx); writeInt(dy); writeInt(wheel); writeInt(hwheel)
            } != 0

        override fun mouseClose() {
            call(Stub.TRANSACTION_MOUSE_CLOSE, false) {}
        }

        override fun startTouchStream(callback: IBinder, width: Int, height: Int): Boolean =
            call(Stub.TRANSACTION_START_TOUCH_STREAM, true) {
                writeStrongBinder(callback); writeInt(width); writeInt(height)
            } != 0

        override fun stopTouchStream() {
            call(Stub.TRANSACTION_STOP_TOUCH_STREAM, false) {}
        }

        override fun destroy() {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR)
                remote.transact(Stub.TRANSACTION_DESTROY, data, reply, 0)
                reply.readException()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }
}
