package app.kitna.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val ANNOUNCEMENT_URL = "https://raw.githubusercontent.com/MT-Studio-dev/Kitna/main/announcements/current.json"
internal const val OPEN_CHECK_INTERVAL_MS = 60_000L

@Serializable
internal data class AppAnnouncement(val id: String, val title: String, val message: String, val expiresAt: Long) {
    fun active(nowMillis: Long) = expiresAt > nowMillis / 1000
}

internal class AppAnnouncements(
    context: Context,
    private val scope: CoroutineScope,
    private val read: suspend () -> String = AppUpdateSources.readAnnouncement,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val preferences = context.getSharedPreferences("announcements", Context.MODE_PRIVATE)
    private var request: Job? = null
    private var lastCheck: Long? = null
    var current by mutableStateOf<AppAnnouncement?>(null)
        private set

    fun onOpen() {
        val time = now()
        if (current?.active(time) == false) current = null
        if (request?.isActive == true || lastCheck?.let { time - it in 0 until OPEN_CHECK_INTERVAL_MS } == true) return
        lastCheck = time
        request = scope.launch {
            try {
                val item = Json.decodeFromString<AppAnnouncement?>(read())
                current = item?.takeIf {
                    it.active(now()) && it.id.matches(Regex("[A-Za-z0-9_-]{1,80}")) &&
                        it.title.isNotBlank() && it.title.length <= 100 && it.message.isNotBlank() && it.message.length <= 1500 &&
                        it.id != preferences.getString("dismissed_id", null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current = null
            }
        }
    }

    fun dismiss(id: String) {
        if (current?.id != id) return
        preferences.edit().putString("dismissed_id", id).apply()
        current = null
    }
}

internal suspend fun readPublishedAnnouncement(): String = withContext(Dispatchers.IO) {
    UpdateHttp.readText(ANNOUNCEMENT_URL, 12 * 1024)
}
