@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.data.CloudUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun InvitationsBanner(state: CloudUiState, onOpen: () -> Unit) {
    val count = state.incomingInvitationCount
    if (state.session != null && count > 0) ListItem(
        modifier = Modifier.clickable(onClick = onOpen).heightIn(min = 64.dp),
        leadingContent = { Glyph("mail", color = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(if (count == 1) "1 invitation" else "$count invitations") },
        supportingContent = { Text("Review and accept") }, trailingContent = { Glyph("chevron") },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer, headlineColor = MaterialTheme.colorScheme.onPrimaryContainer, supportingColor = MaterialTheme.colorScheme.onPrimaryContainer)
    )
}

@Composable internal fun FriendConnectionBanner(state: CloudUiState, onReview: () -> Unit) {
    if (state.session != null && state.friendConnectionIssues.isNotEmpty()) ListItem(
        modifier = Modifier.clickable(onClick = onReview).heightIn(min = 64.dp),
        headlineContent = { Text("Connection needs review") },
        supportingContent = { Text("Your existing history is kept separate") },
        trailingContent = { Glyph("chevron") }
    )
}

/** Uses the foreground sync's cached inbox; opening this screen never starts a second lookup loop. */
@Composable internal fun InvitationsPanel(vm: KitnaViewModel, onClose: () -> Unit) {
    val state by vm.cloud.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var localBusy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = localBusy || state.busy
    fun perform(action: suspend () -> Result<Unit>) {
        if (busy) return
        localBusy = true; error = null
        scope.launch {
            try { action().onFailure { error = it.message ?: "Could not open this invitation. Try again." } }
            catch (cancelled: CancellationException) { throw cancelled }
            finally { localBusy = false }
        }
    }
    InvitationsScreen(state, busy, error, onClose, onRefresh = { perform { vm.cloud.sync() } },
        onAcceptFriend = { id -> perform { vm.cloud.acceptFriendInvitation(invitationId = id) } },
        onAcceptGroup = { id -> perform { vm.cloud.acceptGroupEmail(id) } })
}

@Composable internal fun InvitationsScreen(
    state: CloudUiState, busy: Boolean, error: String?, onClose: () -> Unit, onRefresh: () -> Unit,
    onAcceptFriend: (String) -> Unit, onAcceptGroup: (String) -> Unit
) {
    BackHandler(onBack = onClose)
    Scaffold(topBar = { TopAppBar(title = { Text("Invitations") }, navigationIcon = { ActionIcon("back", "Back", onClose) }, actions = {
        TextButton(onRefresh, enabled = !busy && state.session != null) { Text("Refresh") }
    }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            error?.let { message -> item { Text(message, Modifier.padding(20.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) } }
            if (state.session == null) item { EmptyState("Sign in to see invitations", "Invitations are private to your Google account.") }
            else if (state.incomingInvitationCount == 0) item {
                when {
                    !state.inboxLoaded && busy -> { CircularProgressIndicator(Modifier.padding(20.dp)); Text("Checking invitations…", Modifier.padding(horizontal = 20.dp)) }
                    !state.inboxLoaded -> EmptyState("Check for invitations", "Connect and refresh to see friend and group invitations.")
                    else -> EmptyState("No pending invitations", "Friend and group invitations will appear here.")
                }
            }
            if (state.incomingFriends.isNotEmpty()) item { SectionLabel("Friends") }
            items(state.incomingFriends, key = { "friend:${it.id}" }) { invite ->
                ListItem(leadingContent = { Avatar(invite.name) }, headlineContent = { Text(invite.name) }, supportingContent = { Text("Wants to connect on Kitna") }, trailingContent = {
                    TextButton({ onAcceptFriend(invite.id) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Accept") }
                })
            }
            if (state.incomingGroups.isNotEmpty()) item { SectionLabel("Groups") }
            items(state.incomingGroups, key = { "group:${it.groupId}" }) { invite ->
                ListItem(leadingContent = { Avatar(invite.name, group = true) }, headlineContent = { Text(invite.name) }, supportingContent = { Text("Invited to join this group") }, trailingContent = {
                    TextButton({ onAcceptGroup(invite.groupId) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Join group") }
                })
            }
        }
    }
}
