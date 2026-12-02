package app.kitna.data

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.inspector.WindowInspector
import android.view.WindowManager
import androidx.core.content.FileProvider
import app.kitna.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.math.sqrt

/** Only static event names, exception types and app stack frames enter diagnostics.
 * Exception messages, network bodies, account details and the book never do. */
object DiagnosticLog {
    private const val MAX_LINES = 160
    private val lines = ArrayDeque<String>()
    private var file: File? = null
    private var crashHandler: DiagnosticCrashHandler? = null

    /** Android's existing fatal-error handler still receives the exact failure. */
    @Synchronized fun installCrashHandler() {
        if (crashHandler != null) return
        val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return
        val wrapper = DiagnosticCrashHandler(previous)
        crashHandler = wrapper
        Thread.setDefaultUncaughtExceptionHandler(wrapper)
    }

    private class DiagnosticCrashHandler(val previous: Thread.UncaughtExceptionHandler) : Thread.UncaughtExceptionHandler {
        private val handling = ThreadLocal<Boolean>()
        override fun uncaughtException(thread: Thread, failure: Throwable) {
            try {
                if (handling.get() != true) {
                    handling.set(true)
                    try { DiagnosticLog.failure("uncaught_exception", failure) }
                    catch (_: Throwable) { /* A diagnostics failure must never replace the original crash. */ }
                }
            } finally {
                handling.remove()
                previous.uncaughtException(thread, failure)
            }
        }
    }

    @Synchronized fun initialize(context: Context) {
        val target = File(context.noBackupFilesDir, "diagnostics/events.log")
        if (file == target) return
        file = target
        lines.clear()
        // Accept only the same strict format we write. Never replay an arbitrary log file.
        if (target.isFile && target.length() <= 96 * 1024) runCatching {
            target.readLines().filter(::safeStoredLine).takeLast(MAX_LINES).forEach(lines::addLast)
        }
    }

    @Synchronized fun event(name: String) {
        if (!name.matches(Regex("[a-z][a-z0-9_]{0,63}"))) return
        append("${Instant.now()} event=$name")
    }

    @Synchronized fun failure(operation: String, failure: Throwable) {
        if (!operation.matches(Regex("[a-z][a-z0-9_]{0,63}"))) return
        val types = generateSequence(failure) { it.cause }.take(4)
            .joinToString("<-") { it.javaClass.simpleName.filter { char -> char.isLetterOrDigit() || char == '_' }.take(80) }
        append("${Instant.now()} failure=$operation type=$types")
        failure.stackTrace.filter { it.className.startsWith("app.kitna.") }.take(8).forEach {
            val frame = "${it.className}.${it.methodName}:${it.lineNumber}"
            if (frame.matches(Regex("[a-zA-Z0-9_.$<>:-]{1,220}"))) append("  at $frame")
        }
    }

    @Synchronized fun snapshot(): String = lines.joinToString("\n")

    private fun safeStoredLine(line: String): Boolean =
        line.matches(Regex("[0-9TZ:.+\\-]{20,40} (event=[a-z][a-z0-9_]{0,63}|failure=[a-z][a-z0-9_]{0,63} type=[a-zA-Z0-9_<\\-]{0,330})")) ||
            line.matches(Regex("  at app\\.kitna\\.[a-zA-Z0-9_.$<>:-]{1,220}"))

