package app.kitna

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.kitna.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppUpdateInstallationRecoveryTest {
    private fun markReady(updates: AppUpdates, release: AppRelease, hash: String) {
        AppUpdates::class.java.getDeclaredMethod("setState", AppUpdateState::class.java).apply { isAccessible = true }
            .invoke(updates, AppUpdateState(UpdatePhase.READY, release))
        AppUpdates::class.java.getDeclaredField("readyHash").apply { isAccessible = true }.set(updates, hash)
    }

    @Test fun anIncompleteSavedDownloadReturnsToDownloadAndClearsItsReadyMetadata() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        val metadata = cachedUpdateRelease.replace("0.0.0", "99.0.0")
        val release = AppRelease.parse(metadata)
        val saved = File(context.filesDir, "updates/kitna-update.apk")
        checkNotNull(saved.parentFile).mkdirs()
        saved.writeBytes(byteArrayOf(1, 2, 3))
        preferences.edit().clear().putString("ready_release", metadata).putString("ready_hash", "a".repeat(64)).commit()
        var metadataRequests = 0
        val updates = AppUpdates(context, this, AppUpdateMetadataSource { metadataRequests++; "[$metadata]" })
        // Seed the post-download UI boundary, then exercise the real verifier with a truncated file.
        // This test establishes recovery behavior; it makes no APK signing-validation claim.
        markReady(updates, release, "a".repeat(64))
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        try {
            updates.install({ fail("An incomplete file must never reach the installer.") }) { fail("An allowed source should not launch permission settings.") }
            withTimeout(5000) { while (updates.state.phase != UpdatePhase.AVAILABLE) delay(10) }
            assertEquals(release, updates.state.release)
            assertTrue(updates.state.message.orEmpty().contains("Download it again"))
            assertFalse(preferences.contains("ready_release"))
            assertFalse(preferences.contains("ready_hash"))
            assertFalse(saved.exists())
            assertEquals(1, metadataRequests)
        } finally {
            saved.delete()
            preferences.edit().clear().commit()
            shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        }
    }

    @Test fun offlineRetryKeepsTheFileButSupersededDownloadNeverReachesAndroid() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        val intermediate = cachedUpdateRelease.replace("0.0.0", "99.0.2")
        val latest = cachedUpdateRelease.replace("0.0.0", "99.0.10")
        val hash = "a".repeat(64)
        val saved = File(context.filesDir, "updates/kitna-update.apk")
        saved.parentFile!!.mkdirs()
        saved.writeBytes(byteArrayOf(1))
        preferences.edit().clear().putString("ready_release", intermediate).putString("ready_hash", hash).commit()
        var online = false
        val updates = AppUpdates(context, this, AppUpdateMetadataSource {
            if (!online) throw java.io.IOException("Offline")
            "[$latest,$intermediate]"
        })
        markReady(updates, AppRelease.parse(intermediate), hash)
        suspend fun install() {
            updates.install({ fail("The older APK reached Android.") }) { fail("An obsolete APK requested install permission.") }
            yield(); coroutineContext.job.children.toList().joinAll()
        }
        try {
            install()
            assertEquals(UpdatePhase.READY, updates.state.phase)
            assertTrue(updates.state.message.orEmpty().contains("Offline"))
            assertTrue(saved.isFile)
            online = true
            install()
            assertEquals(UpdatePhase.AVAILABLE, updates.state.phase)
            assertEquals("v99.0.10", updates.state.release?.tag)
            assertFalse(preferences.contains("ready_release"))
            assertFalse(preferences.contains("ready_hash"))
            assertFalse(saved.exists())
        } finally {
            saved.delete()
            preferences.edit().clear().commit()
        }
    }
}
