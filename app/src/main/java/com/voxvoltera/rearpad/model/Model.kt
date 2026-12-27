package com.voxvoltera.rearpad.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class GestureType {
    TAP, DOUBLE_TAP, LONG_PRESS,
    TWO_FINGER_UP, TWO_FINGER_DOWN, TWO_FINGER_LEFT, TWO_FINGER_RIGHT,
    EDGE_LEFT, EDGE_RIGHT, EDGE_TOP, EDGE_BOTTOM,
    TRIPLE_TAP,
}

@Serializable
enum class GlobalKind { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT, LOCK_SCREEN }

@Serializable
enum class MediaKind { PLAY_PAUSE, NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN }

@Serializable
sealed interface Action {
    @Serializable
    @SerialName("none")
    data object None : Action

    @Serializable
    @SerialName("global")
    data class Global(val kind: GlobalKind) : Action

    @Serializable
    @SerialName("open_app")
    data class OpenApp(val packageName: String, val label: String) : Action

    @Serializable
    @SerialName("media")
    data class Media(val kind: MediaKind) : Action

    @Serializable
    @SerialName("tasker")
    data class Tasker(val taskName: String) : Action

    @Serializable
    @SerialName("toggle_trackpad")
    data object ToggleTrackpad : Action
}

@Serializable
data class TouchpadSettings(
    val speed: Float = 2.0f,
    val reverseHorizontal: Boolean = false,
    val reverseVertical: Boolean = false,
    val edgeFraction: Float = 0.05f,
    val debugLogging: Boolean = false,
    val axisLock: Boolean = true,
    val cursorSpeed: Float = 1.5f,
    val deadLeft: Float = 0f,
    val deadRight: Float = 0f,
    val deadTop: Float = 0f,
    val deadBottom: Float = 0f,
    val actions: Map<GestureType, Action> = mapOf(GestureType.TRIPLE_TAP to Action.ToggleTrackpad),
)

fun TouchpadSettings.actionFor(g: GestureType): Action = actions[g] ?: Action.None

object SettingsJson {
    private val codec = Json { ignoreUnknownKeys = true }

    fun encode(s: TouchpadSettings): String = codec.encodeToString(TouchpadSettings.serializer(), s)

    // Malformed stored JSON must never crash the service or the settings screen.
    fun decode(json: String): TouchpadSettings =
        runCatching { codec.decodeFromString(TouchpadSettings.serializer(), json) }
            .getOrDefault(TouchpadSettings())
}
