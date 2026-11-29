@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.kitna.data.ActivityNotifications
import app.kitna.data.NotificationCategory

@Composable internal fun NotificationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val notifications = remember(context) { ActivityNotifications(context) }
    var enabled by remember { mutableStateOf(notifications.enabled()) }
    var allowed by remember { mutableStateOf(notifications.permissionGranted()) }
    var channelBlocked by remember { mutableStateOf(notifications.channelBlocked()) }
    var categories by remember { mutableStateOf(notifications.categories()) }
    val refresh = {
        enabled = notifications.enabled()
        allowed = notifications.permissionGranted()
        channelBlocked = notifications.channelBlocked()
        categories = notifications.categories()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifications.refreshSchedule()
        refresh()
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, notifications) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifications.refreshSchedule()
                refresh()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("Notifications") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            MangaPanel {
                AlertSwitch("Shared group activity", "Get alerts from your shared groups when signed in.", enabled) { value ->
                    notifications.setEnabled(value)
                    refresh()
                    if (value && Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (enabled && (!allowed || channelBlocked)) Text(
                    "Allow Kitna notifications in Android settings to receive these alerts.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            MangaPanel {
                Text("Alert types", style = MaterialTheme.typography.titleMedium)
                AlertSwitch("Expenses", "New and changed expenses.", categories[NotificationCategory.EXPENSES] == true, enabled) {
                    notifications.setCategoryEnabled(NotificationCategory.EXPENSES, it)
                    refresh()
                }
                HorizontalDivider()
                AlertSwitch("Repayments", "New and changed payments recorded in Kitna.", categories[NotificationCategory.REPAYMENTS] == true, enabled) {
                    notifications.setCategoryEnabled(NotificationCategory.REPAYMENTS, it)
                    refresh()
                }
                HorizontalDivider()
                AlertSwitch("Group updates", "Comments, member activity and group changes.", categories[NotificationCategory.GROUP_UPDATES] == true, enabled) {
                    notifications.setCategoryEnabled(NotificationCategory.GROUP_UPDATES, it)
                    refresh()
                }
            }
            Text(
                "Kitna checks for updates while open and periodically in the background. Alert previews keep amounts and receipts private.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) },
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Android notification settings") }
        }
    }
}

@Composable
private fun AlertSwitch(title: String, description: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val fade = if (enabled) 1f else 0.65f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = fade))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = fade))
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
