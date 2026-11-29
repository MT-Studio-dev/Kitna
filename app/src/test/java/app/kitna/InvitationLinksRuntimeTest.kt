package app.kitna

import android.net.Uri
import app.kitna.data.InvitationLinks
import app.kitna.data.PendingInvitation
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InvitationLinksRuntimeTest {
    private val host = "mt-studio-dev.github.io"
    private val token = "ab".repeat(32)
    @Test fun httpsLinksHaveARealStaticPageAndKeepSecretsOutOfHttpRequests() {
        for (kind in listOf("group", "friend")) {
            val uri = Uri.parse(InvitationLinks.url(kind, token, host))
            assertEquals("https", uri.scheme)
            assertEquals(host, uri.host)
            assertEquals("/invite/", uri.path)
            assertNull(uri.query)
            assertEquals("$kind/$token", uri.encodedFragment)
            assertEquals(PendingInvitation(kind, token), InvitationLinks.parse(uri, host))
        }
    }
    @Test fun customAndLegacyRoutesRemainReadable() {
        assertEquals(PendingInvitation("group", "ABCD-EFGH-2345"), InvitationLinks.parse(Uri.parse("app.kitna://join?token=ABCD-EFGH-2345"), host))
        assertEquals(PendingInvitation("friend", token), InvitationLinks.parse(Uri.parse(InvitationLinks.url("friend", token, "")), host))
        assertEquals(PendingInvitation("group", token), InvitationLinks.parse(Uri.parse("https://$host/invite/group/$token"), host))
        assertEquals(PendingInvitation("friend", token), InvitationLinks.parse(Uri.parse("https://$host/invite/?kind=friend&token=$token"), host))
        assertEquals(PendingInvitation("group", token), InvitationLinks.parse(Uri.parse("https://$host/invite/index.html#group/$token"), host))
    }
    @Test fun foreignHostsCredentialsAmbiguousTokensAndMalformedRoutesAreRejected() {
        for (url in listOf("http://$host/invite/#group/$token", "https://evil.example/invite/#group/$token", "https://$host.evil.example/invite/#group/$token", "https://user@$host/invite/#group/$token", "https://$host:8443/invite/#group/$token", "https://$host/invite/#unknown/$token", "https://$host/invite/#group/short", "https://$host/invite/#group/$token/extra", "https://$host/invite/?kind=group&token=$token#friend/$token", "https://$host/invite/?kind=group&token=$token&token=$token", "app.kitna://friend?token=$token&token=$token", "https://$host/other/#group/$token")) {
            assertNull(url, InvitationLinks.parse(Uri.parse(url), host))
        }
        assertNull(InvitationLinks.parse(Uri.parse("https://$host/invite/#group/$token"), ""))
    }
}
