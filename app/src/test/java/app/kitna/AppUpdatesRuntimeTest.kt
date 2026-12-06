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
    private fun release(preview: Boolean = false, version: String = "99.0.0"): String = Json.parseToJsonElement(cachedUpdateRelease).jsonObject.let { old ->
        JsonObject(old.toMutableMap().apply {
            put("tag_name", JsonPrimitive("v$version")); put("prerelease", JsonPrimitive(preview))
            put("assets", JsonArray(listOf(buildJsonObject {
                put("name", "Kitna-$version.apk"); put("size", 1234); put("digest", "sha256:${"a".repeat(64)}")
                put("browser_download_url", "https://github.com/MT-Studio-dev/Kitna/releases/download/v$version/Kitna-$version.apk")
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

    @Test fun startupReplacesACachedOfferAndRemembersLaterForTheLatestTag() = runBlocking {
        preferences.edit().putString("last_release", release(version = "99.0.2"))
            .putInt("checked_version_code", BuildConfig.VERSION_CODE).putLong("last_successful_check", System.currentTimeMillis()).commit()
        val feed = AppUpdateMetadataSource { "[${release(version = "99.0.10")},${release(version = "99.0.2")}]" }
        val updates = AppUpdates(context, this, feed)
        updates.initialize(); finished(updates)
        assertEquals(UpdatePhase.AVAILABLE, updates.state.phase)
        assertEquals("v99.0.10", updates.state.release?.tag)
        assertTrue(updates.prompt)
        updates.dismissPrompt()
        val restarted = AppUpdates(context, this, feed)
        restarted.initialize(); finished(restarted)
        assertEquals(UpdatePhase.AVAILABLE, restarted.state.phase)
        assertFalse(restarted.prompt)
    }

    @Test fun cachedCurrentAppliesOnlyToTheBuildThatCheckedIt() = runBlocking {
        var requests = 0
        val source = AppUpdateMetadataSource { requests++; "[$cachedUpdateRelease]" }
        suspend fun start() {
            val updates = AppUpdates(context, this, source)
            updates.initialize(); finished(updates)
            assertEquals(UpdatePhase.CURRENT, updates.state.phase)
        }
        start()
        start()
        assertEquals(1, requests)
        preferences.edit().putInt("checked_version_code", BuildConfig.VERSION_CODE - 1).commit()
        start()
        assertEquals(2, requests)
        preferences.edit().remove("checked_version_code").commit()
        start()
        assertEquals(3, requests)
    }

    @Test fun reopeningAfterAPublicationPromptsEvenWithATodaysCurrentOrSnoozedResult() = runBlocking {
        var feed = "[$cachedUpdateRelease]"
        val updates = AppUpdates(context, this, AppUpdateMetadataSource { feed })
        updates.initialize(); finished(updates)
        feed = "[${release()}]"
        fun reopen() {
            preferences.edit().putLong("last_successful_check", System.currentTimeMillis() - 120_000).commit()
            updates.onForeground()
        }
        reopen(); yield(); coroutineContext.job.children.toList().joinAll()
        assertTrue(updates.prompt)
        updates.dismissPrompt()
        reopen(); yield(); coroutineContext.job.children.toList().joinAll()
        assertFalse(updates.prompt)
        preferences.edit().putLong("dismissed_at", System.currentTimeMillis() - 25 * 60 * 60 * 1000L).commit()
        reopen(); yield(); coroutineContext.job.children.toList().joinAll()
        assertTrue(updates.prompt)
    }

    @Test fun downloadRequestsOnlyTheNewestEligibleApkEvenIfTheOfferHasChanged() = runBlocking {
        preferences.edit().putBoolean("include_previews", false).commit()
        val first = release(version = "99.0.2")
        val latest = release(version = "99.0.10")
        var feed = "[$first]"
        val requestedUrls = mutableListOf<String>()
        val updates = AppUpdates(context, this, AppUpdateMetadataSource { feed }) { release, _, _ ->
            requestedUrls.add(release.apkUrl)
            throw IOException("Test transfer interrupted")
        }
        updates.check(); finished(updates)
        feed = "[$latest,${release(preview = true, version = "100.0.0")},$first]"
        updates.download()
        yield(); coroutineContext.job.children.toList().joinAll()
        assertEquals(listOf(AppRelease.parse(latest).apkUrl), requestedUrls)
        assertEquals("v99.0.10", updates.state.release?.tag)
    }

    @Test fun aWithdrawnOfferOrFailedFreshCheckDoesNotStartADownload() = runBlocking {
        var feed = "[${release()}]"
        val updates = AppUpdates(context, this, AppUpdateMetadataSource { if (feed.isEmpty()) throw IOException("Offline") else feed }) { _, _, _ ->
            fail("An obsolete APK was requested")
        }
        updates.check(); finished(updates)
        feed = "[$cachedUpdateRelease]"
        updates.download(); yield(); coroutineContext.job.children.toList().joinAll()
        assertEquals(UpdatePhase.CURRENT, updates.state.phase)
        feed = "[${release()}]"
        updates.check(); finished(updates)
        feed = ""
        updates.download(); yield(); coroutineContext.job.children.toList().joinAll()
        assertEquals(UpdatePhase.ERROR, updates.state.phase)
    }
}
