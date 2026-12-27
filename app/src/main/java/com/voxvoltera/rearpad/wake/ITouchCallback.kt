package com.voxvoltera.rearpad.wake

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import com.voxvoltera.rearpad.gesture.Pointer
import com.voxvoltera.rearpad.gesture.TouchAction
import com.voxvoltera.rearpad.gesture.TouchSample

// Hand-written oneway callback from the shell process to the app. A frame with action STREAM_ENDED means the reader died.
interface ITouchCallback : IInterface {
    fun onFrame(sample: TouchSample?) // null = stream ended

    abstract class Stub : Binder(), ITouchCallback {
        init {
            attachInterface(this, DESCRIPTOR)
        }

        override fun asBinder(): IBinder = this

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != TRANSACTION_ON_FRAME) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(DESCRIPTOR)
            val action = data.readInt()
            if (action < 0) {
                onFrame(null)
                return true
            }
            val actionId = data.readInt()
            val time = data.readLong()
            val pointers = List(data.readInt()) { Pointer(data.readInt(), data.readFloat(), data.readFloat()) }
            onFrame(TouchSample(TouchAction.entries[action], time, pointers, actionId))
            return true
        }

        companion object {
            const val DESCRIPTOR = "com.voxvoltera.rearpad.ITouchCallback"
            const val TRANSACTION_ON_FRAME = IBinder.FIRST_CALL_TRANSACTION

            fun asInterface(obj: IBinder): ITouchCallback = Proxy(obj)
        }
    }

    class Proxy(private val remote: IBinder) : ITouchCallback {
        override fun asBinder(): IBinder = remote

        override fun onFrame(sample: TouchSample?) {
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(Stub.DESCRIPTOR)
                if (sample == null) {
                    data.writeInt(-1)
                } else {
                    data.writeInt(sample.action.ordinal)
                    data.writeInt(sample.actionPointerId)
                    data.writeLong(sample.timeMs)
                    data.writeInt(sample.pointers.size)
                    for (p in sample.pointers) { data.writeInt(p.id); data.writeFloat(p.x); data.writeFloat(p.y) }
                }
                remote.transact(Stub.TRANSACTION_ON_FRAME, data, null, IBinder.FLAG_ONEWAY)
            } finally {
                data.recycle()
            }
        }
    }
}
