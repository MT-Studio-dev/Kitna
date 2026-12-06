package app.kitna.data

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import app.kitna.BuildConfig
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

internal const val RELEASE_INDEX_URL = "https://raw.githubusercontent.com/MT-Studio-dev/Kitna/main/releases/update-feed.json"

internal data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"
    companion object {
        fun parse(value: String): ReleaseVersion {
            val parts = Regex("^v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)$").matchEntire(value)?.groupValues?.drop(1)
                ?: error("The release version is not supported.")
            return ReleaseVersion(parts[0].toIntOrNull() ?: error("Invalid version."), parts[1].toIntOrNull() ?: error("Invalid version."), parts[2].toIntOrNull() ?: error("Invalid version."))
        }
    }
}

internal data class AppRelease(val tag: String, val version: ReleaseVersion, val assetName: String, val apkUrl: String, val size: Long, val sha256: String?, val checksumUrl: String?, val notes: String, val preview: Boolean = false) {
    companion object {
        const val REPOSITORY = "MT-Studio-dev/Kitna"
        const val MAX_APK_BYTES = 250L * 1024 * 1024
        fun parse(source: String, allowPreview: Boolean = false): AppRelease {
            val release = Json.parseToJsonElement(source).jsonObject
            val preview = release["prerelease"]?.jsonPrimitive?.booleanOrNull ?: error("The release channel is missing.")
            require(release["draft"]?.jsonPrimitive?.booleanOrNull == false && (!preview || allowPreview)) { "This release is not in the selected update channel." }
            val tag = release["tag_name"]?.jsonPrimitive?.content ?: error("Missing release version.")
            val version = ReleaseVersion.parse(tag)
            val name = "Kitna-$version.apk"
            val assets = release["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            val apk = assets.singleOrNull { it["name"]?.jsonPrimitive?.content == name } ?: error("This release has no installable Kitna APK.")
            val size = apk["size"]?.jsonPrimitive?.longOrNull ?: 0
            require(size in 1..MAX_APK_BYTES) { "The update size is invalid." }
            fun url(asset: JsonObject): String = asset["browser_download_url"]?.jsonPrimitive?.content?.also { requireTrustedAsset(it, tag, asset["name"]!!.jsonPrimitive.content) } ?: error("Missing update download.")
            val hash = apk["digest"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
            require(hash == null || hash.matches(Regex("[a-f0-9]{64}"))) { "The update checksum is invalid." }
            val checksum = assets.singleOrNull { it["name"]?.jsonPrimitive?.content == "$name.sha256" }?.let(::url)
            require(hash != null || checksum != null) { "This release has no SHA-256 checksum. Please try again after the release is complete." }
            return AppRelease(tag, version, name, url(apk), size, hash, checksum, release["body"]?.jsonPrimitive?.contentOrNull.orEmpty().take(8000), preview)
        }
        fun select(source: String, includePreviews: Boolean): Pair<String, AppRelease> {
            val candidates = Json.parseToJsonElement(source).jsonArray.mapNotNull { element ->
                val release = element.jsonObject
                val preview = release["prerelease"]?.jsonPrimitive?.booleanOrNull ?: return@mapNotNull null
                if (release["draft"]?.jsonPrimitive?.booleanOrNull != false || (preview && !includePreviews)) return@mapNotNull null
                val version = runCatching { ReleaseVersion.parse(release["tag_name"]!!.jsonPrimitive.content) }.getOrNull() ?: return@mapNotNull null
                version to release
            }
            val selected = candidates.maxByOrNull { it.first }?.second?.toString()
                ?: error(if (includePreviews) "No published Kitna release is available yet." else "No stable Kitna release has been published yet. You can include preview releases below.")
            return selected to parse(selected, allowPreview = includePreviews)
        }
        fun requireTrustedAsset(value: String, tag: String, name: String) {
            val uri = URI(value)
            require(uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 && uri.userInfo == null && uri.query == null && uri.fragment == null && uri.path == "/$REPOSITORY/releases/download/$tag/$name") { "The update download is not from Kitna's release repository." }
        }
        fun checksum(source: String, expectedName: String): String {
            val entries = source.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            require(entries.size == 1) { "The update checksum file is invalid." }
            val match = Regex("^([a-fA-F0-9]{64})\\s+\\*?(.+)$").matchEntire(entries.single()) ?: error("The update checksum file is invalid.")
            require(match.groupValues[2] == expectedName) { "The checksum belongs to another file." }
            return match.groupValues[1].lowercase()
        }
    }
}

internal enum class UpdatePhase { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, CANCELLING, VERIFYING, READY, ERROR }
internal data class AppUpdateState(val phase: UpdatePhase = UpdatePhase.IDLE, val release: AppRelease? = null, val progress: Float = 0f, val message: String? = null)

/** Direct APK releases are fetched only from the project's repository and never installed silently. */
internal class AppUpdates(
    context: Context,
    private val scope: CoroutineScope,
    private val metadataSource: AppUpdateMetadataSource = AppUpdateSources.metadataFactory(),
    private val downloadApk: suspend (AppRelease, File, suspend (Float) -> Unit) -> Unit = UpdateHttp::downloadTo
) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    private val directory = File(app.filesDir, "updates")
    private val apk = File(directory, "kitna-update.apk")
    var state by mutableStateOf(AppUpdateState())
        private set
    var prompt by mutableStateOf(false)
        private set
    var includePreviews by mutableStateOf(preferences.getBoolean("include_previews", ReleaseVersion.parse(BuildConfig.VERSION_NAME).major == 0))
        private set
    private var readyHash: String? = null
    private val installedVersion = ReleaseVersion.parse(BuildConfig.VERSION_NAME)
    private var waitingForPermission = preferences.getBoolean("waiting_for_permission", false)
    private var operation: Job? = null
    private var checkRequestedDuringRestore = false
    private val busy get() = operation?.isCompleted == false

    fun initialize() {
        if (busy) return
        checkRequestedDuringRestore = false
        operation = scope.launch {
            val restored = withContext(Dispatchers.IO) {
                directory.listFiles()?.filter { it.isFile && it.name.startsWith("kitna-update-") && (it.name.endsWith(".part") || it.name.endsWith(".apk")) }?.forEach { it.delete() }
                runCatching {
                    val raw = preferences.getString("ready_release", null) ?: return@runCatching null
                    val release = AppRelease.parse(raw, allowPreview = includePreviews)
                    if (release.version <= installedVersion) { clearReady(); return@runCatching null }
                    val hash = preferences.getString("ready_hash", null) ?: error("Missing checksum.")
                    verify(apk, release, hash)
                    readyHash = hash
                    release
                }.getOrElse { clearReady(); null }
            }
            if (restored != null) state = AppUpdateState(UpdatePhase.READY, restored)
            val age = System.currentTimeMillis() - preferences.getLong("last_successful_check", 0)
            val cached = runCatching { preferences.getString("last_release", null)?.let { AppRelease.parse(it, allowPreview = includePreviews) } }.getOrNull()
            if (restored == null && !checkRequestedDuringRestore && cached != null && cached.version <= installedVersion &&
                preferences.getInt("checked_version_code", -1) == BuildConfig.VERSION_CODE && age in 0L until OPEN_CHECK_INTERVAL_MS) {
                state = AppUpdateState(UpdatePhase.CURRENT, cached)
            } else performCheck(automatic = true)
        }
    }

    fun onForeground() {
        if (busy || waitingForPermission || state.phase == UpdatePhase.IDLE) return
        val age = System.currentTimeMillis() - preferences.getLong("last_successful_check", 0)
        if (age !in 0L until OPEN_CHECK_INTERVAL_MS) operation = scope.launch { performCheck(automatic = true) }
    }

    fun check() {
        if (busy) {
            if (state.phase == UpdatePhase.IDLE) checkRequestedDuringRestore = true
            return
        }
        operation = scope.launch { performCheck(automatic = false) }
    }
    fun choosePreviewChannel(value: Boolean) {
        if (busy || includePreviews == value) return
        includePreviews = value
        preferences.edit().putBoolean("include_previews", value).remove("last_release").remove("last_successful_check").remove("dismissed_tag").apply()
        clearReady()
        state = AppUpdateState()
        check()
    }
    private suspend fun performCheck(automatic: Boolean = false): Pair<String, AppRelease>? {
        val old = state
        state = old.copy(phase = UpdatePhase.CHECKING, message = null)
        try {
            val latest = AppRelease.select(metadataSource.releases(), includePreviews)
            val (source, release) = latest
            preferences.edit().putLong("last_successful_check", System.currentTimeMillis())
                .putInt("checked_version_code", BuildConfig.VERSION_CODE).putString("last_release", source).apply()
            val keepDownload = release.version > installedVersion && readyHash != null && old.release?.tag == release.tag &&
                old.release.size == release.size && (release.sha256 == null || release.sha256 == readyHash) && apk.isFile
            if (readyHash != null && !keepDownload) clearReady()
            val phase = when {
                release.version <= installedVersion -> UpdatePhase.CURRENT
                keepDownload -> UpdatePhase.READY
                else -> UpdatePhase.AVAILABLE
            }
            state = AppUpdateState(phase, release)
            val sinceDismissal = System.currentTimeMillis() - preferences.getLong("dismissed_at", 0)
            val snoozed = preferences.getString("dismissed_tag", "") == release.tag && sinceDismissal in 0L until 24 * 60 * 60 * 1000L
            prompt = automatic && (phase == UpdatePhase.AVAILABLE || phase == UpdatePhase.READY) && !snoozed
            return latest
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            val message = "Could not check for updates. ${failure.message ?: "Check your connection and try again."}"
            state = if (old.phase == UpdatePhase.READY) old.copy(message = message) else AppUpdateState(UpdatePhase.ERROR, message = message)
            prompt = false
            return null
        }
    }
    fun dismissPrompt() {
        prompt = false
        state.release?.let { preferences.edit().putString("dismissed_tag", it.tag).putLong("dismissed_at", System.currentTimeMillis()).apply() }
    }

    fun download() {
        if (busy || state.phase != UpdatePhase.AVAILABLE) return
        prompt = false
        operation = scope.launch {
            val (source, release) = performCheck() ?: return@launch
            if (state.phase != UpdatePhase.AVAILABLE) return@launch
            state = AppUpdateState(UpdatePhase.DOWNLOADING, release)
            try {
                val hash = withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    // Android inspects the archive before it becomes the saved update.
                    val part = File.createTempFile("kitna-update-", ".apk", directory)
                    try {
                        val expectedHash = release.sha256 ?: AppRelease.checksum(UpdateHttp.readText(requireNotNull(release.checksumUrl), 4096), release.assetName)
                        downloadApk(release, part) { value -> withContext(Dispatchers.Main.immediate) { state = state.copy(progress = value) } }
                        withContext(Dispatchers.Main.immediate) { state = state.copy(phase = UpdatePhase.VERIFYING) }
                        verify(part, release, expectedHash)
                        currentCoroutineContext().ensureActive()
                        withContext(Dispatchers.Main.immediate) {
                            currentCoroutineContext().ensureActive()
                            if (apk.exists()) check(apk.delete()) { "Could not replace the previous download." }
                            check(part.renameTo(apk)) { "Could not save the update." }
                        }
                        expectedHash
                    } finally { part.delete() }
                }
                readyHash = hash
                preferences.edit().putString("ready_release", source).putString("ready_hash", hash).apply()
                state = AppUpdateState(UpdatePhase.READY, release)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                state = AppUpdateState(UpdatePhase.AVAILABLE, release, message = if (state.phase == UpdatePhase.VERIFYING)
                    "Update verification failed. ${failure.message.orEmpty()}" else "Download failed. ${failure.message ?: "Please try again."}")
            }
        }
    }

