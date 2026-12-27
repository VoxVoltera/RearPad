package com.voxvoltera.rearpad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.voxvoltera.rearpad.action.appList
import com.voxvoltera.rearpad.model.Action
import com.voxvoltera.rearpad.model.GlobalKind
import com.voxvoltera.rearpad.model.MediaKind

fun actionLabel(a: Action): String = when (a) {
    Action.None -> "Nothing"
    is Action.Global -> when (a.kind) {
        GlobalKind.BACK -> "Back"
        GlobalKind.HOME -> "Home"
        GlobalKind.RECENTS -> "Recent apps"
        GlobalKind.NOTIFICATIONS -> "Notifications"
        GlobalKind.QUICK_SETTINGS -> "Quick settings"
        GlobalKind.SCREENSHOT -> "Screenshot"
        GlobalKind.LOCK_SCREEN -> "Lock screen"
    }
    is Action.OpenApp -> "Open ${a.label}"
    is Action.Media -> when (a.kind) {
        MediaKind.PLAY_PAUSE -> "Play/pause"
        MediaKind.NEXT -> "Next track"
        MediaKind.PREVIOUS -> "Previous track"
        MediaKind.VOLUME_UP -> "Volume up"
        MediaKind.VOLUME_DOWN -> "Volume down"
    }
    is Action.Tasker -> "Tasker: ${a.taskName}"
    Action.ToggleTrackpad -> "Toggle trackpad mode"
}

private val categories = listOf("Nothing", "System", "Open app", "Media", "Tasker")

private fun categoryOf(a: Action) = when (a) {
    Action.None -> 0
    is Action.Global, Action.ToggleTrackpad -> 1
    is Action.OpenApp -> 2
    is Action.Media -> 3
    is Action.Tasker -> 4
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionPicker(title: String, current: Action, onPick: (Action) -> Unit, onDismiss: () -> Unit) {
    var category by remember { mutableStateOf(categoryOf(current)) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Bg2, contentColor = Ink) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, fontFamily = Unbounded, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Lavender)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEachIndexed { i, name ->
                    FilterChip(
                        selected = category == i,
                        onClick = { if (i == 0) onPick(Action.None) else category = i },
                        label = { Text(name) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Violet, selectedLabelColor = Ink,
                            labelColor = Ink,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true, selected = category == i, borderColor = Line, selectedBorderColor = Lavender,
                        ),
                    )
                }
            }
            when (category) {
                1 -> {
                    GlobalKind.entries.forEach { k -> Choice(actionLabel(Action.Global(k))) { onPick(Action.Global(k)) } }
                    Choice(actionLabel(Action.ToggleTrackpad)) { onPick(Action.ToggleTrackpad) }
                }
                2 -> AppList(onPick)
                3 -> MediaKind.entries.forEach { k -> Choice(actionLabel(Action.Media(k))) { onPick(Action.Media(k)) } }
                4 -> TaskerField((current as? Action.Tasker)?.taskName.orEmpty(), onPick)
            }
        }
    }
}

@Composable
private fun Choice(text: String, onClick: () -> Unit) {
    Text(text, color = Ink, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp))
}

@Composable
private fun AppList(onPick: (Action) -> Unit) {
    val pm = LocalContext.current.packageManager
    var apps by remember { mutableStateOf<List<Action.OpenApp>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { appList(pm) } }
    OutlinedTextField(query, { query = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val shown = apps?.filter { it.label.contains(query, ignoreCase = true) }
    if (shown == null) Text("Loading apps…", color = Muted)
    else LazyColumn(Modifier.height(360.dp)) { items(shown, key = { it.packageName }) { Choice(it.label) { onPick(it) } } }
}

@Composable
private fun TaskerField(initial: String, onPick: (Action) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    OutlinedTextField(name, { name = it }, label = { Text("Task name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Text("Needs Tasker > Preferences > \"Allow External Access\" turned on.", color = Muted)
    Button(onClick = { onPick(Action.Tasker(name.trim())) }, enabled = name.isNotBlank()) { Text("Use this task") }
}
