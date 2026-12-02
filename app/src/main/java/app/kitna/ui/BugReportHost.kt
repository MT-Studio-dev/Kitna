@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.kitna.data.BugReportArchive
import app.kitna.data.BugReportController
import app.kitna.data.BugReportDraft
import app.kitna.data.DiagnosticLog
import app.kitna.data.ForegroundShakeListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Place alongside KitnaApp in the activity's theme. Screens may call controller.open(). */
@Composable fun BugReportHost(activity: ComponentActivity, controller: BugReportController) {
    val scope = rememberCoroutineScope()
    val draft by controller.draft.collectAsState()
    val shakeEnabled by controller.shakeEnabled.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val listener = remember(activity, controller) { ForegroundShakeListener(activity) { controller.open() } }
    DisposableEffect(activity, controller) {
        DiagnosticLog.initialize(activity)
        controller.attach { scope.launch { controller.capture() } }
        onDispose { controller.attach(null) }
    }
    DisposableEffect(lifecycle, listener, shakeEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { DiagnosticLog.event("app_resumed"); if (shakeEnabled) listener.start() }
                Lifecycle.Event.ON_PAUSE -> { listener.stop(); DiagnosticLog.event("app_paused") }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (shakeEnabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) listener.start()
        onDispose { lifecycle.removeObserver(observer); listener.stop() }
    }
    draft?.let { value -> BugReportSheet(value, controller::dismiss) }
}

@Composable fun ShakeToReportSetting(controller: BugReportController) {
    val checked by controller.shakeEnabled.collectAsState()
    ReportOption("Shake to report a bug", "Shake your phone while Kitna is open. You review the screenshot and diagnostics before sharing.", checked, true, controller::setShakeEnabled)
}

@Composable
internal fun BugReportSheet(draft: BugReportDraft, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var description by rememberSaveable(draft.capturedAt) { mutableStateOf("") }
    var screenshot by rememberSaveable(draft.capturedAt) { mutableStateOf(draft.screenshot != null) }
    var logs by rememberSaveable(draft.capturedAt) { mutableStateOf(true) }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !busy || it != SheetValue.Hidden })
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Report a bug", style = MaterialTheme.typography.headlineSmall)
            Text("Describe what happened and what you expected. Choose an app to share the report with support.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(description, { description = it.take(4000); error = null }, label = { Text("What happened?") }, minLines = 3, maxLines = 8, enabled = !busy, modifier = Modifier.fillMaxWidth())
            if (draft.screenshot != null) {
                ReportOption("Include screenshot", "This is the app screen from before this report opened. Visible names and amounts may appear in it.", screenshot, !busy) { screenshot = it }
                if (screenshot) Image(draft.screenshot.asImageBitmap(), contentDescription = "Screenshot to include in bug report", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp))
            }
            draft.captureNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            HorizontalDivider()
            ReportOption("Include diagnostics", "Recent app events and error types. Account details and expense records are excluded from these logs. App version and device model are always included in the report.", logs, !busy) { logs = it }
            if (logs) {
                TextButton({ showLogs = !showLogs }, enabled = !busy) { Text(if (showLogs) "Hide diagnostics" else "Review diagnostics") }
                if (showLogs) Text(draft.diagnostics.ifBlank { "No recent diagnostic events." }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
            }
            Text("Nothing is sent automatically. You can cancel from the share sheet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
            Button(onClick = {
                if (!busy) { busy = true; error = null; scope.launch {
                    try {
                        val file = BugReportArchive.create(context, draft, description.trim(), screenshot, logs)
                        BugReportArchive.share(context, file)
                        DiagnosticLog.event("bug_report_share_opened")
                        busy = false
                        onDismiss()
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        DiagnosticLog.failure("bug_report_share", failure)
                        error = "Could not share the report. Please try again or choose another sharing app."
                    } finally { busy = false }
                } }
            }, enabled = !busy && description.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Text(if (busy) "Preparing report…" else "Share report")
            }
            TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
}

@Composable
private fun ReportOption(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
