package app.kitna

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.kitna.data.AppAnnouncement
import app.kitna.data.AppAnnouncements
import app.kitna.data.OPEN_CHECK_INTERVAL_MS
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppAnnouncementsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var time = 1_800_000_000_000L
    private fun notice(id: String, expiresAt: Long = time / 1000 + 60) =
        Json.encodeToString(AppAnnouncement(id, "Weekend event", "Friday at 6.\nEveryone is welcome.", expiresAt))
    @Before fun reset() { context.getSharedPreferences("announcements", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun aDismissedAnnouncementSurvivesRestartAndANewIdIsShown() = runBlocking {
        var feed = notice("first")
        fun controller() = AppAnnouncements(context, this, { feed }, { time })
        val first = controller()
        first.onOpen(); coroutineContext.job.children.toList().joinAll()
        assertEquals("first", first.current?.id)
        first.dismiss("first")
        val restarted = controller()
        restarted.onOpen(); coroutineContext.job.children.toList().joinAll()
        assertNull(restarted.current)
        time += OPEN_CHECK_INTERVAL_MS
        feed = notice("next")
        restarted.onOpen(); coroutineContext.job.children.toList().joinAll()
        assertEquals("next", restarted.current?.id)
        restarted.dismiss("first")
        assertEquals("next", restarted.current?.id)
    }

    @Test fun foregroundChecksCoalesceAndExpiredWithdrawnOrInvalidMessagesStayHidden() = runBlocking {
        var requests = 0
        var feed = notice("first", time / 1000 + 1)
        val messages = AppAnnouncements(context, this, { requests++; feed }, { time })
        messages.onOpen(); messages.onOpen(); coroutineContext.job.children.toList().joinAll()
        assertEquals("first", messages.current?.id)
        time += 1000
        messages.onOpen()
        assertNull(messages.current)
        assertEquals(1, requests)
        for (content in listOf(notice("expired", time / 1000), "null", "invalid", notice("invalid/id"))) {
            feed = content
            time += OPEN_CHECK_INTERVAL_MS
            messages.onOpen(); coroutineContext.job.children.toList().joinAll()
            assertNull(messages.current)
        }
        assertEquals(5, requests)
    }
}
