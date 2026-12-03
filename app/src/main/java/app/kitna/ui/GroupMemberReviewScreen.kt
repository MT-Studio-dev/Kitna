@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.kitna.core.Group
import app.kitna.core.Person

/** Review is read-only. Membership, contact and invitation writes happen on confirmation. */
@Composable internal fun GroupMemberReviewScreen(
    group: Group, people: List<Person>, activeMembers: Set<String>, explicitInvites: Set<String>,
    shared: Boolean, shareOnConfirmation: Boolean, busy: Boolean, error: String?, canConfirm: Boolean,
    onBack: () -> Unit, onConfirm: () -> Unit, onDeselect: ((String) -> Unit)? = null,
    confirmedInvites: Map<String, String> = emptyMap()
) {
    val listState = rememberLazyListState()
    LaunchedEffect(error) { if (error != null) listState.scrollToItem(0) }
    val invitations = people.count { it.email.isNotBlank() && (it.id in explicitInvites || ((shared || shareOnConfirmation) && it.id !in activeMembers)) }
    val additions = people.count { it.id !in activeMembers }
    val confirmLabel = when {
        invitations > 0 && additions == 0 -> "Confirm invitations"
        invitations > 0 -> "Add & invite"
        else -> "Add members"
    }
    BackHandler { if (!busy) onBack() }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Review members") }, navigationIcon = { IconButton(onClick = onBack, enabled = !busy, modifier = Modifier.semantics { contentDescription = "Back" }) { Glyph("back") } }) },
        bottomBar = { Surface(tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm, enabled = !busy && canConfirm, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(if (busy) "Confirming…" else confirmLabel)
                }
                TextButton(onClick = onBack, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Edit selection") }
            }
        } }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(group.name, style = MaterialTheme.typography.titleLarge)
                Text("${people.size} selected · $additions to add", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { Text(when {
                shareOnConfirmation -> "Confirming will share this group, including its existing expenses and receipts. Selected people and current members with saved emails can receive an invitation in Kitna. They must accept after Google sign-in. No email message is sent."
                shared -> "Confirming adds these people to the shared group. People with an email receive an invitation in Kitna and must accept after Google sign-in. No email message is sent."
                else -> "Confirming adds these people to this phone's group. Emails are saved for later; no invitation is sent."
            }, style = MaterialTheme.typography.bodyMedium) }
            error?.let { message -> item { Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) } }
            if (people.isEmpty()) item { Text("No people selected. Edit selection to choose someone.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(people, key = { it.id }) { person ->
                val invited = person.email.isNotBlank() && (person.id in explicitInvites || ((shared || shareOnConfirmation) && person.id !in activeMembers))
                ListItem(
                    leadingContent = { Avatar(person.name) },
                    headlineContent = { Text(person.name) },
                    supportingContent = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(person.email.ifBlank { "Without email" })
                        Text(when { person.email.isNotBlank() && confirmedInvites[person.id] == person.email.trim().lowercase() -> "Invitation already saved"; invited -> "Invitation in Kitna after confirmation"; person.id in activeMembers -> "Already in group"; person.email.isBlank() -> "Track expenses without an account"; else -> "Contact email only · no invitation" }, style = MaterialTheme.typography.bodySmall)
                    } },
                    trailingContent = { onDeselect?.let { deselect -> TextButton(onClick = { deselect(person.id) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Deselect ${person.name}" }) { Text("Deselect") } } }
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable internal fun GroupInviteLinkReviewScreen(group: Group, shared: Boolean, busy: Boolean, error: String?, onBack: () -> Unit, onConfirm: () -> Unit) {
    BackHandler { if (!busy) onBack() }
    Scaffold(topBar = { TopAppBar(title = { Text("Review invitation") }, navigationIcon = { IconButton(onClick = onBack, enabled = !busy, modifier = Modifier.semantics { contentDescription = "Back" }) { Glyph("back") } }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(group.name, style = MaterialTheme.typography.titleLarge)
            Text(if (shared) "This link invites people to the shared group. They sign in and accept in Kitna before joining." else "Preparing this link shares the group, including its existing expenses, receipts and members. People who accept can see the group's shared records.")
            Text("You choose who receives the link from Android's share sheet. Forwarding a link does not automatically connect someone to an existing person's balances.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("No email or message is sent automatically.", style = MaterialTheme.typography.bodyMedium)
            error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) }
            Button(onClick = onConfirm, enabled = !busy && !group.deleted && !group.archived, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Text(if (busy) "Preparing invitation…" else if (shared) "Share invite link" else "Share group & prepare link")
            }
            TextButton(onClick = onBack, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
}
