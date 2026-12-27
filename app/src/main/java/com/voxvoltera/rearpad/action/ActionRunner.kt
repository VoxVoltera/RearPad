package com.voxvoltera.rearpad.action

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import com.voxvoltera.rearpad.model.Action
import com.voxvoltera.rearpad.model.GlobalKind
import com.voxvoltera.rearpad.model.MediaKind

private const val TAG = "Rearpad"
private const val SELF = "com.voxvoltera.rearpad"
private const val TASKER_PACKAGE = "net.dinglisch.android.taskerm"
private const val MAIN_DISPLAY_ID = 0

class ActionRunner(private val service: AccessibilityService, private val messages: com.voxvoltera.rearpad.service.MessageOverlay) {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun run(action: Action): Boolean {
        val desc = when (action) {
            Action.None -> return true
            is Action.Global -> action.kind.name
            is Action.OpenApp -> "OPEN_APP ${action.packageName}"
            is Action.Media -> "MEDIA ${action.kind.name}"
            is Action.Tasker -> "TASKER ${action.taskName}"
            Action.ToggleTrackpad -> return false // handled by the service, no toast
        }
        Log.i(TAG, "run $desc")
        val ok = when (action) {
            is Action.Global -> global(action.kind)
            is Action.OpenApp -> openApp(action.packageName)
            is Action.Media -> media(action.kind)
            is Action.Tasker -> tasker(action.taskName)
            else -> true // Action.None is returned early above
        }
        if (!ok) {
            Log.w(TAG, "failed: run $desc")
            toast("Rearpad: $desc failed")
        }
        return ok
    }

    private fun global(kind: GlobalKind): Boolean = service.performGlobalAction(
        when (kind) {
            GlobalKind.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            GlobalKind.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            GlobalKind.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
            GlobalKind.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            GlobalKind.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            GlobalKind.SCREENSHOT -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
            GlobalKind.LOCK_SCREEN -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
        }
    )

    private fun openApp(pkg: String): Boolean {
        val intent = service.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            service.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(MAIN_DISPLAY_ID).toBundle())
        }.isSuccess
    }

    private fun media(kind: MediaKind): Boolean {
        val audio = service.getSystemService(AudioManager::class.java)
        when (kind) {
            MediaKind.PLAY_PAUSE -> pressKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            MediaKind.NEXT -> pressKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT)
            MediaKind.PREVIOUS -> pressKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            MediaKind.VOLUME_UP ->
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            MediaKind.VOLUME_DOWN ->
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
        return true
    }

    private fun pressKey(audio: AudioManager, code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun tasker(name: String): Boolean {
        val installed = runCatching {
            service.packageManager.getPackageInfo(TASKER_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        }.isSuccess
        if (!installed) return false
        service.sendBroadcast(
            Intent("net.dinglisch.android.tasker.ACTION_TASK")
                .setPackage(TASKER_PACKAGE)
                .putExtra("task_name", name)
        )
        return true
    }

    private fun toast(text: String) = messages.show(text)
}

// Launchable apps for the settings picker. Needs the MAIN/LAUNCHER <queries> entry in the manifest.
fun appList(pm: PackageManager): List<Action.OpenApp> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        .filter { it.activityInfo.packageName != SELF }
        .distinctBy { it.activityInfo.packageName }
        .map { Action.OpenApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .sortedBy { it.label.lowercase() }
}
