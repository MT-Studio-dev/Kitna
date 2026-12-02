package app.kitna.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import app.kitna.data.ActivityNotifications

/** A denied permission never prevents recording or sharing expenses. */
@Composable internal fun rememberNotificationPermissionRequest(onResult: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("permission_requests", Context.MODE_PRIVATE) }
    val notifications = remember(context) { ActivityNotifications(context) }
    val result by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifications.refreshSchedule()
        result()
    }
    return {
        notifications.setEnabled(true)
        if (Build.VERSION.SDK_INT >= 33 && !notifications.permissionGranted()) {
            val requested = preferences.getBoolean("notifications_requested", false)
            val activity = context as? Activity
            if (requested && activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false) {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            } else {
                preferences.edit().putBoolean("notifications_requested", true).apply()
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (!notifications.permissionGranted() || notifications.channelBlocked()) {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
}

@Composable internal fun AppPermissionsHost(ready: Boolean, sharedActivityNeeded: Boolean): Boolean {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("permission_requests", Context.MODE_PRIVATE) }
    val notifications = remember(context) { ActivityNotifications(context) }
    val requestNotifications = rememberNotificationPermissionRequest()
    var introductory by remember { mutableStateOf(false) }
    var contextual by remember { mutableStateOf(false) }
    LaunchedEffect(ready) {
        if (ready && !preferences.getBoolean("intro_complete", false)) {
            if (notifications.enabled() && notifications.permissionGranted()) {
                preferences.edit().putBoolean("intro_complete", true).apply()
            } else introductory = true
        }
    }
    LaunchedEffect(ready, sharedActivityNeeded, introductory) {
        if (ready && sharedActivityNeeded && !introductory && preferences.getBoolean("intro_complete", false) &&
            !preferences.getBoolean("shared_reminder_shown", false) && !notifications.permissionGranted()) {
            preferences.edit().putBoolean("shared_reminder_shown", true).apply()
            contextual = true
        }
    }
    if (introductory || contextual) {
        fun dismiss() {
            if (introductory) {
                preferences.edit().putBoolean("intro_complete", true)
                    .putBoolean("shared_reminder_shown", sharedActivityNeeded).apply()
            }
            introductory = false; contextual = false
        }
        AlertDialog(onDismissRequest = { dismiss() },
            title = { Text(if (contextual) "Keep up with your group" else "Allow helpful notifications?") },
            text = { Text("Get notified about shared expenses, repayments and group changes. You can keep using Kitna if you skip this. Contacts and receipt photos are chosen individually when you need them.") },
            confirmButton = { TextButton({ dismiss(); requestNotifications() }) { Text("Allow notifications") } },
            dismissButton = { TextButton({ dismiss() }) { Text("Not now") } })
    }
    return introductory || contextual
}
