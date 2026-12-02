@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.core.*
import app.kitna.data.CloudUiState
import app.kitna.data.SharedMemberContact
import kotlinx.coroutines.launch

internal data class GroupMemberPresentation(
    val name: String,
    val status: String,
    val email: String?,
    val emailExplanation: String?,
    val canEditEmail: Boolean,
    val showRemove: Boolean,
    val removeUnavailableReason: String?,
    val balance: Long,
    val hasOpenBalances: Boolean
)

/** Shared addresses come only from the viewer-authorized contact response, never the local friend cache. */
internal fun groupMemberPresentation(book: Book, group: Group, personId: String, cloud: CloudUiState, contact: SharedMemberContact? = null): GroupMemberPresentation {
    val person = book.people.first { it.id == personId }
    val link = book.sharedGroups.find { it.groupId == group.id }
    val participant = link?.snapshot?.participants?.find { it.id == link.people[personId] }
    val inactive = personId in book.inactiveMemberIds(group)
    val authorized = link == null || (cloud.session?.id == link.accountId && !link.revoked && link.snapshot?.participants?.any { it.id == link.myParticipantId && it.active } == true)
    val owner = link != null && authorized && link.snapshot?.group?.ownerId == cloud.session?.id
    val safeContact = contact.takeIf { authorized && link != null && it?.participantId == link.people[personId] }
    val unavailable = when {
        inactive -> "This person has left the group. Their history stays here."
        personId == "self" -> if (link != null) "To leave, use Leave group in Group settings." else "Your profile is managed from Account."
        group.archived -> "Restore this group before changing its members."
        !authorized -> "Sign in with this group's Google account to manage members."
        link != null && !owner -> "Only the group owner can remove members."
        link != null && cloud.ready != true -> "Connect to check this group's permissions."
        link != null && book.pendingChanges.any { it.groupId == group.id } -> "Send this group's saved changes before changing its members."
        else -> null
    }
    val canEditEmail = !inactive && personId != "self" && !group.archived && authorized && if (link == null) person.accountId.isBlank() else owner && participant?.userId == null && safeContact?.canEditEmail == true && cloud.invitationsReady && cloud.ready == true && book.pendingChanges.none { it.groupId == group.id }
    val status = when {
        inactive || safeContact?.status == "left" -> "Left group"
        personId == "self" -> "You"
        link == null -> "No account needed"
        participant?.userId != null || safeContact?.status == "joined" -> "Joined"
        safeContact?.status == "invited" -> "Invited"
        safeContact?.status == "expired" -> "Invitation expired"
        else -> "Not joined yet"
    }
    val email = when {
        link == null -> person.email.takeIf { it.isNotBlank() }
        personId == "self" && safeContact?.emailSource == "account" -> safeContact.email?.takeIf { it.isNotBlank() }
        owner && participant?.userId == null && safeContact?.emailSource == "invitation" -> safeContact.email?.takeIf { it.isNotBlank() }
        else -> null
    }
    val explanation = when {
        link == null && person.accountId.isNotBlank() -> "Connected account email"
        link == null -> if (email != null) "Saved with your friend on this phone" else null
        email != null && safeContact?.emailSource == "account" -> "Verified Google email"
        email != null && safeContact?.emailSource == "invitation" -> "Invitation email · visible to the group owner"
        safeContact != null && !safeContact.canEditEmail -> "This member's email is private."
        else -> null
    }
    val balance = Accounting.balances(book, group.id)[personId] ?: 0
    return GroupMemberPresentation(person.name, status, email, explanation, canEditEmail, personId != "self" && !inactive && (link == null || owner), unavailable, balance,
        Accounting.transfers(book, group.id).any { it.from == personId || it.to == personId })
}

