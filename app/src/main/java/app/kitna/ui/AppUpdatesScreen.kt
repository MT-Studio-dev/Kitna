@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.kitna.BuildConfig
import app.kitna.data.AppUpdates
import app.kitna.data.UpdatePhase

/** Keep this at the app root, so navigation does not stop downloads or lose their state. */
@Composable internal fun rememberAppUpdates(): AppUpdates {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updates = remember(context.applicationContext) { AppUpdates(context.applicationContext, scope) }
    LaunchedEffect(updates) { updates.initialize() }
    return updates
}

@Composable private fun updateInstaller(updates: AppUpdates): () -> Unit {
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        updates.installerFinished(result.resultCode, result.data?.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
    val openInstaller: (Intent) -> Unit = { installer.launch(it) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { updates.returnedFromPermission(openInstaller) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, updates, installer) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) updates.returnedFromPermission(openInstaller) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(updates, updates.state.phase) {
        if (updates.state.phase == UpdatePhase.READY && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            updates.returnedFromPermission(openInstaller)
        }
    }
    return { updates.install(openInstaller) { intent: Intent -> permission.launch(intent) } }
}

@Composable internal fun AppUpdatePrompt(updates: AppUpdates, onViewUpdate: () -> Unit) {
    val release = updates.state.release
    if (updates.prompt && release != null) AlertDialog(
        onDismissRequest = updates::dismissPrompt,
        title = { Text("Kitna ${release.version}${if (release.preview) " preview" else ""} is available") },
        text = { Text("A new version is ready. Review the changes and download it here. Your records and receipts stay on this phone.") },
        confirmButton = { TextButton({ updates.dismissPrompt(); onViewUpdate() }) { Text("View update") } },
        dismissButton = { TextButton(updates::dismissPrompt) { Text("Later") } }
    )
}

@Composable internal fun AppUpdatesScreen(updates: AppUpdates, onBack: () -> Unit) {
    val state = updates.state
    val release = state.release
    val install = updateInstaller(updates)
    LaunchedEffect(updates) { if (updates.state.phase in setOf(UpdatePhase.IDLE, UpdatePhase.CURRENT, UpdatePhase.ERROR)) updates.check() }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("App updates") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            MangaPanel {
                Text("Kitna", style = MaterialTheme.typography.headlineMedium)
                Text("Installed version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(when (state.phase) {
                        UpdatePhase.IDLE, UpdatePhase.CHECKING -> "Checking for updates…"
                        UpdatePhase.CURRENT -> "You're up to date"
                        UpdatePhase.AVAILABLE -> "Version ${release?.version}${if (release?.preview == true) " preview" else ""} is available"
                        UpdatePhase.DOWNLOADING -> "Downloading update · ${(state.progress * 100).toInt()}%"
                        UpdatePhase.CANCELLING -> "Cancelling the download…"
                        UpdatePhase.VERIFYING -> "Verifying the update…"
                        UpdatePhase.READY -> "Version ${release?.version}${if (release?.preview == true) " preview" else ""} is ready to install"
                        UpdatePhase.ERROR -> "Couldn't check for updates"
                    }, style = MaterialTheme.typography.titleMedium)
                    when (state.phase) {
                        UpdatePhase.CHECKING, UpdatePhase.CANCELLING, UpdatePhase.VERIFYING -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        UpdatePhase.DOWNLOADING -> LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                        else -> Unit
                    }
                }
                state.message?.let { Text(it, color = if (state.phase == UpdatePhase.ERROR || state.phase == UpdatePhase.AVAILABLE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                if (state.phase == UpdatePhase.AVAILABLE) Button(updates::download, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Download update · ${release?.let { "%.1f".format(it.size / 1048576.0) }} MB") }
                if (state.phase == UpdatePhase.READY) Button(install, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Install update") }
                if (state.phase == UpdatePhase.DOWNLOADING) TextButton(updates::cancelDownload, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cancel download") }
                if (state.phase !in setOf(UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING, UpdatePhase.CANCELLING, UpdatePhase.VERIFYING)) OutlinedButton(updates::check, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Check for updates") }
            }
            MangaPanel {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(updates.includePreviews, enabled = state.phase !in setOf(UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING, UpdatePhase.CANCELLING, UpdatePhase.VERIFYING), role = Role.Switch, onValueChange = updates::choosePreviewChannel), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Include preview releases", style = MaterialTheme.typography.titleMedium)
                        Text("Get Kitna release candidates as well as stable updates. Enabled for the current 0.x preview series.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(updates.includePreviews, onCheckedChange = null, enabled = state.phase !in setOf(UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING, UpdatePhase.CANCELLING, UpdatePhase.VERIFYING))
                }
            }
            if (release != null && state.phase != UpdatePhase.CURRENT && release.notes.isNotBlank()) MangaPanel {
                Text("What's new", style = MaterialTheme.typography.titleLarge)
                Text(release.notes, style = MaterialTheme.typography.bodyMedium)
            }
            Text("Kitna checks for new releases when you open the app, at most once a day. Downloads come from MT Studio's Kitna releases. Android may ask you to allow updates from Kitna, then confirm installation.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
