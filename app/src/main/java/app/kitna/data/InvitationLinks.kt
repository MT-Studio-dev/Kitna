package app.kitna.data

import android.net.Uri
import app.kitna.BuildConfig

data class PendingInvitation(val kind: String, val token: String)

/** Accept only our explicit routes. Arbitrary web URLs never become bearer invitations. */
object InvitationLinks {
    private val tokenPattern = Regex("[A-Za-z0-9_-]{12,300}")
    fun parse(uri: Uri, expectedHost: String = BuildConfig.INVITE_HOST): PendingInvitation? {
        val kind: String
        val token: String
        if (uri.userInfo != null || uri.port != -1) return null
        if (uri.scheme == "app.kitna" && uri.host in setOf("join", "friend") && uri.path.orEmpty() in setOf("", "/") && uri.fragment == null) {
            kind = if (uri.host == "friend") "friend" else "group"
            token = uri.getQueryParameters("token").singleOrNull() ?: return null
        } else if (uri.scheme == "https" && expectedHost.isNotBlank() && uri.host.equals(expectedHost, ignoreCase = true)) {
            val parts = uri.pathSegments
            if (uri.path in setOf("/invite/", "/invite/index.html")) {
                if (uri.fragment != null && uri.query == null) {
                    val invitation = uri.fragment.orEmpty().split('/')
                    if (invitation.size != 2) return null
                    kind = invitation[0]; token = invitation[1]
                } else if (uri.fragment == null) {
                    kind = uri.getQueryParameters("kind").singleOrNull() ?: return null
                    token = uri.getQueryParameters("token").singleOrNull() ?: return null
                } else return null
            } else {
                // Preserve older path-shaped links. New links use one static page
                // and a fragment so bearer tokens do not reach hosting logs.
                if (parts.size != 3 || parts[0] != "invite" || uri.query != null || uri.fragment != null) return null
                kind = parts[1]; token = parts[2]
            }
        } else return null
        return token.takeIf { kind in setOf("group", "friend") && tokenPattern.matches(it) }?.let { PendingInvitation(kind, it) }
    }
    fun url(kind: String, token: String, host: String = BuildConfig.INVITE_HOST): String {
        require(kind in setOf("group", "friend") && tokenPattern.matches(token))
        return if (host.isBlank()) Uri.Builder().scheme("app.kitna").authority(if (kind == "group") "join" else "friend").appendQueryParameter("token", token).build().toString()
        else Uri.Builder().scheme("https").authority(host.lowercase()).path("/invite/").encodedFragment("$kind/$token").build().toString()
    }
}