@Composable internal fun GroupMemberDetailsSheet(book: Book, group: Group, personId: String, vm: KitnaViewModel, onRemoved: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val cloud by vm.cloud.state.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val link = book.sharedGroups.find { it.groupId == group.id }
    val scope = rememberCoroutineScope()
    var contact by remember(group.id, personId, cloud.session?.id) { mutableStateOf<SharedMemberContact?>(null) }
    var loading by remember { mutableStateOf(false) }
    var contactError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var editing by rememberSaveable(group.id, personId, cloud.session?.id) { mutableStateOf(false) }
    var email by rememberSaveable(group.id, personId, cloud.session?.id) { mutableStateOf("") }
    var error by rememberSaveable(group.id, personId, cloud.session?.id) { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    val busy = saving || localBusy || cloud.busy
    val details = groupMemberPresentation(book, group, personId, cloud, contact)
    LaunchedEffect(group.id, personId, cloud.session?.id, cloud.memberDetailsReady, link?.snapshot?.revision, refresh) {
        if (link != null) {
            loading = true; contactError = null; contact = null
            try { vm.cloud.memberDetails(group.id, personId).onSuccess { contact = it }.onFailure { contactError = it.message ?: "Member details aren't available right now." } }
            finally { loading = false }
        }
    }
    fun close() { if (!busy) { if (editing && email != details.email.orEmpty()) discard = true else onDismiss() } }
    ModalBottomSheet(onDismissRequest = ::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Member details", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); ActionIcon("close", "Close member details", ::close) }
            GroupMemberSummary(details, group.name)
            HorizontalDivider()
            if (editing) {
                OutlinedTextField(email, { email = it; error = null }, Modifier.fillMaxWidth(), label = { Text("Email address") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), isError = error != null, supportingText = { Text(error ?: if (link == null) "Optional. Saved with your friend on this phone." else "They can accept in Kitna after Google sign-in. No email is sent.") })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ editing = false; error = null }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy) { Text("Cancel") }
                    Button({
                        if (!busy) {
                            val clean = runCatching { EmailAddress.normalize(email).also { if (link != null) require(it.isNotBlank()) { "Enter their Google email." } } }
                            clean.onFailure { error = it.message }.onSuccess { address ->
                                localBusy = true; error = null
                                scope.launch { try {
                                    vm.saveGroupMemberEmail(group.id, personId, address).onSuccess {
                                        editing = false; notice = if (link == null) "Email saved" else "Invitation saved. They can accept it in Kitna."
                                        if (link != null) { contact = contact?.copy(email = address, emailSource = "invitation", status = "invited"); refresh++ }
                                    }.onFailure { error = it.message }
                                } finally { localBusy = false } }
                            }
                        }
                    }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy && details.canEditEmail) { Text(if (busy) "Saving…" else if (link == null) "Save email" else "Save & invite") }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Email", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Checking member details…", style = MaterialTheme.typography.bodySmall) }
                    else {
                        Text(details.email ?: if (details.canEditEmail) "No email added" else "Not shared", style = MaterialTheme.typography.bodyLarge)
                        details.emailExplanation?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (details.canEditEmail) TextButton({ email = details.email.orEmpty(); editing = true; error = null; notice = null }, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text(if (details.email == null) "Add email" else "Edit email") }
                        contactError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); TextButton({ refresh++ }, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text("Try again") } }
                    }
                }
                notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary) }
                if (details.showRemove) TextButton({ removing = true; error = null }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy && details.removeUnavailableReason == null) { Text("Remove from group", color = MaterialTheme.colorScheme.error) }
                details.removeUnavailableReason?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (removing) AlertDialog(onDismissRequest = { if (!busy) removing = false }, title = { Text("Remove ${details.name}?") }, text = { Text("Existing expenses and balances stay in ${group.name}. They won't be included in new expenses." + if (link != null) " Their account will lose access to this group." else "") },
        confirmButton = { TextButton({
            if (!busy && removing && details.removeUnavailableReason == null) {
                removing = false; localBusy = true; error = null
                scope.launch { try { vm.removeGroupMember(group.id, personId).onSuccess { (onRemoved ?: onDismiss)() }.onFailure { error = it.message } } finally { localBusy = false } }
            }
        }, enabled = !busy && details.removeUnavailableReason == null) { Text("Remove member", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton({ removing = false }, enabled = !busy) { Text("Keep member") } })
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Discard email changes?") }, text = { Text("Your email changes haven't been saved.") }, confirmButton = { TextButton(onDismiss) { Text("Discard") } }, dismissButton = { TextButton({ discard = false }) { Text("Keep editing") } })
}

@Composable internal fun GroupMemberSummary(details: GroupMemberPresentation, groupName: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Avatar(details.name, size = 56)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(details.name, style = MaterialTheme.typography.titleLarge); Text(details.status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Text(when { details.balance > 0 -> "${details.name} gets back ${money(details.balance)} in $groupName"; details.balance < 0 -> "${details.name} owes ${money(-details.balance)} in $groupName"; details.hasOpenBalances -> "${details.name} has open balances in $groupName"; else -> "Settled up in $groupName" }, style = MaterialTheme.typography.bodyLarge, color = when { details.balance > 0 -> Owed; details.balance < 0 -> Owe; else -> MaterialTheme.colorScheme.onSurface })
}
