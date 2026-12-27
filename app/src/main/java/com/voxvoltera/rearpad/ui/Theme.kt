package com.voxvoltera.rearpad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.voxvoltera.rearpad.R

// voxvoltera tokens (app.css :root)
val Bg = Color(0xFF08070D)
val Bg2 = Color(0xFF100C1B)
val Raised = Color(0xFF1A1330)
val Line = Color(0xFF2A2142)
val Violet = Color(0xFF8B5CF6)
val VioletDim = Color(0xFF6D49D6)
val Lavender = Color(0xFFB49CFF)
val Cyan = Color(0xFF8EEAFF)
val Ink = Color(0xFFECE8F7)
val Muted = Color(0xFF8C84A8)
val Faint = Color(0xFF5B5374)
val Red = Color(0xFFE0466E)

private fun vf(res: Int, w: Int) = Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Unbounded = FontFamily(listOf(400, 500, 600, 700, 900).map { vf(R.font.unbounded, it) })
val Geist = FontFamily(listOf(400, 500, 600, 700).map { vf(R.font.geist, it) })

private val Dark = darkColorScheme(
    primary = Violet, onPrimary = Ink, secondary = Cyan, tertiary = Lavender,
    background = Bg, onBackground = Ink, surface = Bg2, onSurface = Ink,
    surfaceVariant = Raised, onSurfaceVariant = Muted,
    surfaceContainerHigh = Bg2, surfaceContainerLow = Bg2, outline = Line, outlineVariant = Line, error = Red,
)

// Dark only, whatever the system theme says.
@Composable
fun RearpadTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Dark) {
        Surface(color = Color.Transparent, contentColor = Ink) {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.merge(TextStyle(fontFamily = Geist)), content = content)
        }
    }
}
