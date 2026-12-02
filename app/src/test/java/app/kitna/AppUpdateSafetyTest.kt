package app.kitna

import app.kitna.data.AppRelease
import app.kitna.data.ReleaseVersion
import app.kitna.data.validateUpdateIdentity
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AppUpdateSafetyTest {
    private val hash = "a".repeat(64)
    private fun metadata(tag: String = "v0.8.0", apkUrl: String = "https://github.com/MT-Studio-dev/Kitna/releases/download/$tag/Kitna-${tag.removePrefix("v")}.apk", digest: String? = "sha256:$hash", checksum: Boolean = false, draft: Boolean = false, prerelease: Boolean = false): String = buildJsonObject {
        put("tag_name", tag); put("draft", draft); put("prerelease", prerelease); put("body", "Changes")
        putJsonArray("assets") {
            addJsonObject { put("name", "Kitna-${tag.removePrefix("v")}.apk"); put("size", 1234); put("browser_download_url", apkUrl); digest?.let { put("digest", it) } }
            if (checksum) addJsonObject { put("name", "Kitna-${tag.removePrefix("v")}.apk.sha256"); put("browser_download_url", "$apkUrl.sha256") }
        }
    }.toString()

    @Test fun stableReleasesRequireAValidChecksumAndExactRepositoryAsset() {
        val release = AppRelease.parse(metadata())
        assertEquals(ReleaseVersion(0, 8, 0), release.version)
        assertEquals(hash, release.sha256)
        assertEquals("Kitna-0.8.0.apk", release.assetName)
        assertNotNull(AppRelease.parse(metadata(digest = null, checksum = true)).checksumUrl)
        assertThrows(IllegalArgumentException::class.java) { AppRelease.parse(metadata(digest = null)) }
        assertThrows(IllegalArgumentException::class.java) { AppRelease.parse(metadata(digest = "sha256:short")) }
        assertThrows(IllegalArgumentException::class.java) { AppRelease.parse(metadata(draft = true)) }
        assertThrows(IllegalArgumentException::class.java) { AppRelease.parse(metadata(prerelease = true)) }
    }

    @Test fun unrelatedAssetsHttpCredentialsAndLookalikeHostsAreRejected() {
        listOf(
            "http://github.com/MT-Studio-dev/Kitna/releases/download/v0.8.0/Kitna-0.8.0.apk",
            "https://github.com.evil.example/MT-Studio-dev/Kitna/releases/download/v0.8.0/Kitna-0.8.0.apk",
            "https://github.com/other/Kitna/releases/download/v0.8.0/Kitna-0.8.0.apk",
            "https://user@github.com/MT-Studio-dev/Kitna/releases/download/v0.8.0/Kitna-0.8.0.apk",
            "https://github.com/MT-Studio-dev/Kitna/releases/download/v0.7.0/Kitna-0.8.0.apk",
            "https://github.com:8443/MT-Studio-dev/Kitna/releases/download/v0.8.0/Kitna-0.8.0.apk"
        ).forEach { url -> assertThrows(url, IllegalArgumentException::class.java) { AppRelease.parse(metadata(apkUrl = url)) } }
    }

    @Test fun sidecarChecksumMustNameExactlyTheDownloadedApk() {
        assertEquals(hash, AppRelease.checksum("${hash.uppercase()}  Kitna-0.8.0.apk\n", "Kitna-0.8.0.apk"))
        assertEquals(hash, AppRelease.checksum("$hash *Kitna-0.8.0.apk", "Kitna-0.8.0.apk"))
        assertThrows(IllegalArgumentException::class.java) { AppRelease.checksum("$hash  Other.apk", "Kitna-0.8.0.apk") }
        assertThrows(IllegalArgumentException::class.java) { AppRelease.checksum("$hash  Kitna-0.8.0.apk\n$hash  Other.apk", "Kitna-0.8.0.apk") }
    }

    @Test fun versionComparisonIsNumericAndUnstableOrAmbiguousNamesAreRejected() {
        assertTrue(ReleaseVersion.parse("v0.10.0") > ReleaseVersion.parse("0.9.9"))
        assertTrue(ReleaseVersion.parse("1.0.0") > ReleaseVersion.parse("0.999.999"))
        listOf("0.8", "0.08.0", "0.8.0-beta", "v0.8.0/path", "0.8.9999999999999999").forEach {
            assertThrows(IllegalStateException::class.java) { ReleaseVersion.parse(it) }
        }
    }

    @Test fun listSelectionUsesHighestNumericVersionAndHonorsTheChosenChannel() {
        val source = "[${metadata("v0.9.0")},${metadata("v0.8.0")},${metadata("v0.10.0", prerelease = true)},${metadata("v9.0.0", draft = true)}]"
        assertEquals(ReleaseVersion(0, 9, 0), AppRelease.select(source, includePreviews = false).second.version)
        val preview = AppRelease.select(source, includePreviews = true).second
        assertEquals(ReleaseVersion(0, 10, 0), preview.version)
        assertTrue(preview.preview)
        assertThrows(IllegalStateException::class.java) { AppRelease.select("[]", includePreviews = true) }
        assertThrows(IllegalStateException::class.java) { AppRelease.select("[${metadata(prerelease = true)}]", includePreviews = false) }
    }

    @Test fun packageSignatureAndBothVersionFieldsMustMatchBeforeInstallation() {
        val expected = ReleaseVersion(0, 8, 0)
        validateUpdateIdentity("app.kitna", 20, "0.8.0", setOf("original"), "app.kitna", 12, setOf("original"), expected)
        assertThrows(IllegalArgumentException::class.java) { validateUpdateIdentity("app.other", 20, "0.8.0", setOf("original"), "app.kitna", 12, setOf("original"), expected) }
        assertThrows(IllegalArgumentException::class.java) { validateUpdateIdentity("app.kitna", 12, "0.8.0", setOf("original"), "app.kitna", 12, setOf("original"), expected) }
        assertThrows(IllegalArgumentException::class.java) { validateUpdateIdentity("app.kitna", 20, "0.7.0", setOf("original"), "app.kitna", 12, setOf("original"), expected) }
        assertThrows(IllegalArgumentException::class.java) { validateUpdateIdentity("app.kitna", 20, "0.8.0", setOf("replacement"), "app.kitna", 12, setOf("original"), expected) }
        assertThrows(IllegalArgumentException::class.java) { validateUpdateIdentity("app.kitna", 20, "0.8.0", emptySet(), "app.kitna", 12, setOf("original"), expected) }
    }
}
