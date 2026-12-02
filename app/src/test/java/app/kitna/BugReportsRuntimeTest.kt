package app.kitna

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import app.kitna.data.BugReportArchive
import app.kitna.data.BugReportController
import app.kitna.data.BugReportDraft
import app.kitna.data.DiagnosticLog
import app.kitna.data.ShakeDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BugReportsRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    @Before fun reset() { DiagnosticLog.clearForTests() }

    @Test fun shakeNeedsSeparatePeaksAndHasCooldown() {
        val detector = ShakeDetector()
        assertFalse(detector.sample(0f, 0f, 9.8f, 0))
        assertFalse(detector.sample(0f, 0f, 35f, 100))
        assertFalse(detector.sample(0f, 0f, 36f, 130))
        assertFalse(detector.sample(0f, 0f, 9.8f, 200))
        assertTrue(detector.sample(0f, 0f, 35f, 350))
        assertFalse(detector.sample(0f, 0f, 9.8f, 500))
        assertFalse(detector.sample(35f, 0f, 0f, 600))
        assertFalse(detector.sample(0f, 0f, 9.8f, 700))
        assertFalse(detector.sample(35f, 0f, 0f, 900))
        assertFalse(detector.sample(0f, 0f, 9.8f, 15_300))
        assertFalse(detector.sample(35f, 0f, 0f, 15_400))
        assertFalse(detector.sample(0f, 0f, 9.8f, 15_500))
        assertTrue(detector.sample(35f, 0f, 0f, 15_650))
    }

    @Test fun staleSingleBumpsAndInvalidSensorValuesDoNotOpenReport() {
        val detector = ShakeDetector()
        assertFalse(detector.sample(0f, Float.NaN, 35f, 0))
        assertFalse(detector.sample(Float.POSITIVE_INFINITY, 0f, 0f, 1))
        assertFalse(detector.sample(0f, 0f, 35f, 100))
        assertFalse(detector.sample(0f, 0f, 9.8f, 1000))
        assertFalse(detector.sample(0f, 0f, 35f, 1500))
        detector.resetPeaks()
        assertFalse(detector.sample(0f, 0f, 35f, 1800))
        assertFalse(detector.sample(0f, 0f, 9.8f, 1900))
        assertTrue(detector.sample(0f, 0f, 35f, 2050))
    }

    @Test fun sustainedAccelerationIsNotASecondShakePeak() {
        val detector = ShakeDetector()
        repeat(100) { assertFalse(detector.sample(35f, 0f, 0f, it * 100L)) }
        assertFalse(detector.sample(9.8f, 0f, 0f, 10_000))
        assertFalse(detector.sample(35f, 0f, 0f, 10_100))
        assertFalse(detector.sample(9.8f, 0f, 0f, 10_200))
        assertTrue(detector.sample(35f, 0f, 0f, 10_400))
    }

    @Test fun logsExcludeMessagesPayloadsAndUntrustedEventNames() {
        DiagnosticLog.event("app_resumed")
        DiagnosticLog.event("expense_alice@example.com_1000")
        val failure = IllegalStateException("Bearer eyJ.private.token alice@example.com Dinner amount=1000")
        failure.stackTrace = arrayOf(StackTraceElement("app.kitna.data.LocalStore", "persist", "private-dinner.csv", 42), StackTraceElement("java.net.Connection", "connect", "Connection.java", 10))
        DiagnosticLog.failure("save_records", failure)
        val logs = DiagnosticLog.snapshot()
        assertTrue(logs.contains("event=app_resumed"))
        assertTrue(logs.contains("failure=save_records type=IllegalStateException"))
        assertTrue(logs.contains("app.kitna.data.LocalStore.persist:42"))
        listOf("alice", "eyJ", "Bearer", "Dinner", "1000", "private-dinner", "java.net").forEach { assertFalse("Private value leaked: $it", logs.contains(it)) }
        repeat(300) { DiagnosticLog.event("app_resumed") }
        assertEquals(160, DiagnosticLog.snapshot().lines().size)
    }

    @Test fun safeLogsSurviveProcessReinitializationAndUntrustedFileLinesAreDropped() {
        val log = File(context.noBackupFilesDir, "diagnostics/events.log")
        log.parentFile!!.mkdirs()
        log.writeText("2026-12-02T11:00:00Z event=app_resumed\nBearer secret\nalice@example.com\n  at app.kitna.data.LocalStore.persist:42")
        DiagnosticLog.initialize(context)
        assertTrue(DiagnosticLog.snapshot().contains("event=app_resumed"))
        assertTrue(DiagnosticLog.snapshot().contains("LocalStore.persist:42"))
        assertFalse(DiagnosticLog.snapshot().contains("secret"))
        assertFalse(DiagnosticLog.snapshot().contains("alice"))
        DiagnosticLog.event("bug_report_opened")
        DiagnosticLog.clearForTests()
        DiagnosticLog.initialize(context)
        assertTrue(DiagnosticLog.snapshot().contains("event=bug_report_opened"))
    }

    @Test fun archiveHonorsBothAttachmentChoicesAndContainsVersionDetails() = runBlocking {
        val screenshot = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val draft = BugReportDraft(screenshot, "2026-12-02T11:00:00Z", "event=save_failed")
        val minimal = BugReportArchive.create(context, draft, "Save did not finish", false, false)
        try {
            ZipFile(minimal).use { zip ->
                assertEquals(listOf("report.txt"), zip.entries().asSequence().map { it.name }.toList())
                val report = zip.getInputStream(zip.getEntry("report.txt")).bufferedReader().readText()
                assertTrue(report.contains("Save did not finish"))
                assertTrue(report.contains("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"))
                assertTrue(report.contains("Screenshot included: false"))
                assertFalse(report.contains("event=save_failed"))
            }
            val full = BugReportArchive.create(context, draft, "Buttons stop responding", true, true)
            try {
                ZipFile(full).use { zip ->
                    assertEquals(setOf("report.txt", "diagnostics.txt", "screenshot.png"), zip.entries().asSequence().map { it.name }.toSet())
                    assertTrue(zip.getInputStream(zip.getEntry("diagnostics.txt")).bufferedReader().readText().contains("event=save_failed"))
                    assertTrue(zip.getInputStream(zip.getEntry("screenshot.png")).readBytes().size > 10)
                }
            } finally { full.delete() }
        } finally { minimal.delete(); screenshot.recycle() }
    }

    @Test fun shakeOptOutIsRetainedAndManualReportsRemainAvailable() {
        val activity = Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup().get()
        val controller = BugReportController(activity)
        controller.setShakeEnabled(false)
        assertFalse(BugReportController(activity).shakeEnabled.value)
        var opened = false
        controller.attach { opened = true }
        controller.open()
        assertTrue(opened)
        controller.setShakeEnabled(true)
    }

    @Test fun fatalErrorsAreRecordedAndDelegatedOnceWithoutReplacingTheOriginal() {
        DiagnosticLog.resetCrashHandlerForTests()
        val original = Thread.getDefaultUncaughtExceptionHandler()
        val failure = IllegalStateException("private expense data")
        var delegated = 0
        var seen: Throwable? = null
        val previous = Thread.UncaughtExceptionHandler { _, error -> delegated++; seen = error }
        try {
            Thread.setDefaultUncaughtExceptionHandler(previous)
            DiagnosticLog.installCrashHandler()
            val installed = Thread.getDefaultUncaughtExceptionHandler()!!
            DiagnosticLog.installCrashHandler()
            assertSame(installed, Thread.getDefaultUncaughtExceptionHandler())
            installed.uncaughtException(Thread.currentThread(), failure)
            assertEquals(1, delegated)
            assertSame(failure, seen)
            assertTrue(DiagnosticLog.snapshot().contains("failure=uncaught_exception type=IllegalStateException"))
            assertFalse(DiagnosticLog.snapshot().contains("private expense data"))
        } finally {
            DiagnosticLog.resetCrashHandlerForTests()
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }
}
