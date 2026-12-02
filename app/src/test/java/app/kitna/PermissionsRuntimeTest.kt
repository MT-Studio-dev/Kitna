package app.kitna

import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.data.ActivityNotifications
import app.kitna.ui.AppPermissionsHost
import app.kitna.ui.MangaTheme
import app.kitna.ui.NotificationSettingsScreen
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PermissionsRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val preferences get() = compose.activity.getSharedPreferences("permission_requests", Context.MODE_PRIVATE)
    @Before fun clearPermissions() {
        preferences.edit().clear().commit()
        ActivityNotifications(compose.activity).setEnabled(false)
    }
    @Test fun firstOpenWaitsUntilReadyAndDeclineDoesNotBlockTheBookOrRepeat() {
        val ready = mutableStateOf(false)
        compose.setContent { MangaTheme(false) { AppPermissionsHost(ready.value, false) } }
        compose.onNodeWithText("Allow helpful notifications?").assertDoesNotExist()
        compose.runOnIdle { ready.value = true }
        compose.onNodeWithText("Allow helpful notifications?").assertIsDisplayed()
        compose.onNodeWithText("Not now").performClick()
        assertTrue(preferences.getBoolean("intro_complete", false))
        assertFalse(ActivityNotifications(compose.activity).enabled())
        compose.runOnIdle { ready.value = false }; compose.waitForIdle()
        compose.runOnIdle { ready.value = true }
        compose.onNodeWithText("Allow helpful notifications?").assertDoesNotExist()
    }
    @Test fun allowEnablesAlertsWithoutRequiringAnAccount() {
        compose.setContent { MangaTheme(false) { AppPermissionsHost(true, false) } }
        compose.onNodeWithText("Allow notifications").performClick()
        compose.onNodeWithText("Allow helpful notifications?").assertDoesNotExist()
        assertTrue(ActivityNotifications(compose.activity).enabled())
        assertTrue(preferences.getBoolean("intro_complete", false))
    }
    @Test fun existingNotificationOptInIsKeptWithoutAnotherIntro() {
        ActivityNotifications(compose.activity).setEnabled(true)
        compose.setContent { MangaTheme(false) { AppPermissionsHost(true, false) } }
        compose.waitForIdle()
        compose.onNodeWithText("Allow helpful notifications?").assertDoesNotExist()
        assertTrue(preferences.getBoolean("intro_complete", false))
        assertTrue(ActivityNotifications(compose.activity).enabled())
    }
    @Test @Config(sdk = [33]) fun notificationPermissionUsesAndroidDialogAndRetriesWhenSharedActivityNeedsIt() {
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val shared = mutableStateOf(false)
        compose.setContent { MangaTheme(false) { AppPermissionsHost(true, shared.value) } }
        compose.onNodeWithText("Allow notifications").performClick()
        val first = shadowOf(compose.activity).lastRequestedPermission
        assertArrayEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), first.requestedPermissions)
        compose.runOnUiThread { compose.activity.onRequestPermissionsResult(first.requestCode, first.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)) }
        shadowOf(compose.activity.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, true)
        compose.runOnIdle { shared.value = true }
        compose.onNodeWithText("Keep up with your group").assertIsDisplayed()
        compose.onNodeWithText("Allow notifications").performClick()
        val second = shadowOf(compose.activity).lastRequestedPermission
        assertNotSame(first, second)
        assertArrayEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), second.requestedPermissions)
        assertTrue(preferences.getBoolean("shared_reminder_shown", false))
    }
    @Test @Config(sdk = [33]) fun permanentlyDeniedPermissionOpensAndroidSettingsFromTheFeature() {
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        preferences.edit().putBoolean("notifications_requested", true).commit()
        shadowOf(compose.activity.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, false)
        compose.setContent { MangaTheme(false) { NotificationSettingsScreen {} } }
        compose.onNodeWithText("Shared group activity").performClick()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
        assertNull(shadowOf(compose.activity).lastRequestedPermission)
    }
}
