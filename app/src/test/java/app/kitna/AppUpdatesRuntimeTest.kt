package app.kitna

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.kitna.data.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppUpdatesRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val preferences get() = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    @Before fun clear() { preferences.edit().clear().commit() }
    private fun release(preview: Boolean = false): String = Json.parseToJsonElement(cachedUpdateRelease).jsonObject.let { old ->
        JsonObject(old.toMutableMap().apply {
            put("tag_name", JsonPrimitive("v99.0.0")); put("prerelease", JsonPrimitive(preview))
            put("assets", JsonArray(listOf(buildJsonObject {
                put("name", "Kitna-99.0.0.apk"); put("size", 1234); put("digest", "sha256:${"a".repeat(64)}")
                put("browser_download_url", "https://github.com/MT-Studio-dev/Kitna/releases/download/v99.0.0/Kitna-99.0.0.apk")
            })))
        }).toString()
    }
    private suspend fun finished(updates: AppUpdates) = withTimeout(5000) {
        while (updates.state.phase in setOf(UpdatePhase.IDLE, UpdatePhase.CHECKING)) delay(10)
        yield()
    }

    @Test fun manualChecksDistinguishNewVersionsFromCurrentVersions() = runBlocking {
        var metadata = "[${release()}]"
        val updates = AppUpdates(context, this, AppUpdateMetadataSource { metadata })
        updates.check(); finished(updates)
        assertEquals(UpdatePhase.AVAILABLE, updates.state.phase)
        metadata = "[$cachedUpdateRelease]"
        updates.check(); finished(updates)
        assertEquals(UpdatePhase.CURRENT, updates.state.phase)
        assertNotNull(preferences.getString("last_release", null))
    }

    @Test fun networkAndEmptyReleaseErrorsNeverClaimTheInstalledVersionIsLatest() = runBlocking {
        val disconnected = AppUpdates(context, this, AppUpdateMetadataSource { throw IOException("Offline") })
        disconnected.check(); finished(disconnected)
        assertEquals(UpdatePhase.ERROR, disconnected.state.phase)
        assertTrue(disconnected.state.message.orEmpty().contains("Offline"))
        val empty = AppUpdates(context, this, AppUpdateMetadataSource { "[]" })
        empty.check(); finished(empty)
        assertEquals(UpdatePhase.ERROR, empty.state.phase)
    }

    @Test fun channelChangesRefetchAndPersistWithoutSilentlyAcceptingAPreview() = runBlocking {
        preferences.edit().putBoolean("include_previews", false).commit()
        var requests = 0
        val updates = AppUpdates(context, this, AppUpdateMetadataSource { requests++; "[${release(preview = true)}]" })
        updates.check(); finished(updates)
        assertEquals(UpdatePhase.ERROR, updates.state.phase)
        updates.choosePreviewChannel(true); finished(updates)
        assertEquals(UpdatePhase.AVAILABLE, updates.state.phase)
        assertTrue(updates.state.release!!.preview)
        assertTrue(preferences.getBoolean("include_previews", false))
        assertEquals(2, requests)
    }

    @Test fun cachedAvailabilityAndLaterChoiceSurviveRestartsWithoutUnnecessaryRequests() = runBlocking {
        preferences.edit().putString("last_release", release()).putLong("last_successful_check", System.currentTimeMillis()).commit()
        val noNetwork = AppUpdateMetadataSource { error("A fresh cached release should avoid HTTP.") }
        val updates = AppUpdates(context, this, noNetwork)
        updates.initialize(); finished(updates)
        assertEquals(UpdatePhase.AVAILABLE, updates.state.phase)
        assertTrue(updates.prompt)
        updates.dismissPrompt()
        val restarted = AppUpdates(context, this, noNetwork)
        restarted.initialize(); finished(restarted)
        assertEquals(UpdatePhase.AVAILABLE, restarted.state.phase)
        assertFalse(restarted.prompt)
    }
}
