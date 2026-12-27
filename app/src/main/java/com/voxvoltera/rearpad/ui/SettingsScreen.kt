package com.voxvoltera.rearpad.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.voxvoltera.rearpad.model.Action
import com.voxvoltera.rearpad.model.GestureType
import com.voxvoltera.rearpad.model.TouchpadSettings
import com.voxvoltera.rearpad.model.actionFor
import com.voxvoltera.rearpad.service.TouchpadController
import com.voxvoltera.rearpad.service.TouchpadService
import com.voxvoltera.rearpad.service.TouchpadState
import com.voxvoltera.rearpad.settings.SettingsStore
import com.voxvoltera.rearpad.wake.ShizukuStatus
import kotlin.math.roundToInt

private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

private val gestureLabels = listOf(
    GestureType.TAP to "Tap", GestureType.DOUBLE_TAP to "Double tap", GestureType.TRIPLE_TAP to "Triple tap", GestureType.LONG_PRESS to "Long press",
    GestureType.TWO_FINGER_UP to "Two-finger up", GestureType.TWO_FINGER_DOWN to "Two-finger down",
    GestureType.TWO_FINGER_LEFT to "Two-finger left", GestureType.TWO_FINGER_RIGHT to "Two-finger right",
    GestureType.EDGE_LEFT to "Edge swipe from left", GestureType.EDGE_RIGHT to "Edge swipe from right",
    GestureType.EDGE_TOP to "Edge swipe from top", GestureType.EDGE_BOTTOM to "Edge swipe from bottom",
)

