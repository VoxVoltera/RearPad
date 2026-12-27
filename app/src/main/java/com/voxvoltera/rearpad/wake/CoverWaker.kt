package com.voxvoltera.rearpad.wake

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import android.os.RemoteException
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuStatus { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

class CoverWaker(private val context: Context) {

    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, WakeUserService::class.java.name))
        .daemon(false)
        .processNameSuffix("wake")
        .version(versionCode())

    private val lock = Any()
    private var deferred: CompletableDeferred<IWakeService>? = null // guarded by lock

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = IWakeService.Stub.asInterface(binder) ?: return
            synchronized(lock) { deferred?.complete(service) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) { deferred = null }
            if (stream != null && !released) try { io.execute { resubscribe() } } catch (_: RejectedExecutionException) {}
        }
    }

    // Executor thread: the service process died while streaming, so start the stream again in a new one.
    private fun resubscribe() {
        val s = stream ?: return
        val service = runBlocking { service() }
        val ok = service != null && runCatching { service.startTouchStream(s.first.asBinder(), s.second, s.third) }.getOrDefault(false)
        if (ok) {
            lastService = service // so run() doesn't resubscribe a second time
        } else {
            stream = null
            onStreamLost?.invoke()
        }
    }

    fun status(): ShizukuStatus {
        if (!Shizuku.pingBinder()) {
            return if (managerInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
        // Pre-v11 Shizuku has no user-service API, so treat it as not usable.
        if (Shizuku.isPreV11()) return ShizukuStatus.NOT_RUNNING
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: IllegalStateException) {
            return ShizukuStatus.NOT_RUNNING // binder died between ping and check
        }
        return if (granted) ShizukuStatus.READY else ShizukuStatus.NO_PERMISSION
    }

    fun requestPermission(requestCode: Int = 7) {
        if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(requestCode)
    }

    suspend fun wakeCover(): Boolean = withContext(Dispatchers.IO) {
        if (status() != ShizukuStatus.READY) return@withContext false
        val service = service() ?: return@withContext false
        val exit = runCatching { service.wakeDisplay(COVER_DISPLAY_ID) }.getOrElse {
            dropBinding() // dead binder: the next call rebinds
            -1
        }
        Log.i(TAG, "wakeDisplay($COVER_DISPLAY_ID) exit=$exit")
        exit == 0
    }

    // One thread keeps input order; callers (main thread) never block.
    private val io = Executors.newSingleThreadExecutor { Thread(it, "rearpad-input").apply { isDaemon = true } }

    @Volatile private var released = false
    private var failedAt = 0L // executor thread only
    private var touchDown = false // executor thread only
    private var lastX = 0f
    private var lastY = 0f
    private var boundAt = 0L // executor thread only
    private var lastService: IWakeService? = null // executor thread only
    private var moveSent = false
    private var lastReqMove: FloatArray? = null // executor thread only: newest MOVE asked for, even if dropped as stale
    private var strokeDownTime = 0L
    private var pendingUp = false // binding dropped while a touch was down
    @Volatile private var stream: Triple<ITouchCallback, Int, Int>? = null // re-subscribed after a rebind or a service death
    @Volatile private var onStreamLost: (() -> Unit)? = null

    // Stale droppable ops (moves) are skipped when the queue has backed up; DOWN/UP/click/close never are.
    // pre runs on the executor before any early return, so bookkeeping sees every request.
    private fun post(droppable: Boolean = false, pre: (() -> Unit)? = null, block: (IWakeService) -> Unit) {
        if (released) return
        val queuedAt = SystemClock.uptimeMillis()
        try {
            io.execute { pre?.invoke(); run(queuedAt, droppable, block) }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun run(queuedAt: Long, droppable: Boolean, block: (IWakeService) -> Unit) {
        if (released) return
        if (SystemClock.uptimeMillis() - failedAt < FAIL_BACKOFF_MS) {
            if (touchDown && !droppable) pendingUp = true // a skipped UP must still go out later
            return
        }
        if (status() != ShizukuStatus.READY) {
            if (touchDown) pendingUp = true
            return
        }
        val service = runBlocking { service() }
        val boundNow = SystemClock.uptimeMillis()
        if (service == null) {
            failedAt = boundNow
            if (touchDown) pendingUp = true
            return
        }
        if (service !== lastService) { // a new binding, whoever bound it (wakeCover can win the race)
            val rebound = lastService != null
            lastService = service
            boundAt = boundNow
            val s = stream
            if (rebound && s != null && !runCatching { service.startTouchStream(s.first.asBinder(), s.second, s.third) }
                    .getOrDefault(false)) {
                stream = null
                onStreamLost?.invoke()
            }
        }
        // Staleness counts from the later of enqueue and bind completion, so a bind never makes ops stale.
        if (droppable && boundNow - maxOf(queuedAt, boundAt) > STALE_MOVE_MS) {
            Log.d(TAG, "stale move dropped (${boundNow - maxOf(queuedAt, boundAt)} ms)")
            return
        }
        try {
            if (pendingUp) { // a touch was left down in the old binding: lift it first
                pendingUp = false
                liftTouch(service)
            }
            block(service)
        } catch (_: RemoteException) {
            if (touchDown) pendingUp = true
            failedAt = SystemClock.uptimeMillis()
            dropBinding()
        } catch (e: Exception) {
            Log.w(TAG, "input op failed", e)
        }
    }

    // Binds on the executor without sending anything, so the first real op isn't delayed by the bind.
    fun prewarm() = post { }

    // Sends UP, preceded by the last requested MOVE point if no MOVE was delivered since DOWN, so the
    // main screen never sees a stationary press (a stray tap). Executor thread only.
    private fun liftTouch(service: IWakeService) {
        val m = lastReqMove
        if (!moveSent && m != null) {
            service.injectTouch(2, m[0], m[1], strokeDownTime)
            lastX = m[0]; lastY = m[1]
        }
        service.injectTouch(1, lastX, lastY, strokeDownTime)
        touchDown = false
    }

    fun injectTouch(action: Int, x: Float, y: Float, downTime: Long) {
        post(droppable = action == 2, pre = { if (action == 2) lastReqMove = floatArrayOf(x, y) }) {
            when (action) {
                0 -> {
                    it.injectTouch(0, x, y, downTime)
                    touchDown = true; moveSent = false; lastX = x; lastY = y
                    lastReqMove = null; strokeDownTime = downTime
                }
                2 -> { it.injectTouch(2, x, y, downTime); moveSent = true; lastX = x; lastY = y }
                else -> {
                    if (!touchDown) return@post // its DOWN never reached the service
                    liftTouch(it)
                }
            }
        }
    }

    // onResult runs on the executor thread. After a rebind the stream is re-subscribed; if that fails onLost runs.
    fun startTouchStream(cb: ITouchCallback, width: Int, height: Int, onLost: () -> Unit, onResult: (Boolean) -> Unit) =
        post {
            onStreamLost = onLost
            val ok = it.startTouchStream(cb.asBinder(), width, height)
            stream = if (ok) Triple(cb, width, height) else null
            onResult(ok)
        }

    // Not through post(): the backoff and READY gates must not swallow it, or the grab would stay held.
    // If the service can't be told, its process is unbound (and so killed), which closes the node's fd.
    fun stopTouchStream() {
        stream = null
        try {
            io.execute {
                val bound = synchronized(lock) { deferred }
                val service = bound?.takeIf { it.isCompleted }?.let { runCatching { it.getCompleted() }.getOrNull() }
                if (service != null && runCatching { service.stopTouchStream() }.isFailure) dropBinding()
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    fun mouseOpen() = post { it.mouseOpen() }
    fun mouseMove(dx: Int, dy: Int) = post(droppable = true) { it.mouseReport(0, dx, dy, 0, 0) }
    fun mouseClick() = post {
        it.mouseReport(1, 0, 0, 0, 0)
        it.mouseReport(0, 0, 0, 0, 0)
    }
    fun mouseWheel(v: Int, h: Int) = post(droppable = true) { it.mouseReport(0, 0, 0, v, h) }
    fun mouseClose() = post { it.mouseClose() }

    // Runs on the input executor so it stays ordered behind queued ops; later posts are no-ops.
    @OptIn(ExperimentalCoroutinesApi::class)
    fun release() {
        if (released) return
        released = true
        try {
            io.execute {
                val bound = synchronized(lock) { deferred.also { deferred = null } }
                val service = bound?.takeIf { it.isCompleted }?.getCompleted()
                if (service != null) {
                    runCatching { if (touchDown) liftTouch(service) }
                    runCatching { service.mouseClose() }
                    runCatching { service.stopTouchStream() }
                }
                touchDown = false
                runCatching { Shizuku.unbindUserService(args, connection, true) }
                service?.let { runCatching { it.destroy() } }
            }
        } catch (_: RejectedExecutionException) {
        }
        io.shutdown()
    }

    private suspend fun service(): IWakeService? {
        val pending = synchronized(lock) {
            deferred ?: CompletableDeferred<IWakeService>().also { created ->
                deferred = created
                try {
                    Shizuku.bindUserService(args, connection)
                } catch (_: Exception) { // requireService() throws when the Shizuku binder is gone
                    deferred = null
                    return null
                }
            }
        }
        return withTimeoutOrNull(BIND_TIMEOUT_MS) { pending.await() } ?: run {
            dropBinding()
            null
        }
    }

    private fun dropBinding() {
        synchronized(lock) { deferred = null }
        runCatching { Shizuku.unbindUserService(args, connection, true) }
    }

    private fun managerInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_MANAGER_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun versionCode(): Int =
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            .longVersionCode.toInt()

    companion object {
        const val COVER_DISPLAY_ID = 1
        private const val TAG = "Rearpad"
        private const val STALE_MOVE_MS = 100L
        private const val FAIL_BACKOFF_MS = 1_000L
        private const val BIND_TIMEOUT_MS = 5_000L
        private const val SHIZUKU_MANAGER_PACKAGE = "moe.shizuku.privileged.api"
    }
}
