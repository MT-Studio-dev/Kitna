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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalUriHandler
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
import app.kitna.data.AppRelease
import app.kitna.data.AppAnnouncements
import app.kitna.data.UpdatePhase

@Composable private fun updateInstaller(updates: AppUpdates): () -> Unit {
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        updates.installerFinished(result.resultCode, result.data?.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
    val openInstaller: (Intent) -> Unit = { installer.launch(it) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { updates.returnedFromPermission(openInstaller) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, updates, installer) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) updates.resumePendingInstall(openInstaller) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(updates, updates.state.phase) {
        if (updates.state.phase == UpdatePhase.READY && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            updates.resumePendingInstall(openInstaller)
        }
    }
    return { updates.install(openInstaller) { intent: Intent -> permission.launch(intent) } }
}

@Composable internal fun AppLaunchPrompts(updates: AppUpdates, announcements: AppAnnouncements, onViewUpdate: () -> Unit) {
    val release = updates.state.release
    val notice = announcements.current?.takeIf { it.active(System.currentTimeMillis()) }
    var readingId by rememberSaveable { mutableStateOf<String?>(null) }
    val checking = updates.state.phase == UpdatePhase.IDLE || updates.state.phase == UpdatePhase.CHECKING
    if (notice != null && (readingId == notice.id || (!checking && !updates.prompt))) {
        LaunchedEffect(notice.id) { readingId = notice.id }
        val dismiss = { announcements.dismiss(notice.id) }
        AlertDialog(onDismissRequest = dismiss,
            title = { Text(notice.title) },
            text = { Text(notice.message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(dismiss, Modifier.heightIn(min = 48.dp)) { Text("Got it") } })
    } else if (updates.prompt && release != null) {
        val downloaded = updates.state.phase == UpdatePhase.READY
        val version = "Kitna ${release.version}${if (release.preview) " preview" else ""}"
        AlertDialog(
            onDismissRequest = updates::dismissPrompt,
            title = { Text(if (downloaded) "$version is ready to install" else "$version is available") },
            text = { Text(if (downloaded) "Open App updates to install the version you downloaded." else "Review the changes and update directly to ${release.version}. Your records and receipts stay on this phone.") },
            confirmButton = { TextButton({ updates.dismissPrompt(); onViewUpdate() }) { Text("View update") } },
            dismissButton = { TextButton(updates::dismissPrompt) { Text("Later") } }
        )
    }
}

@Composable internal fun AppUpdatesScreen(updates: AppUpdates, onBack: () -> Unit) {
    val state = updates.state
    val release = state.release
    val install = updateInstaller(updates)
    val uriHandler = LocalUriHandler.current
    var browserError by remember(state.phase) { mutableStateOf(false) }
    LaunchedEffect(updates) { updates.check() }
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
                if (state.phase == UpdatePhase.ERROR) {
                    TextButton(onClick = {
                        try { uriHandler.openUri("https://github.com/${AppRelease.REPOSITORY}/releases") }
                        catch (_: IllegalArgumentException) { browserError = true }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Open GitHub releases") }
                    if (browserError) Text("Enable a browser to open GitHub releases.", color = MaterialTheme.colorScheme.error)
                }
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
            if (release != null && state.phase !in setOf(UpdatePhase.CURRENT, UpdatePhase.CHECKING, UpdatePhase.ERROR) && release.notes.isNotBlank()) MangaPanel {
                Text("What's new", style = MaterialTheme.typography.titleLarge)
                Text(release.notes, style = MaterialTheme.typography.bodyMedium)
            }
            Text("Kitna checks GitHub for the newest version in your selected channel before downloading or installing an update. Android will ask you to confirm installation.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
