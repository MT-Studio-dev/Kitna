package app.kitna.data

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import app.kitna.MainActivity
import app.kitna.core.RemoteActivity
import app.kitna.core.SharedSnapshot
import kotlinx.coroutines.*

enum class NotificationCategory(val preferenceKey: String, val notificationId: Int, val updateLabel: String) {
    EXPENSES("expenses", 11, "Expense updates"),
    REPAYMENTS("repayments", 12, "Repayment updates"),
    GROUP_UPDATES("group_updates", 13, "Other group updates")
}

/** All delivery and cursor changes are serialized across foreground and scheduled sync. */
class ActivityNotifications(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("activity_notifications", Context.MODE_PRIVATE)
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    fun enabled() = preferences.getBoolean("enabled", false)
    fun categoryEnabled(category: NotificationCategory) = preferences.getBoolean("category:${category.preferenceKey}", true)
    fun categories(): Map<NotificationCategory, Boolean> = NotificationCategory.entries.associateWith(::categoryEnabled)
    fun setCategoryEnabled(category: NotificationCategory, value: Boolean) = synchronized(lock) {
        check(preferences.edit().putBoolean("category:${category.preferenceKey}", value).commit())
        if (!value) manager.activeNotifications.filter { it.id == category.notificationId }.forEach { manager.cancel(it.tag, it.id) }
        // Old combined alerts cannot be separated after posting.
        manager.activeNotifications.filter { it.id == 1 }.forEach { manager.cancel(it.tag, it.id) }
        refreshSchedule()
    }
    fun channelBlocked(): Boolean = manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    fun permissionGranted(): Boolean = (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled()
    fun setEnabled(value: Boolean) = synchronized(lock) {
        check(preferences.edit().putBoolean("enabled", value).commit())
        if (!value) manager.cancelAll()
        refreshSchedule()
    }
    fun setActiveAccount(accountId: String?) = synchronized(lock) {
        if (preferences.getString("account", null) != accountId) {
            // A sign-in starts a new baseline. Never replay activity from a prior session.
            val edit = preferences.edit()
            preferences.all.keys.filter { it.startsWith("cursor:") }.forEach(edit::remove)
            check(edit.putString("account", accountId).commit())
            manager.cancelAll()
        }
        refreshSchedule()
    }
    fun cancelGroup(accountId: String, localGroupId: String) = synchronized(lock) {
        manager.cancel("$accountId:$localGroupId", 1)
        NotificationCategory.entries.forEach { manager.cancel("$accountId:$localGroupId", it.notificationId) }
        preferences.edit().remove("cursor:$accountId:$localGroupId:time").remove("cursor:$accountId:$localGroupId:ids").commit()
    }
    fun onAcceptedSnapshot(accountId: String, localGroupId: String, snapshot: SharedSnapshot, previous: SharedSnapshot? = null) = synchronized(lock) {
        if (preferences.getString("account", null) != accountId) return@synchronized
        val key = "cursor:$accountId:$localGroupId"
        val activity = snapshot.activity.filter { it.actorId != null }
        val latest = activity.maxOfOrNull { it.time } ?: 0L
        val old = preferences.getLong("$key:time", -1L)
        val seen = preferences.getStringSet("$key:ids", emptySet()).orEmpty()
        val unseen = if (old < 0) emptyList() else activity.filter { it.actorId != accountId && (it.time > old || it.time == old && it.id !in seen) }
        val high = maxOf(latest, old, 0L)
        val ids = activity.filter { it.time == high }.map { it.id }.toSet() + if (high == old) seen else emptySet()
        // Advance even while disabled, so enabling never produces a history flood.
        check(preferences.edit().putLong("$key:time", high).putStringSet("$key:ids", ids).commit())
        if (unseen.isNotEmpty() && enabled() && permissionGranted() && !channelBlocked()) {
            ensureChannel()
            val intent = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setData(Uri.Builder().scheme("app.kitna").authority("group").appendQueryParameter("id", localGroupId).build())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = PendingIntent.getActivity(app, localGroupId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val public = NotificationBranding.apply(app, Notification.Builder(app, CHANNEL), includeLargeIcon = false)
                .setContentTitle("Kitna").setContentText("Your shared groups have new activity.").build()
            manager.cancel("$accountId:$localGroupId", 1)
            for (category in changedCategories(accountId, snapshot, previous, unseen).filter(::categoryEnabled)) {
                val notification = NotificationBranding.apply(app, Notification.Builder(app, CHANNEL))
                    .setContentTitle(snapshot.group.name).setContentText(category.updateLabel)
                    .setContentIntent(pending).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
                    .setCategory(Notification.CATEGORY_SOCIAL).setOnlyAlertOnce(true).build()
                manager.notify("$accountId:$localGroupId", category.notificationId, notification)
            }
        }
    }
    fun refreshSchedule() = synchronized(lock) {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        if (enabled() && categories().any { it.value } && permissionGranted() && !channelBlocked() && preferences.getString("account", null) != null) {
            ensureChannel()
            if (scheduler.getPendingJob(JOB) == null) scheduler.schedule(JobInfo.Builder(JOB, ComponentName(app, SharedActivityJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15 * 60 * 1000L).setPersisted(true).build())
        } else scheduler.cancel(JOB)
    }
    private fun ensureChannel() { manager.createNotificationChannel(NotificationChannel(CHANNEL, "Shared group activity", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Updates from friends in your shared Kitna groups"; lockscreenVisibility = Notification.VISIBILITY_PRIVATE }) }
    private fun changedCategories(accountId: String, snapshot: SharedSnapshot, previous: SharedSnapshot?, unseen: List<RemoteActivity>): Set<NotificationCategory> {
        val old = previous?.records.orEmpty().associateBy { it.kind to it.id }
        val actors = unseen.mapNotNull { it.actorId }.toSet()
        val changed = snapshot.records.filter { record ->
            record.actorId != null && record.actorId != accountId && record.actorId in actors && !record.imported &&
                record.version > (old[record.kind to record.id]?.version ?: 0)
        }
        val categories = changed.mapTo(mutableSetOf()) { when (it.kind) {
            "expense" -> NotificationCategory.EXPENSES
            "settlement" -> NotificationCategory.REPAYMENTS
            else -> NotificationCategory.GROUP_UPDATES
        } }
        val oldRevisionIds = previous?.revisions.orEmpty().mapTo(mutableSetOf()) { it.id }
        if (snapshot.revisions.any { revision -> revision.id !in oldRevisionIds && revision.actorId != accountId &&
                unseen.any { it.actorId == revision.actorId && it.time == revision.time } }) categories += NotificationCategory.EXPENSES
        // These complete server-controlled messages contain no user description.
        if (unseen.any { it.message in setOf("Joined the group", "Left the group", "Shared this group") }) categories += NotificationCategory.GROUP_UPDATES
        if (previous != null && snapshot.group.version > previous.group.version && unseen.any { it.message == "Updated group settings" }) categories += NotificationCategory.GROUP_UPDATES
        // Generic fallback is only for legacy snapshots without typed actor
        // metadata. A rapid own overwrite can hide a peer's intermediate edit;
        // do not route that suppressed expense through another category.
        val typedContext = previous != null && (snapshot.records + previous.records).any { it.actorId != null }
        if (categories.isEmpty() && !typedContext) categories += NotificationCategory.GROUP_UPDATES
        return categories
    }
    companion object { private val lock = Any(); const val CHANNEL = "shared_group_activity"; const val JOB = 6206 }
}

object NotificationBackgroundSync { var handler: (suspend (Context) -> Boolean)? = null }

class SharedActivityJobService : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val retry = try { withTimeoutOrNull(90_000) { NotificationBackgroundSync.handler?.invoke(applicationContext) ?: false } ?: true }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { true }
            jobFinished(params, retry)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); work = null; return true }
    override fun onDestroy() { work?.cancel(); super.onDestroy() }
}
