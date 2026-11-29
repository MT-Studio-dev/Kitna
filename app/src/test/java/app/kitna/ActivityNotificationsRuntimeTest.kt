package app.kitna

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.kitna.core.*
import app.kitna.data.ActivityNotifications
import app.kitna.data.NotificationCategory
import android.app.Notification
import android.app.NotificationChannel
import android.app.Application
import android.Manifest
import org.robolectric.Shadows.shadowOf
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ActivityNotificationsRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val account = "owner"
    private val notifications get() = ActivityNotifications(context)
    private fun snapshot(vararg events: RemoteActivity) = SharedSnapshot(RemoteGroup("remote", "Goa trip"), emptyList(), activity = events.toList(), myParticipantId = "self")
    @Before fun clear() { context.getSharedPreferences("activity_notifications", Context.MODE_PRIVATE).edit().clear().commit(); manager.cancelAll(); context.getSystemService(JobScheduler::class.java).cancelAll() }
    @Test fun baselineOwnEditsAndReplaysStaySilentWhileNewFriendActivityNotifies() {
        notifications.setEnabled(true);notifications.setActiveAccount(account)
        val old = RemoteActivity("old", "Old bill", 100, "friend")
        notifications.onAcceptedSnapshot(account,"local",snapshot(old));assertEquals(0,manager.activeNotifications.size)
        val own = RemoteActivity("own", "My bill", 200, account)
        notifications.onAcceptedSnapshot(account,"local",snapshot(old,own));assertEquals(0,manager.activeNotifications.size)
        val friend = RemoteActivity("friend", "Added taxi", 200, "friend")
        notifications.onAcceptedSnapshot(account,"local",snapshot(old,own,friend));assertEquals(1,manager.activeNotifications.size)
        assertEquals("Goa trip",manager.activeNotifications.single().notification.extras.getString("android.title"))
        manager.cancelAll();notifications.onAcceptedSnapshot(account,"local",snapshot(old,own,friend));assertEquals(0,manager.activeNotifications.size)
    }
    @Test fun logoutCancelsJobsAndIgnoresStaleDeliveryUntilANewBaseline() {
        notifications.setEnabled(true);notifications.setActiveAccount(account)
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
        notifications.onAcceptedSnapshot(account,"local",snapshot())
        notifications.setActiveAccount(null)
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("late","Late",300,"friend")))
        assertEquals(0,manager.activeNotifications.size)
        notifications.setActiveAccount(account)
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("late","Late",300,"friend")))
        assertEquals(0,manager.activeNotifications.size)
    }
    @Test fun disabledUpdatesAndImportedEventsDoNotBecomeLaterNotificationFloods() {
        notifications.setActiveAccount(account)
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("old","Old",100,"friend")))
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("new","New",200,"friend"),RemoteActivity("import","Imported future",99999,null)))
        notifications.setEnabled(true)
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("new","New",200,"friend")))
        assertEquals(0,manager.activeNotifications.size)
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("next","Next",300,"friend")))
        assertEquals(1,manager.activeNotifications.size)
        notifications.setEnabled(false);assertEquals(0,manager.activeNotifications.size)
    }

    @Test fun typedRecordVersionsClassifyExpensesNamedRepaymentWithoutReadingTheirText() {
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        val baseline = snapshot()
        notifications.onAcceptedSnapshot(account, "local", baseline)
        val misleading = RemoteRecord("expense", "e", buildJsonObject { put("description", "repayment"); put("amount", 99999999) }, 1, "friend")
        val expense = snapshot(RemoteActivity("a", "Added repayment", 100, "friend")).copy(records = listOf(misleading))
        notifications.setCategoryEnabled(NotificationCategory.REPAYMENTS, false)
        notifications.onAcceptedSnapshot(account, "local", expense, baseline)
        val posted = manager.activeNotifications.single()
        assertEquals(NotificationCategory.EXPENSES.notificationId, posted.id)
        assertEquals("Expense updates", posted.notification.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(Notification.VISIBILITY_PRIVATE, posted.notification.visibility)
        assertEquals("Kitna", posted.notification.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertFalse(posted.notification.extras.toString().contains("99999999"))
        assertFalse(posted.notification.publicVersion.extras.toString().contains("Goa trip"))
        manager.cancelAll()
        ActivityNotifications(context).onAcceptedSnapshot(account, "local", expense, expense)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun mutedCategoriesAdvanceCursorsAndDoNotReplayWhenEnabledAfterRestart() {
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        val baseline = snapshot()
        notifications.onAcceptedSnapshot(account,"local",baseline)
        notifications.setCategoryEnabled(NotificationCategory.EXPENSES,false)
        val muted = snapshot(RemoteActivity("a","Added private dinner",100,"friend")).copy(records=listOf(RemoteRecord("expense","e",buildJsonObject{},1,"friend")))
        notifications.onAcceptedSnapshot(account,"local",muted,baseline)
        assertEquals(0,manager.activeNotifications.size)
        val restarted=ActivityNotifications(context)
        assertFalse(restarted.categoryEnabled(NotificationCategory.EXPENSES))
        assertTrue(restarted.categoryEnabled(NotificationCategory.REPAYMENTS))
        restarted.setCategoryEnabled(NotificationCategory.EXPENSES,true)
        restarted.onAcceptedSnapshot(account,"local",muted,muted)
        assertEquals(0,manager.activeNotifications.size)
        val repayment=muted.copy(records=muted.records+RemoteRecord("settlement","s",buildJsonObject{},1,"friend"),activity=muted.activity+RemoteActivity("b","Added repayment",200,"friend"))
        restarted.onAcceptedSnapshot(account,"local",repayment,muted)
        assertEquals(NotificationCategory.REPAYMENTS.notificationId,manager.activeNotifications.single().id)
        restarted.setCategoryEnabled(NotificationCategory.REPAYMENTS,false)
        assertEquals(0,manager.activeNotifications.size)
    }

    @Test fun ownImportedAndUnchangedVersionsDoNotBecomeFinancialAlertsAndAccountSwitchCancelsEverything() {
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        val baseline=snapshot()
        notifications.onAcceptedSnapshot(account,"local",baseline)
        val next=snapshot(RemoteActivity("join","Joined the group",100,"friend"),RemoteActivity("own","Added taxi",101,account),RemoteActivity("import","Old",999999,null)).copy(records=listOf(
            RemoteRecord("expense","own",buildJsonObject{},1,account),RemoteRecord("settlement","old",buildJsonObject{},1,"friend",true)))
        notifications.onAcceptedSnapshot(account,"local",next,baseline)
        assertEquals(listOf(NotificationCategory.GROUP_UPDATES.notificationId),manager.activeNotifications.map { it.id })
        notifications.setActiveAccount("other")
        assertEquals(0,manager.activeNotifications.size)
        notifications.onAcceptedSnapshot(account,"local",next,next)
        assertEquals(0,manager.activeNotifications.size)
        notifications.onAcceptedSnapshot("other","local",next,next)
        assertEquals(0,manager.activeNotifications.size)
    }

    @Test fun schedulerStopsWhenEveryCategoryIsMutedAndResumesForASelectedCategory() {
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        NotificationCategory.entries.forEach { notifications.setCategoryEnabled(it,false) }
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
        notifications.setCategoryEnabled(NotificationCategory.GROUP_UPDATES,true)
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
    }

    @Test fun existingAndroidChannelBlockIsRespectedWithoutOverwritingTheUserChoice() {
        manager.createNotificationChannel(NotificationChannel(ActivityNotifications.CHANNEL,"Existing user choice",NotificationManager.IMPORTANCE_NONE))
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        assertTrue(notifications.channelBlocked())
        notifications.refreshSchedule()
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
        notifications.onAcceptedSnapshot(account,"local",snapshot())
        notifications.onAcceptedSnapshot(account,"local",snapshot(RemoteActivity("blocked","Joined the group",200,"friend")))
        assertEquals(0,manager.activeNotifications.size)
        assertEquals(NotificationManager.IMPORTANCE_NONE,manager.getNotificationChannel(ActivityNotifications.CHANNEL).importance)
    }

    @Test @Config(sdk = [33]) fun runtimePermissionGatesBackgroundDeliveryWithoutReplayingMutedHistory() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        assertFalse(notifications.permissionGranted())
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
        val baseline=snapshot()
        val blocked=snapshot(RemoteActivity("a","Joined the group",100,"friend"))
        notifications.onAcceptedSnapshot(account,"local",baseline)
        notifications.onAcceptedSnapshot(account,"local",blocked,baseline)
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.refreshSchedule()
        assertTrue(notifications.permissionGranted())
        assertNotNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ActivityNotifications.JOB))
        notifications.onAcceptedSnapshot(account,"local",blocked,blocked)
        assertEquals(0,manager.activeNotifications.size)
    }

    @Test fun rapidOwnOverwriteAndImportedPeerRecordNeverBypassAMutedExpenseCategory() {
        notifications.setEnabled(true); notifications.setActiveAccount(account)
        notifications.setCategoryEnabled(NotificationCategory.EXPENSES,false)
        val original=RemoteRecord("expense","e",buildJsonObject{},1,account)
        val baseline=snapshot().copy(records=listOf(original))
        notifications.onAcceptedSnapshot(account,"local",baseline)
        val mixed=baseline.copy(records=listOf(original.copy(version=3),RemoteRecord("expense","imported",buildJsonObject{},1,"friend",true)),activity=listOf(
            RemoteActivity("peer","Updated private dinner",100,"friend"),RemoteActivity("self","Updated private dinner",101,account),RemoteActivity("import","Imported",102,null)))
        notifications.onAcceptedSnapshot(account,"local",mixed,baseline)
        assertEquals(0,manager.activeNotifications.size)
        notifications.setCategoryEnabled(NotificationCategory.EXPENSES,true)
        notifications.onAcceptedSnapshot(account,"local",mixed,mixed)
        assertEquals(0,manager.activeNotifications.size)
    }
}