    fun cancelDownload() {
        if (state.phase != UpdatePhase.DOWNLOADING) return
        val download = operation ?: return
        download.cancel()
        state = state.copy(phase = UpdatePhase.CANCELLING, message = null)
        operation = scope.launch {
            download.join()
            state = AppUpdateState(UpdatePhase.AVAILABLE, state.release, message = "Download cancelled. You can try again anytime.")
        }
    }

    fun resumePendingInstall(openInstaller: (Intent) -> Unit) {
        if (waitingForPermission && app.packageManager.canRequestPackageInstalls()) returnedFromPermission(openInstaller)
    }

    fun returnedFromPermission(openInstaller: (Intent) -> Unit) {
        if (!waitingForPermission || busy || state.phase != UpdatePhase.READY) return
        waitingForPermission = false
        preferences.edit().putBoolean("waiting_for_permission", false).apply()
        if (app.packageManager.canRequestPackageInstalls()) install(openInstaller)
        else state = state.copy(message = "Update installation is not allowed yet. Tap Install update to allow it in Android settings.")
    }

    @Suppress("DEPRECATION")
    fun install(openInstaller: (Intent) -> Unit, requestPermission: ((Intent) -> Unit)? = null) {
        if (busy || state.phase != UpdatePhase.READY) return
        operation = scope.launch {
            val release = performCheck()?.second ?: return@launch
            if (state.phase != UpdatePhase.READY) return@launch
            if (!app.packageManager.canRequestPackageInstalls()) {
                if (requestPermission != null) {
                    waitingForPermission = true
                    preferences.edit().putBoolean("waiting_for_permission", true).apply()
                    try {
                        requestPermission(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${app.packageName}")))
                        return@launch
                    } catch (_: Exception) {
                        waitingForPermission = false
                        preferences.edit().putBoolean("waiting_for_permission", false).apply()
                    }
                }
                state = state.copy(message = "Open Android settings and allow Kitna to install app updates.")
                return@launch
            }
            state = state.copy(phase = UpdatePhase.VERIFYING, message = null)
            try {
                try {
                    withContext(Dispatchers.IO) { verify(apk, release, requireNotNull(readyHash)) }
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    clearReady()
                    state = AppUpdateState(UpdatePhase.AVAILABLE, release, message = "The saved update could not be verified. Download it again. ${failure.message.orEmpty()}")
                    return@launch
                }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
                openInstaller(Intent(Intent.ACTION_INSTALL_PACKAGE, uri).apply {
                    clipData = ClipData.newRawUri("Kitna update", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    putExtra(Intent.EXTRA_RETURN_RESULT, true)
                })
                state = state.copy(phase = UpdatePhase.READY, message = "Complete the update in Android's installer. Your Kitna records stay on this phone.")
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                state = state.copy(phase = UpdatePhase.READY, message = "Could not open the update. ${failure.message ?: "Please try again."}")
            }
        }
    }

    fun installerFinished(resultCode: Int, detail: String?) {
        if (state.phase != UpdatePhase.READY) return
        when (resultCode) {
            Activity.RESULT_OK -> initialize()
            Activity.RESULT_CANCELED -> state = state.copy(message = "Installation was closed. Tap Install update to try again.")
            else -> state = state.copy(message = "Android could not install the update. " +
                (detail?.takeIf { it.isNotBlank() } ?: "Check available storage and whether app installation is allowed.") +
                " Tap Install update to retry.")
        }
    }

    private fun clearReady() {
        apk.delete()
        readyHash = null
        preferences.edit().remove("ready_release").remove("ready_hash").putBoolean("waiting_for_permission", false).apply()
        waitingForPermission = false
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File, release: AppRelease, expectedHash: String) {
        require(expectedHash.matches(Regex("[a-f0-9]{64}")) && file.isFile && file.length() == release.size) { "The downloaded APK is incomplete." }
        val actual = file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        require(MessageDigest.isEqual(actual.toByteArray(), expectedHash.toByteArray())) { "The update checksum did not match. Please download it again." }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val downloaded = app.packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("Android could not read this update.")
        val installed = app.packageManager.getPackageInfo(app.packageName, flags)
        validateUpdateIdentity(downloaded.packageName, versionCode(downloaded), downloaded.versionName.orEmpty(), signerHashes(downloaded), app.packageName, versionCode(installed), signerHashes(installed), release.version)
    }
    @Suppress("DEPRECATION")
    private fun signerHashes(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { signature -> MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }
    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

}

internal object UpdateHttp {
    suspend fun downloadTo(release: AppRelease, target: File, progress: suspend (Float) -> Unit) {
        val connection = UpdateHttp.connection(release.apkUrl)
        try {
            val length = connection.contentLengthLong
            require(length == -1L || length == release.size) { "The update size changed." }
            connection.inputStream.use { input -> target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024); var total = 0L; var previousPercent = -1
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer); if (count < 0) break
                    total += count
                    require(total <= release.size) { "The update is larger than expected." }
                    output.write(buffer, 0, count)
                    val percent = (total * 100 / release.size).toInt()
                    if (percent != previousPercent) { previousPercent = percent; progress(total.toFloat() / release.size) }
                }
                require(total == release.size) { "The update download was interrupted." }
            } }
        } finally { connection.disconnect() }
    }
    fun connection(value: String): HttpURLConnection {
        var next = value
        repeat(6) {
            val uri = URI(next)
            val publicFeed = next == value && (value == ANNOUNCEMENT_URL || value == RELEASE_INDEX_URL)
            require(uri.scheme == "https" && (publicFeed || uri.host in setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")) && uri.userInfo == null && uri.port == -1) { "Untrusted update download redirect." }
            val connection = (URL(next).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 30_000
                setRequestProperty("User-Agent", "Kitna/${BuildConfig.VERSION_NAME}")
                if (publicFeed || uri.host == "api.github.com") {
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                }
                if (uri.host == "api.github.com") {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
            }
            val status = connection.responseCode
            if (status in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                require(location != null) { "The update download redirect is invalid." }
                next = uri.resolve(location).toString()
            } else {
                if (status !in 200..299) {
                    connection.disconnect()
                    error(when (status) { 403, 429 -> "The update service is busy. Please try again later."; 404 -> "Kitna's public release is not available yet. Please try again later."; else -> "Update service returned HTTP $status." })
                }
                return connection
            }
        }
        error("Too many update download redirects.")
    }
    fun readText(url: String, maxBytes: Int): String {
        val connection = connection(url)
        return try {
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer); if (count < 0) break
                    require(output.size() + count <= maxBytes) { "The update response is too large." }
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
        } finally { connection.disconnect() }
    }
}

internal fun validateUpdateIdentity(packageName: String, versionCode: Long, versionName: String, signers: Set<String>, installedPackage: String, installedCode: Long, installedSigners: Set<String>, expectedVersion: ReleaseVersion) {
    require(packageName == installedPackage && packageName == BuildConfig.APPLICATION_ID) { "This APK is not a Kitna update." }
    require(versionCode > installedCode && ReleaseVersion.parse(versionName) == expectedVersion) { "The APK is not the expected newer version." }
    require(signers.isNotEmpty() && installedSigners.isNotEmpty() && signers == installedSigners) { "The APK was not signed with Kitna's installed update certificate." }
}


internal fun interface AppUpdateMetadataSource { suspend fun releases(): String }

/** A replaceable source lets runtime tests stay deterministic without changing production behavior. */
internal object AppUpdateSources {
    var metadataFactory: () -> AppUpdateMetadataSource = { GitHubReleaseMetadataSource() }
    var readAnnouncement: suspend () -> String = ::readPublishedAnnouncement
    fun reset() {
        metadataFactory = { GitHubReleaseMetadataSource() }
        readAnnouncement = ::readPublishedAnnouncement
    }
}

internal class GitHubReleaseMetadataSource(
    private val readText: (String, Int) -> String = UpdateHttp::readText
) : AppUpdateMetadataSource {
    override suspend fun releases(): String = withContext(Dispatchers.IO) {
        try {
            val index = Json.parseToJsonElement(readText(RELEASE_INDEX_URL, 128 * 1024)).jsonArray
            require(index.all { it.jsonObject["assets"] is JsonArray && it.jsonObject["tag_name"]?.jsonPrimitive?.isString == true })
            return@withContext index.toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The API can still serve releases if the public file is unavailable.
            currentCoroutineContext().ensureActive()
        }
        val releases = mutableListOf<JsonElement>()
        for (page in 1..10) {
            currentCoroutineContext().ensureActive()
            val response = readText("https://api.github.com/repos/${AppRelease.REPOSITORY}/releases?per_page=100&page=$page", 1024 * 1024)
            val entries = Json.parseToJsonElement(response).jsonArray
            releases.addAll(entries)
            if (entries.size < 100) return@withContext JsonArray(releases).toString()
        }
        error("The release list is too large. Please try again later.")
    }
}
