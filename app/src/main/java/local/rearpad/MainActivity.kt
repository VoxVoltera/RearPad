package local.rearpad

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import local.rearpad.settings.SettingsStore
import local.rearpad.ui.RearpadTheme
import local.rearpad.ui.SettingsScreen
import local.rearpad.wake.CoverWaker
import local.rearpad.wake.ShizukuStatus

class MainActivity : ComponentActivity() {
    companion object {
        // Holds a TouchpadState name; the settings screen scrolls to Setup help for it.
        const val EXTRA_REASON = "reason"
    }

    private val waker by lazy { CoverWaker(this) }
    private val store by lazy { SettingsStore(this) }
    private var shizuku by mutableStateOf<ShizukuStatus?>(null)
    private var resumeTick by mutableIntStateOf(0)
    private var reason by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reason = intent.getStringExtra(EXTRA_REASON)
        setContent {
            RearpadTheme { SettingsScreen(store, shizuku, resumeTick, reason, { reason = null }) { waker.requestPermission() } }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        reason = intent.getStringExtra(EXTRA_REASON)
    }

    override fun onResume() {
        super.onResume()
        shizuku = waker.status()
        resumeTick++
    }

    override fun onDestroy() {
        waker.release()
        super.onDestroy()
    }
}