    private fun append(line: String) {
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        // Small bounded file survives a process restart without uploading any information.
        file?.let { target -> runCatching {
            target.parentFile?.mkdirs()
            val temporary = File(target.parentFile, "events.tmp")
            temporary.writeText(lines.joinToString("\n"))
            try { Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } }
    }

    @Synchronized internal fun clearForTests() { lines.clear(); file = null }
    @Synchronized internal fun resetCrashHandlerForTests() {
        crashHandler?.let { if (Thread.getDefaultUncaughtExceptionHandler() === it) Thread.setDefaultUncaughtExceptionHandler(it.previous) }
        crashHandler = null
    }
}

/** Two separate high acceleration peaks within 900ms avoids single-bump reports. */
internal class ShakeDetector(private val cooldownMs: Long = 15_000L) {
    private var firstPeak: Long? = null
    private var lastPeak: Long? = null
    private var lastReport: Long? = null
    private var aboveThreshold = false
    fun sample(x: Float, y: Float, z: Float, nowMs: Long): Boolean {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return false
        val magnitude = sqrt((x * x + y * y + z * z).toDouble()) / SensorManager.GRAVITY_EARTH
        if (magnitude < 2.7) { aboveThreshold = false; return false }
        if (aboveThreshold) return false
        aboveThreshold = true
        if (lastReport?.let { nowMs - it < cooldownMs } == true) return false
        if (lastPeak?.let { nowMs - it < 180 } == true) return false
        lastPeak = nowMs
        val first = firstPeak
        if (first == null || nowMs - first > 900 || nowMs < first) { firstPeak = nowMs; return false }
        firstPeak = null
        lastReport = nowMs
        return true
    }
    fun resetPeaks() { firstPeak = null; lastPeak = null; aboveThreshold = false }
}

internal class ForegroundShakeListener(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val detector = ShakeDetector()
    private var listening = false
    val available: Boolean get() = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    fun start() {
        if (listening) return
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        detector.resetPeaks()
        listening = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }
    fun stop() { manager?.unregisterListener(this); listening = false; detector.resetPeaks() }
    override fun onSensorChanged(event: SensorEvent) {
        if (listening && event.values.size >= 3 && detector.sample(event.values[0], event.values[1], event.values[2], SystemClock.elapsedRealtime())) onShake()
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

data class BugReportDraft(val screenshot: Bitmap?, val capturedAt: String, val diagnostics: String, val captureNote: String? = null)

class BugReportController(private val activity: Activity) {
    private val mutableDraft = MutableStateFlow<BugReportDraft?>(null)
    val draft = mutableDraft.asStateFlow()
    private val mutableCapturing = MutableStateFlow(false)
    val capturing = mutableCapturing.asStateFlow()
    private val preferences = activity.getSharedPreferences("bug_reporting", Context.MODE_PRIVATE)
    private val mutableShakeEnabled = MutableStateFlow(preferences.getBoolean("shake_enabled", true))
    val shakeEnabled = mutableShakeEnabled.asStateFlow()
    private var request: (() -> Unit)? = null
    fun open() { request?.invoke() }
    internal fun attach(onOpen: (() -> Unit)?) { request = onOpen }
    fun setShakeEnabled(enabled: Boolean) { preferences.edit().putBoolean("shake_enabled", enabled).apply(); mutableShakeEnabled.value = enabled }
    // Compose may still draw the previous frame while removing the sheet. Let
    // the bounded bitmap be reclaimed once both the draft and UI release it.
    fun dismiss() { mutableDraft.value = null }
    internal suspend fun capture() {
        if (mutableCapturing.value || mutableDraft.value != null) return
        mutableCapturing.value = true
        try {
            DiagnosticLog.event("bug_report_opened")
            val screenshot = captureAppWindow(activity)
            mutableDraft.value = BugReportDraft(screenshot.bitmap, Instant.now().toString(), DiagnosticLog.snapshot(), screenshot.note)
        } finally { mutableCapturing.value = false }
    }
}

internal data class ReportWindowState(val visible: Boolean, val focused: Boolean, val secure: Boolean)
internal data class AppScreenshot(val bitmap: Bitmap?, val note: String? = null)

/** Refuse all capture when a visible window is secure; never fall back behind it. */
internal fun selectReportWindow(states: List<ReportWindowState>, activityIndex: Int): Int? {
    if (states.any { it.visible && it.secure }) return null
    return states.indices.lastOrNull { states[it].visible && states[it].focused }
        ?: activityIndex.takeIf { it in states.indices && states[it].visible }
}

internal suspend fun captureAppWindow(activity: Activity): AppScreenshot {
    val decor = activity.window.decorView
    val unavailable = "A screenshot could not be captured. You can still share the report and diagnostics."
    if (activity.isFinishing || decor.width <= 0 || decor.height <= 0) return AppScreenshot(null, unavailable)
    if (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) {
        return AppScreenshot(null, "This app screen protects its contents, so a screenshot was not taken.")
    }
    // WindowInspector exposes this process's roots only. The focused Kitna root
    // includes open dialogs and sheets; windows of other apps are never listed.
    val roots = if (Build.VERSION.SDK_INT >= 29) try {
        (listOf(decor) + WindowInspector.getGlobalWindowViews()).distinct()
    } catch (failure: Exception) {
        DiagnosticLog.failure("inspect_report_windows", failure)
        return AppScreenshot(null, unavailable)
    } else listOf(decor)
    val states = roots.map { view ->
        val flags = (view.layoutParams as? WindowManager.LayoutParams)?.flags ?: 0
        ReportWindowState(view.isAttachedToWindow && view.isShown && view.windowVisibility == View.VISIBLE && view.width > 0 && view.height > 0,
            view.hasWindowFocus(), flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
    val index = selectReportWindow(states, roots.indexOf(decor))
        ?: return AppScreenshot(null, "The current window cannot be captured. Protected screens are excluded from bug reports.")
    val focused = roots[index]
    if (focused !== decor && Build.VERSION.SDK_INT < 34) {
        return AppScreenshot(null, "Screenshots of open dialogs require Android 14 or later. You can share the report without a screenshot, or close the dialog and report from Settings.")
    }
    val foreground = copyReportWindow(activity, focused) ?: return AppScreenshot(null, unavailable)
    if (focused === decor) return AppScreenshot(foreground,
        if (Build.VERSION.SDK_INT < 29) "On this Android version, the screenshot includes the main app screen; an open dialog may be omitted." else null)
    // Dialog buffers contain transparency. Place the active dialog over the app
    // window, with Android's window dim amount, to retain the visible context.
    val background = copyReportWindow(activity, decor) ?: return AppScreenshot(foreground, "The open dialog was captured; its background could not be included.")
    val baseLocation = IntArray(2).also(decor::getLocationOnScreen)
    val foregroundLocation = IntArray(2).also(focused::getLocationOnScreen)
    val scaleX = background.width.toFloat() / decor.width
    val scaleY = background.height.toFloat() / decor.height
    val params = focused.layoutParams as? WindowManager.LayoutParams
    Canvas(background).apply {
        if (params != null && params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
            drawColor(Color.argb((params.dimAmount.coerceIn(0f, 1f) * 255).toInt(), 0, 0, 0))
        }
        val left = (foregroundLocation[0] - baseLocation[0]) * scaleX
        val top = (foregroundLocation[1] - baseLocation[1]) * scaleY
        drawBitmap(foreground, null, RectF(left, top, left + focused.width * scaleX, top + focused.height * scaleY), null)
    }
    foreground.recycle()
    return AppScreenshot(background)
}

private suspend fun copyReportWindow(activity: Activity, root: View): Bitmap? = suspendCancellableCoroutine { continuation ->
    val scale = minOf(1f, 1440f / root.width, 2560f / root.height)
    val bitmap = Bitmap.createBitmap((root.width * scale).toInt().coerceAtLeast(1), (root.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    fun complete(status: Int) {
        if (continuation.isActive) {
            if (status == PixelCopy.SUCCESS) continuation.resume(bitmap)
            else { bitmap.recycle(); continuation.resume(null) }
        } else bitmap.recycle()
    }
    try {
        if (root === activity.window.decorView) PixelCopy.request(activity.window, bitmap, ::complete, Handler(Looper.getMainLooper()))
        else if (Build.VERSION.SDK_INT >= 34) {
            val request = PixelCopy.Request.Builder.ofWindow(root).setDestinationBitmap(bitmap).build()
            PixelCopy.request(request, activity.mainExecutor) { result -> complete(result.status) }
        } else complete(PixelCopy.ERROR_SOURCE_INVALID)
    } catch (failure: Exception) {
        bitmap.recycle()
        DiagnosticLog.failure("screenshot_capture", failure)
        if (continuation.isActive) continuation.resume(null)
    }
}

internal object BugReportArchive {
    suspend fun create(context: Context, draft: BugReportDraft, description: String, includeScreenshot: Boolean, includeDiagnostics: Boolean): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "bug-reports").apply { mkdirs() }
        // Shared reports expire locally; only our own private cache folder is considered.
        folder.listFiles()?.filter { it.isFile && System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000L }?.forEach { it.delete() }
        val file = File(folder, "Kitna-bug-${UUID.randomUUID()}.zip")
        try {
            ZipOutputStream(file.outputStream().buffered()).use { zip ->
                fun textEntry(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
                textEntry("report.txt", buildString {
                    appendLine("Kitna bug report")
                    appendLine("Captured: ${draft.capturedAt}")
                    appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine("Screenshot included: ${includeScreenshot && draft.screenshot != null}")
                    appendLine("Diagnostics included: $includeDiagnostics")
                    appendLine()
                    appendLine("What happened:")
                    appendLine(description.take(4000))
                })
                if (includeDiagnostics) textEntry("diagnostics.txt", "Static application events and exception types only. No account, expense or network payloads are logged.\n\n${draft.diagnostics}")
                if (includeScreenshot && draft.screenshot != null) {
                    zip.putNextEntry(ZipEntry("screenshot.png"))
                    check(draft.screenshot.compress(Bitmap.CompressFormat.PNG, 100, zip)) { "Could not attach the screenshot." }
                    zip.closeEntry()
                }
            }
            file
        } catch (failure: Exception) { file.delete(); throw failure }
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.diagnostics", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_SUBJECT, "Kitna bug report")
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Kitna bug report", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share bug report"))
    }
}
