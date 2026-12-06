package app.kitna

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.ExternalResource
import app.kitna.data.AppUpdateMetadataSource
import app.kitna.data.AppUpdateSources

/** Runs before the Activity rule so no ViewModel opens a previous test's book. */
class CleanLocalBookRule : ExternalResource() {
    override fun before() {
        app.kitna.data.KitnaRuntime.resetForTests()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("kitna.db")
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().putString("theme", "System").commit()
        context.getSharedPreferences("onboarding", Context.MODE_PRIVATE).edit().putBoolean("complete", true).commit()
        context.getSharedPreferences("permission_requests", Context.MODE_PRIVATE).edit().clear().putBoolean("intro_complete", true).putBoolean("shared_reminder_shown", true).commit()
        AppUpdateSources.metadataFactory = { AppUpdateMetadataSource { "[$cachedUpdateRelease]" } }
        AppUpdateSources.readAnnouncement = { "null" }
        context.getSharedPreferences("app_updates", Context.MODE_PRIVATE).edit().clear()
            .putInt("checked_version_code", BuildConfig.VERSION_CODE)
            .putLong("last_successful_check", System.currentTimeMillis()).putString("last_release", cachedUpdateRelease).commit()
    }
    override fun after() {
        // Close Room while this test's SQLite environment is still active.
        app.kitna.data.KitnaRuntime.resetForTests()
        AppUpdateSources.reset()
    }
}

/** A complete deterministic release fixture, including the same trust metadata as production. */
internal val cachedUpdateRelease = """{"tag_name":"v0.0.0","draft":false,"prerelease":false,"body":"Test release","assets":[{"name":"Kitna-0.0.0.apk","size":1234,"digest":"sha256:${"a".repeat(64)}","browser_download_url":"https://github.com/MT-Studio-dev/Kitna/releases/download/v0.0.0/Kitna-0.0.0.apk"}]}"""
