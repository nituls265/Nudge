package com.nitulshah.nudge

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings section for the tracking mode and its app lists. */
@Composable
fun TrackingSettingsSection(context: Context) {
    val mode by TrackingState.mode.collectAsState()
    val prefs = remember { TrackingPrefs(context) }
    var pauseForConflicts by remember { mutableStateOf(prefs.pauseForConflicts) }
    var picker by remember { mutableStateOf<Picker?>(null) }
    var usageGranted by remember { mutableStateOf(UsageAccess.isGranted(context)) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "Tracking mode",
            style      = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color      = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(2.dp))
        Text(
            when (mode) {
                TrackingMode.STANDARD ->
                    "Standard: unlocks, sessions and feed-app time. No accessibility service."
                TrackingMode.PRECISION ->
                    "Precision: also counts every scroll, using the accessibility service."
                null -> "Not chosen yet. Pick one on the Home tab."
            },
            style = MaterialTheme.typography.bodySmall,
            color = Slate500
        )
        Spacer(Modifier.height(10.dp))

        when (mode) {
            TrackingMode.STANDARD -> OutlinedButton(
                onClick  = { TrackingModeController.choose(context, TrackingMode.PRECISION) },
                modifier = Modifier.fillMaxWidth(),
                shape    = RoundedCornerShape(14.dp)
            ) { Text("Switch to Precision") }

            TrackingMode.PRECISION -> OutlinedButton(
                onClick  = { TrackingModeController.choose(context, TrackingMode.STANDARD) },
                modifier = Modifier.fillMaxWidth(),
                shape    = RoundedCornerShape(14.dp)
            ) { Text("Switch to Standard") }

            null -> Unit
        }

        if (mode == TrackingMode.PRECISION) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Pause for banking apps",
                        style      = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color      = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Switches scroll tracking off when you open an app that blocks " +
                            "accessibility services, and offers to resume later.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Slate500
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked         = pauseForConflicts,
                    onCheckedChange = {
                        pauseForConflicts = it
                        TrackingModeController.setPauseForConflicts(context, it)
                    }
                )
            }
            if (pauseForConflicts) {
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(
                    onClick  = { picker = Picker.CONFLICT },
                    modifier = Modifier.fillMaxWidth(),
                    shape    = RoundedCornerShape(14.dp)
                ) { Text("Choose apps that block Nudge") }
            }
        }

        if (mode != null) {
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(
                onClick  = { picker = Picker.FEED },
                modifier = Modifier.fillMaxWidth(),
                shape    = RoundedCornerShape(14.dp)
            ) { Text("Choose feed apps") }
        }

        if (mode != null && !usageGranted) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Usage access is off, so feed-app time and resume reminders are unavailable.",
                style = MaterialTheme.typography.bodySmall,
                color = Slate500
            )
            TextButton(onClick = {
                context.startActivity(UsageAccess.settingsIntent(context))
                usageGranted = UsageAccess.isGranted(context)
            }) { Text("Allow usage access") }
        }
    }

    when (picker) {
        Picker.CONFLICT -> AppPickerDialog(
            title    = "Apps that block Nudge",
            subtitle = "Nudge pauses scroll tracking while these are open.",
            initial  = prefs.conflictApps,
            onSave   = { prefs.conflictApps = it; picker = null },
            onCancel = { picker = null }
        )
        Picker.FEED -> AppPickerDialog(
            title    = "Feed apps",
            subtitle = "Time here is counted in Standard mode, and opening one is when Nudge offers to resume scroll tracking.",
            initial  = prefs.feedApps,
            onSave   = { prefs.feedApps = it; picker = null },
            onCancel = { picker = null }
        )
        null -> Unit
    }
}

private enum class Picker { CONFLICT, FEED }

private data class AppEntry(val packageName: String, val label: String)

/** Launchable apps on the phone, A to Z, without Nudge itself. */
private fun launchableApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .sortedBy { it.label.lowercase() }
}

@Composable
private fun AppPickerDialog(
    title: String,
    subtitle: String,
    initial: Set<String>,
    onSave: (Set<String>) -> Unit,
    onCancel: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    val checked = remember { mutableStateListOf<String>().apply { addAll(initial) } }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { launchableApps(context) }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Slate400)
                Spacer(Modifier.height(10.dp))
                val list = apps
                if (list == null) {
                    Text("Loading apps…", style = MaterialTheme.typography.bodySmall, color = Slate400)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(list, key = { it.packageName }) { app ->
                            val isOn = app.packageName in checked
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isOn) checked.remove(app.packageName) else checked.add(app.packageName)
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isOn,
                                    onCheckedChange = {
                                        if (it) checked.add(app.packageName) else checked.remove(app.packageName)
                                    }
                                )
                                Text(app.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // Keep entries for apps that aren't installed right now (the
                // presets), so reinstalling one doesn't lose the choice.
                val installed = apps?.map { it.packageName }?.toSet() ?: emptySet()
                val kept = initial.filter { it !in installed }
                onSave((kept + checked.filter { it in installed }).toSet())
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
