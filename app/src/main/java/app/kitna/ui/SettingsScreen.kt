@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable internal fun SettingsScreen(theme: String, onTheme: (String) -> Unit, onCsv: () -> Unit, onBackup: () -> Unit, onRestore: () -> Unit, onTrash: () -> Unit, onClear: () -> Unit, onBack: () -> Unit, onNotifications: (() -> Unit)? = null, onUpdates: (() -> Unit)? = null, onReportBug: (() -> Unit)? = null, bugReportSettings: @Composable () -> Unit = {}) {
    var appearance by rememberSaveable { mutableStateOf(false) }
    if (appearance) { AppearanceScreen(theme, onTheme) { appearance = false }; return }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            MangaPanel {
                Text("Appearance", style = MaterialTheme.typography.titleLarge)
                OutlinedButton({ appearance = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Theme: $theme", Modifier.weight(1f)); Glyph("chevron", color = MaterialTheme.colorScheme.primary) }
                onNotifications?.let { OutlinedButton(it, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Notifications") } }
            }
            if (onUpdates != null || onReportBug != null) MangaPanel {
                Text("App & support", style = MaterialTheme.typography.titleLarge)
                Text("Kitna ${app.kitna.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                onUpdates?.let { OutlinedButton(it, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Glyph("download"); Spacer(Modifier.width(8.dp)); Text("Check for updates") } }
                onReportBug?.let { OutlinedButton(it, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Report a bug") } }
                bugReportSettings()
            }
            MangaPanel {
                Text("Data & backups", style = MaterialTheme.typography.titleLarge)
                Text("Keep a complete ZIP backup before changing phones. Backups include your records and receipt photos.", style = MaterialTheme.typography.bodySmall)
                Button(onBackup, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Save a backup") }
                OutlinedButton(onRestore, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Restore a backup") }
                OutlinedButton(onCsv, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Export CSV") }
                TextButton(onTrash, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Recently deleted") }
            }
            MangaPanel {
                Text("Device storage", style = MaterialTheme.typography.titleLarge)
                Text("App updates keep your records. Uninstalling or clearing app data removes this device's local records and photos.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClear, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Erase all local data", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable internal fun AppearanceScreen(theme: String, onTheme: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("Appearance") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Choose how Kitna looks", style = MaterialTheme.typography.titleLarge)
            Text("Your choice is saved on this phone.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MangaPanel {
                Column(Modifier.selectableGroup()) {
                    listOf("Light" to "Use a light background at all times.", "Dark" to "Use a dark background at all times.", "System" to "Follow your phone's light or dark appearance.").forEachIndexed { index, (value, description) ->
                        if (index > 0) HorizontalDivider()
                        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).selectable(selected = theme == value, role = Role.RadioButton, onClick = { onTheme(value) }).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(value, style = MaterialTheme.typography.titleMedium); Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            RadioButton(selected = theme == value, onClick = null)
                        }
                    }
                }
            }
        }
    }
}
