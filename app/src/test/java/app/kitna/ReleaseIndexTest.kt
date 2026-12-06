package app.kitna

import app.kitna.data.AppRelease
import app.kitna.data.GitHubReleaseMetadataSource
import app.kitna.data.RELEASE_INDEX_URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ReleaseIndexTest {
    private val apiUrl = "https://api.github.com/repos/MT-Studio-dev/Kitna/releases?per_page=100&page="
    private val stable = cachedUpdateRelease.replace("0.0.0", "1.0.0")
    private val preview = cachedUpdateRelease.replace("0.0.0", "1.1.0").replace("\"prerelease\":false", "\"prerelease\":true")

    @Test fun publicFeedResolvesBothChannelsWithoutCallingTheRateLimitedApi() = runBlocking {
        val urls = mutableListOf<String>()
        val source = GitHubReleaseMetadataSource { url, _ ->
            urls.add(url)
            if (url == RELEASE_INDEX_URL) "[$stable,$preview]" else throw IOException("HTTP 403: rate limit exceeded")
        }
        repeat(3) {
            val list = source.releases()
            assertEquals("v1.0.0", AppRelease.select(list, includePreviews = false).second.tag)
            assertEquals("v1.1.0", AppRelease.select(list, includePreviews = true).second.tag)
        }
        assertEquals(List(3) { RELEASE_INDEX_URL }, urls)
    }

    @Test fun anUnavailableOrUnreadableFeedFallsBackToAllGitHubReleasePages() = runBlocking {
        for (invalid in listOf(null, "not JSON", """[{"missing":"assets"}]""")) {
            val urls = mutableListOf<String>()
            val source = GitHubReleaseMetadataSource { url, _ ->
                urls.add(url)
                when (url) {
                    RELEASE_INDEX_URL -> invalid ?: throw IOException("File unavailable")
                    apiUrl + "1" -> List(100) { stable }.joinToString(",", "[", "]")
                    apiUrl + "2" -> "[$preview]"
                    else -> error("Unexpected URL")
                }
            }
            assertEquals("v1.1.0", AppRelease.select(source.releases(), includePreviews = true).second.tag)
            assertEquals(listOf(RELEASE_INDEX_URL, apiUrl + "1", apiUrl + "2"), urls)
        }
    }
}
