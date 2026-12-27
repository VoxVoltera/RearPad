package com.voxvoltera.rearpad.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelJsonTest {
    @Test
    fun roundTrip() {
        val s = TouchpadSettings(
            speed = 3f,
            reverseHorizontal = true,
            reverseVertical = false,
            edgeFraction = 0.1f,
            debugLogging = true,
            actions = mapOf(
                GestureType.TAP to Action.None,
                GestureType.DOUBLE_TAP to Action.Global(GlobalKind.BACK),
                GestureType.LONG_PRESS to Action.OpenApp("com.example.app", "Example"),
                GestureType.TWO_FINGER_UP to Action.Media(MediaKind.PLAY_PAUSE),
                GestureType.EDGE_LEFT to Action.Tasker("morning"),
            ),
        )
        assertEquals(s, SettingsJson.decode(SettingsJson.encode(s)))
    }

    @Test
    fun oldJsonWithoutNewKeysDecodesDefaults() {
        val s = SettingsJson.decode("""{"speed":3.0,"edgeFraction":0.1}""")
        assertEquals(3f, s.speed)
        assertEquals(true, s.axisLock)
        assertEquals(1.5f, s.cursorSpeed)
        assertEquals(0f, s.deadLeft)
        assertEquals(Action.ToggleTrackpad, s.actionFor(GestureType.TRIPLE_TAP))
    }

    @Test
    fun malformedFallsBack() {
        assertEquals(TouchpadSettings(), SettingsJson.decode("{bad"))
    }
}