@Composable
fun SettingsScreen(
    store: SettingsStore,
    shizuku: ShizukuStatus?,
    resumeTick: Int,
    reason: String?,
    onReasonShown: () -> Unit,
    onRequestPermission: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by store.flow.collectAsState(TouchpadSettings())
    val state by TouchpadController.state.collectAsState()
    val scroll = rememberScrollState()
    var helpY by remember { mutableIntStateOf(-1) }
    var picking by rememberSaveable { mutableStateOf<GestureType?>(null) }
    fun edit(t: (TouchpadSettings) -> TouchpadSettings) { scope.launch { store.update(t) } }

    LaunchedEffect(reason, helpY) {
        if (reason != null && helpY >= 0) { scroll.animateScrollTo(helpY); onReasonShown() }
    }

    Column(Modifier.fillMaxSize().aurora().safeDrawingPadding()) {
        Column(
            Modifier.verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Header()
            StatusCard(state, shizuku, resumeTick, onRequestPermission, ctx)

            Section("Scrolling", Lavender) {
                var speed by remember { mutableFloatStateOf(s.speed) }
                var dragging by remember { mutableStateOf(false) }
                LaunchedEffect(s.speed) { if (!dragging) speed = s.speed }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Speed", Modifier.weight(1f), fontSize = 16.sp)
                    Text("%.1f×".format(speed), color = Lavender, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                Slider(
                    speed, { dragging = true; speed = (it * 10).roundToInt() / 10f },
                    onValueChangeFinished = { edit { c -> c.copy(speed = speed) }; dragging = false },
                    valueRange = 0.5f..5.0f, colors = sliderColors(Lavender),
                )
                SwitchRow("Reverse vertical scrolling", s.reverseVertical, Lavender) { v -> edit { it.copy(reverseVertical = v) } }
                SwitchRow("Reverse horizontal scrolling", s.reverseHorizontal, Lavender) { v -> edit { it.copy(reverseHorizontal = v) } }
                SwitchRow("Lock to one direction", s.axisLock, Lavender) { v -> edit { it.copy(axisLock = v) } }
            }

            Section("Trackpad", Cyan) {
                SliderRow("Cursor speed", s.cursorSpeed, 0.5f..5.0f, Cyan, { "%.1f×".format(it) }, 10f) { v -> edit { it.copy(cursorSpeed = v) } }
            }

            Section("Touchpad", Lavender) {
                var edge by remember { mutableFloatStateOf(s.edgeFraction) }
                var dragging by remember { mutableStateOf(false) }
                LaunchedEffect(s.edgeFraction) { if (!dragging) edge = s.edgeFraction }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Edge strip width", Modifier.weight(1f), fontSize = 16.sp)
                    Text("${(edge * 100).roundToInt()}%", color = Lavender, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                Slider(
                    edge, { dragging = true; edge = it },
                    onValueChangeFinished = { edit { c -> c.copy(edgeFraction = edge) }; dragging = false },
                    valueRange = 0.02f..0.15f, colors = sliderColors(Lavender),
                )
                val pct = { v: Float -> "${(v * 100).roundToInt()}%" }
                SliderRow("Dead zone left", s.deadLeft, 0f..0.15f, Lavender, pct, 100f) { v -> edit { it.copy(deadLeft = v) } }
                SliderRow("Dead zone right", s.deadRight, 0f..0.15f, Lavender, pct, 100f) { v -> edit { it.copy(deadRight = v) } }
                SliderRow("Dead zone top", s.deadTop, 0f..0.15f, Lavender, pct, 100f) { v -> edit { it.copy(deadTop = v) } }
                SliderRow("Dead zone bottom", s.deadBottom, 0f..0.15f, Lavender, pct, 100f) { v -> edit { it.copy(deadBottom = v) } }
            }

            Section("Gestures", Lavender) {
                gestureLabels.forEach { (g, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { picking = g }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f), fontSize = 16.sp)
                        Text(actionLabel(s.actionFor(g)), color = if (s.actionFor(g) == Action.None) Muted else Lavender,
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }

            Section("Setup help", Lavender, Modifier.onGloballyPositioned { helpY = it.positionInParent().y.roundToInt() }) {
                reason?.let { Text("Opened because: ${reasonText(it)}", color = Red, fontWeight = FontWeight.Bold) }
                Text("Shizuku", fontWeight = FontWeight.Bold, color = Lavender)
                Text("Start Shizuku through wireless debugging, and start it again after every reboot. Then tap Grant above.", color = Muted)
                Text("Tasker", fontWeight = FontWeight.Bold, color = Lavender)
                Text("In Tasker, turn on Preferences > Allow External Access so gestures can run tasks.", color = Muted)
            }

            Section("Debug", Lavender) {
                SwitchRow("Debug logging", s.debugLogging, Violet) { v -> edit { it.copy(debugLogging = v) } }
            }
            Spacer(Modifier.size(8.dp))
        }
    }

    picking?.let { g ->
        ActionPicker(
            title = gestureLabels.first { it.first == g }.second,
            current = s.actionFor(g),
            onPick = { a -> edit { it.copy(actions = it.actions + (g to a)) }; picking = null },
            onDismiss = { picking = null },
        )
    }
}

private fun reasonText(r: String) = when (r) {
    "NO_ACCESSIBILITY" -> "the accessibility service is off"
    "NO_SHIZUKU" -> "Shizuku is not ready"
    "NO_COVER" -> "no cover display found"
    else -> r
}

// Edits a local value while dragging and commits (rounded to 1/step) on release.
@Composable
private fun SliderRow(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, accent: Color,
    fmt: (Float) -> String, step: Float, onCommit: (Float) -> Unit,
) {
    var v by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!dragging) v = value }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 16.sp)
        Text(fmt(v), color = accent, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
    Slider(
        v, { dragging = true; v = (it * step).roundToInt() / step },
        onValueChangeFinished = { onCommit(v); dragging = false },
        valueRange = range, colors = sliderColors(accent),
    )
}

@Composable
private fun sliderColors(c: Color) = SliderDefaults.colors(
    thumbColor = c, activeTrackColor = c, inactiveTrackColor = Line,
)

private class Trace(val rgb: Color, val y: Float, val amp: Float, val f: Float, val s: Float, val ph: Float)

// Signal.svelte TRACES, verbatim.
private val traces = listOf(
    Trace(Color(139, 92, 246), .27f, .045f, 1.3f, .55f, 0f),
    Trace(Color(180, 156, 255), .3f, .06f, .9f, -.4f, 2f),
    Trace(Color(142, 234, 255), .33f, .04f, 1.9f, .7f, 4f),
    Trace(Color(109, 73, 214), .36f, .03f, 2.6f, -.9f, 1f),
)

@Composable
private fun Header() {
    var t by remember { mutableFloatStateOf(0f) }
    // "Remove animations" zeroes the animator scale; then keep one static frame.
    val animate = remember { android.animation.ValueAnimator.areAnimatorsEnabled() }
    if (animate) LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t = (it - start) / 1e9f }
    }
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(Bg2.copy(alpha = 0.6f)).border(1.dp, Line, shape)) {
        Canvas(Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val w = size.width; val h = size.height
            val glow = 10.dp.toPx(); val thin = 1.6.dp.toPx(); val step = 4.dp.toPx()
            for (tr in traces) {
                val path = Path()
                var x = 0f
                while (x <= w + step) {
                    val y = tr.y * h + sin(x / w * tr.f * 2 * PI.toFloat() + t * tr.s + tr.ph) * h * tr.amp
                    if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                    x += step
                }
                drawPath(path, tr.rgb.copy(alpha = .13f), style = Stroke(glow, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
                drawPath(path, tr.rgb.copy(alpha = .9f), style = Stroke(thin, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
            }
        }
        Column(Modifier.padding(horizontal = 24.dp, vertical = 22.dp)) {
            Spacer(Modifier.size(36.dp))
            Text("Rearpad", fontSize = 36.sp, fontFamily = Unbounded, fontWeight = FontWeight.Black, color = Ink)
            Text("Your cover screen, as a touchpad", fontSize = 15.sp, color = Muted)
        }
    }
}

// The site's .aurora: three soft radial glows over bg.
private fun Modifier.aurora() = drawBehind {
    drawRect(Bg)
    val w = size.width; val h = size.height
    drawRect(Brush.radialGradient(listOf(Violet.copy(alpha = .28f), Color.Transparent), Offset(w, 0f), w * .9f))
    drawRect(Brush.radialGradient(listOf(VioletDim.copy(alpha = .18f), Color.Transparent), Offset(0f, h * .45f), w * .8f))
    drawRect(Brush.radialGradient(listOf(Cyan.copy(alpha = .06f), Color.Transparent), Offset(w * .5f, h), w))
}

private fun Modifier.card(border: Color = Line) = this.clip(RoundedCornerShape(22.dp)).background(Bg2).border(1.dp, border, RoundedCornerShape(22.dp))

@Composable
private fun StatusCard(state: TouchpadState, shizuku: ShizukuStatus?, resumeTick: Int, onGrant: () -> Unit, ctx: Context) {
    // resumeTick re-reads the accessibility state when the user comes back from system settings.
    val a11y = remember(resumeTick, state) { TouchpadService.instance != null }
    val on = state == TouchpadState.ON
    val bad = state == TouchpadState.NO_ACCESSIBILITY || state == TouchpadState.NO_SHIZUKU || state == TouchpadState.NO_COVER
    val edge by animateColorAsState(if (on) Violet else if (bad) Red else Line, tween(600), label = "edge")
    Column(
        Modifier.fillMaxWidth().card(edge).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when { on -> "Touchpad ON"; bad -> "Can't turn on"; else -> "Touchpad off" },
                    fontSize = 20.sp, fontFamily = Unbounded, fontWeight = FontWeight.Bold, color = if (bad) Red else Ink,
                )
                if (bad) Text(reasonText(state.name), color = Red)
            }
            Switch(
                checked = on, onCheckedChange = { TouchpadController.setOn(ctx, it) },
                modifier = Modifier.scale(1.5f).padding(end = 12.dp),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Ink, checkedTrackColor = Violet, checkedBorderColor = Lavender,
                    uncheckedThumbColor = Muted, uncheckedTrackColor = Raised, uncheckedBorderColor = Faint,
                ),
            )
        }
        StatusLine("Accessibility service", if (a11y) "enabled" else "off", a11y) {
            if (!a11y) PillButton("Open settings") { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        val ok = shizuku == ShizukuStatus.READY
        StatusLine("Shizuku", when (shizuku) {
            ShizukuStatus.READY -> "ready"; ShizukuStatus.NO_PERMISSION -> "needs permission"
            ShizukuStatus.NOT_RUNNING -> "not running"; ShizukuStatus.NOT_INSTALLED -> "not installed"; null -> "checking"
        }, ok) {
            when (shizuku) {
                ShizukuStatus.NO_PERMISSION -> PillButton("Grant", onGrant)
                ShizukuStatus.NOT_RUNNING -> PillButton("Open Shizuku") {
                    ctx.startActivity(
                        ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
                            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                    )
                }
                ShizukuStatus.NOT_INSTALLED -> PillButton("Get Shizuku") {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun StatusLine(name: String, value: String, ok: Boolean, action: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Raised).padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Ink, fontWeight = FontWeight.SemiBold)
            Text(value, color = if (ok) Lavender else Red, fontWeight = FontWeight.Bold)
        }
        action()
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(Brush.horizontalGradient(listOf(Violet, VioletDim))).clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontWeight = FontWeight.Bold, color = Ink) }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, accent: Color, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 16.sp)
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink, checkedTrackColor = Violet, checkedBorderColor = accent,
                uncheckedThumbColor = Muted, uncheckedTrackColor = Raised, uncheckedBorderColor = Faint,
            ),
        )
    }
}

@Composable
private fun Section(title: String, accent: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().card().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, fontSize = 18.sp, fontFamily = Unbounded, fontWeight = FontWeight.Bold, color = accent)
        content()
    }
}
