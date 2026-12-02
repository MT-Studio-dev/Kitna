@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.core.*
import app.kitna.data.InvitationLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Local search is immediate. Only a selected contact URI is read; no address-book permission or upload. */
private val SelectedFriendsSaver = Saver<List<String>, ArrayList<String>>(save = { ArrayList(it) }, restore = { it.toList() })
@Composable internal fun AddFriendsScreen(
    book: Book, vm: KitnaViewModel, group: Group? = null,
    onClose: () -> Unit, onAccount: () -> Unit
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val cloud by vm.cloud.state.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable(group?.id, stateSaver = SelectedFriendsSaver) { mutableStateOf<List<String>>(emptyList()) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var personId by rememberSaveable { mutableStateOf(newId()) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var optional by rememberSaveable { mutableStateOf(false) }
    var withoutEmail by rememberSaveable { mutableStateOf(false) }
    var memberEmailId by rememberSaveable(group?.id) { mutableStateOf<String?>(null) }
    var inviteAfterSave by rememberSaveable { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var shareAfterSignIn by rememberSaveable { mutableStateOf(false) }
    var groupShareAfterSignIn by rememberSaveable { mutableStateOf(false) }
    var sharePersonId by rememberSaveable { mutableStateOf<String?>(null) }
    var emailAfterSignIn by rememberSaveable { mutableStateOf(false) }
    val busy = saving || localBusy || cloud.busy
    val currentGroup = group?.let { original -> book.groups.find { it.id == original.id } ?: original }
    val groupLink = group?.let { selectedGroup -> book.sharedGroups.find { it.groupId == selectedGroup.id } }
    val canAddMembers = groupLink == null || (!groupLink.revoked && cloud.session != null && groupLink.snapshot?.group?.ownerId == cloud.session?.id)
    val members = currentGroup?.let(book::activeMemberIds).orEmpty().toSet()
    val formerMembers = currentGroup?.let(book::inactiveMemberIds).orEmpty()
    val matches = remember(book, query) { book.visibleFriends().filter { query.isBlank() || it.name.contains(query.trim(), true) || it.email.contains(query.trim(), true) || it.phone.contains(query.trim(), true) }.sortedBy { it.name.lowercase() } }
    val removedFriends = remember(book, query) { book.people.filter { it.id != "self" && it.hiddenFromFriends && !book.isFriendVisible(it.id) && (query.isBlank() || it.name.contains(query.trim(), true) || it.email.contains(query.trim(), true) || it.phone.contains(query.trim(), true)) }.sortedBy { it.name.lowercase() } }

    fun manualEntry(invite: Boolean = false) {
        personId = newId(); name = query.takeUnless { '@' in it || it.any(Char::isDigit) }.orEmpty()
        email = query.takeIf { '@' in it }.orEmpty(); phone = query.takeIf { it.isNotBlank() && '@' !in it && it.any(Char::isDigit) }.orEmpty()
        optional = email.isNotBlank() || phone.isNotBlank(); withoutEmail = false; inviteAfterSave = invite; error = null; manual = true
    }
    fun signIn() {
        if (localBusy || cloud.busy) return
        localBusy = true; error = null
        scope.launch {
            try { vm.cloud.beginSignIn().onSuccess { url -> context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { error = it.message } }
            catch (failure: Exception) { if (failure is CancellationException) throw failure; error = "Could not open Google sign-in. Check that a browser is installed." }
            finally { localBusy = false }
        }
    }
    val contacts = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { uri ->
            runCatching {
                context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        name = cursor.getString(0).orEmpty(); phone = cursor.getString(1).orEmpty(); email = ""
                        personId = newId(); optional = phone.isNotBlank(); withoutEmail = false; inviteAfterSave = false; manual = true
                    }
                }
            }.onFailure { error = "Could not open this contact. You can add their name manually." }
        }
    }
    fun shareFriend(id: String?) {
        if (cloud.session == null) { sharePersonId = id; shareAfterSignIn = true; signIn(); return }
        if (busy) return
        localBusy = true; error = null
        scope.launch {
            try { vm.cloud.createFriendInvite(id).onSuccess { url -> shareInvitation(context, "Join me on Kitna to track and split expenses together.\n$url") }.onFailure { error = it.message } }
            catch (failure: Exception) { if (failure is CancellationException) throw failure; error = failure.message ?: "Could not open the invitation share sheet." }
            finally { localBusy = false }
        }
    }
    fun shareGroup() {
        val selectedGroup = currentGroup ?: return
        if (cloud.session == null) { groupShareAfterSignIn = true; signIn(); return }
        if (busy) return
        localBusy = true; error = null
        scope.launch {
            try {
                require(selectedGroup.kind != "Direct") { "Connect this friend from their expense history using their verified email." }
                if (groupLink == null) vm.cloud.shareGroup(selectedGroup.id).getOrThrow()
                val code = vm.cloud.groupCode(selectedGroup.id).getOrThrow().first
                shareInvitation(context, "Join our group ${selectedGroup.name} on Kitna to track and split expenses together.\n${InvitationLinks.url("group", code)}\nGroup code: $code")
            } catch (failure: Exception) { if (failure is CancellationException) throw failure; error = failure.message ?: "Could not prepare the group invitation." }
            finally { localBusy = false }
        }
    }
    LaunchedEffect(cloud.session?.id, cloud.busy, localBusy, shareAfterSignIn, groupShareAfterSignIn, emailAfterSignIn) {
        if (cloud.session != null && !cloud.busy && !localBusy) {
            if (shareAfterSignIn) { shareAfterSignIn = false; shareFriend(sharePersonId) }
            if (groupShareAfterSignIn) { groupShareAfterSignIn = false; shareGroup() }
            if (emailAfterSignIn) { emailAfterSignIn = false; manualEntry(true) }
        }
    }
    fun selectMember(person: Person, checked: Boolean) {
        if (!checked) selected = ArrayList(selected - person.id)
        else if (person.email.isBlank()) { focus.clearFocus(); memberEmailId = person.id; error = null }
        else selected = ArrayList((selected + person.id).distinct())
    }
    val editing = book.people.find { it.id == editingId }
    if (editing != null) {
        PersonEditor(book, editing, vm, onRemoved = { editingId = null; notice = "Removed from friends; history is kept" }, onRestored = { editingId = null; notice = "${editing.name} added back to friends" }) { editingId = null }
        return
    }
    BackHandler(onBack = onClose)
    Scaffold(topBar = { TopAppBar(title = { Text(if (group == null) "Add friends" else "Add members") }, navigationIcon = { ActionIcon("back", "Back", onClose) }, actions = {
        if (group != null) TextButton(onClick = {
            if (!busy && selected.isNotEmpty()) { localBusy = true; error = null; scope.launch { try { vm.addGroupMembers(group.id, selected.toSet()).onSuccess { onClose() }.onFailure { error = it.message } } finally { localBusy = false } } }
        }, enabled = !busy && canAddMembers && selected.isNotEmpty()) { Text(if (localBusy) "Adding…" else "Add (${selected.size})") }
    }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { OutlinedTextField(query, { query = it }, label = { Text("Enter name, email or phone number") }, singleLine = true, leadingIcon = { Glyph("search") }, modifier = Modifier.fillMaxWidth().padding(16.dp)) }
            if (group != null) item { Text("Add members with an email address, or choose Add without email. In shared groups, saved emails receive an invitation in Kitna.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (!canAddMembers) item { Text("Only the group owner can add members.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item { ListItem(modifier = Modifier.clickable(enabled = !busy) { if (group != null) shareGroup() else shareFriend(null) }.heightIn(min = 56.dp), leadingContent = { Glyph("share") }, headlineContent = { Text("Share invite link") }) }
            item { ListItem(modifier = Modifier.clickable(enabled = !busy && canAddMembers) { runCatching { contacts.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }.onFailure { error = "No contacts app is available. Add your friend manually." } }.heightIn(min = 56.dp), leadingContent = { Glyph("friends") }, headlineContent = { Text("Add from contacts") }) }
            item { ListItem(modifier = Modifier.clickable(enabled = !busy && canAddMembers) { manualEntry() }.heightIn(min = 56.dp), leadingContent = { Glyph("add") }, headlineContent = { Text(if (group == null) "Add manually" else "Add a new person") }) }
            if (group != null || '@' in query) item { ListItem(modifier = Modifier.clickable(enabled = !busy && canAddMembers) { if (cloud.session == null) { emailAfterSignIn = true; signIn() } else manualEntry(true) }.heightIn(min = 56.dp), leadingContent = { Glyph("mail") }, headlineContent = { Text("Invite by email") }) }
            error?.let { text -> item { Text(text, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) } }
            notice?.let { text -> item { Text(text, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary) } }
            if (group == null && cloud.friendConnectionIssues.isNotEmpty()) {
                item { SectionLabel("Connections to review") }
                items(cloud.friendConnectionIssues, key = { "connection:${it.userId}" }) { issue ->
                    ListItem(leadingContent = { Avatar(issue.name) }, headlineContent = { Text("${issue.name} · connection needs review") }, supportingContent = { Text(issue.message) })
                }
            }
            if (group == null && cloud.friendClaims.isNotEmpty()) {
                item { SectionLabel("Confirm your friend") }
                items(cloud.friendClaims, key = { "claim:${it.invitationId}" }) { claim ->
                    val localName = book.people.find { it.id == claim.localPersonId }?.name ?: "your saved friend"
                    ListItem(leadingContent = { Avatar(claim.accountName) }, headlineContent = { Text("Connect ${claim.accountName} to $localName?") }, supportingContent = {
                        Column { Text(claim.email); Text("Confirm this is the same person to keep their existing expenses together.", style = MaterialTheme.typography.bodySmall) }
                    }, trailingContent = {
                        TextButton(onClick = {
                            if (!busy) { localBusy = true; error = null; scope.launch {
                                try { vm.cloud.confirmFriendClaim(claim.invitationId).onSuccess { notice = if (vm.cloud.state.value.friendConnectionIssues.any { it.localPersonId == claim.localPersonId }) "Existing history needs review. Your records are kept separate." else "$localName connected" }.onFailure { error = it.message } }
                                finally { localBusy = false }
                            } }
                        }, enabled = !busy) { Text("Connect") }
                    })
                }
            }
            if (group == null && cloud.friendInvitations.isNotEmpty()) {
                item { SectionLabel("Invitations") }
                items(cloud.friendInvitations, key = { "invite:${it.id}" }) { invite ->
                    ListItem(leadingContent = { Avatar(invite.name) }, headlineContent = { Text(if (invite.incoming) "${invite.name} invited you" else "Invite to ${invite.email.ifBlank { invite.name }}") }, supportingContent = { Text(when (invite.status) { "expired" -> "Expired"; "revoked" -> "Revoked"; "accepted" -> if (cloud.friendClaims.any { it.invitationId == invite.id }) "Accepted · confirm their identity" else if (cloud.friendConnectionIssues.any { it.invitationId == invite.id }) "Accepted · connection needs review" else "Connected"; else -> if (invite.incoming) "Accept to connect on Kitna" else "Waiting for acceptance" }) }, trailingContent = {
                        if (invite.status == "pending") TextButton(onClick = {
                            if (!busy) { localBusy = true; error = null; scope.launch {
                                try {
                                    val result = if (invite.incoming) vm.cloud.acceptFriendInvitation(invitationId = invite.id) else vm.cloud.revokeFriendInvitation(invite.id)
                                    result.onSuccess { notice = if (invite.incoming && vm.cloud.state.value.friendConnectionIssues.any { it.invitationId == invite.id }) "Invitation accepted. Review the existing history below." else if (invite.incoming) "Friend connected" else "Invitation revoked" }.onFailure { error = it.message }
                                } finally { localBusy = false }
                            } }
                        }, enabled = !busy) { Text(if (invite.incoming) "Accept" else "Revoke") }
                    })
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)); SectionLabel(if (group == null) "Your friends" else "Choose friends") }
            if (matches.isEmpty()) item { Text(if (query.isBlank()) "Add someone by name to start splitting expenses." else "No saved friends match. Add them by name or invite their email.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(matches, key = { it.id }) { person ->
                val added = person.id in members
                val former = person.id in formerMembers
                val selectable = !busy && !added && canAddMembers && !(former && groupLink != null)
                ListItem(modifier = Modifier.clickable(enabled = selectable) { if (group == null) editingId = person.id else selectMember(person, person.id !in selected) }.heightIn(min = 64.dp), leadingContent = { Avatar(person.name) }, headlineContent = { Text(person.name) }, supportingContent = {
                    Text(when { added -> "Already in group"; former && groupLink != null -> "Previously removed · invite by email"; former -> "Previously removed"; person.accountId.isNotBlank() -> "Connected on Kitna"; person.email.isNotBlank() -> person.email; person.phone.isNotBlank() -> person.phone; group != null -> "Email needed · tap to add"; else -> "Track expenses together" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }, trailingContent = {
                    if (group != null) Checkbox(checked = added || person.id in selected, onCheckedChange = if (!selectable) null else ({ checked -> selectMember(person, checked) }), enabled = selectable)
                    else TextButton({ shareFriend(person.id) }, enabled = !busy) { Text("Invite") }
                })
            }
            if (removedFriends.isNotEmpty()) item { HorizontalDivider(Modifier.padding(vertical = 8.dp)); SectionLabel("Removed friends"); Text("Add someone back to reuse their existing expenses and group memberships.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            items(removedFriends, key = { "removed:${it.id}" }) { person ->
                ListItem(leadingContent = { Avatar(person.name) }, headlineContent = { Text(person.name) }, supportingContent = { Text("History kept") }, trailingContent = {
                    TextButton({ if (!busy) scope.launch { localBusy = true; error = null; vm.restorePerson(person.id).onSuccess { notice = "${person.name} added back to friends" }.onFailure { error = it.message }; localBusy = false } }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add back") }
                })
            }
        }
    }
    if (manual) ModalBottomSheet(onDismissRequest = { if (!busy) manual = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(max = 600.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (inviteAfterSave) "Invite by email" else if (group != null) "Add a member" else "Add a friend", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it; error = null }, label = { Text("Friend's name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (optional || inviteAfterSave || group != null) {
                OutlinedTextField(email, { email = it; error = null }, label = { Text(if (inviteAfterSave) "Google email" else if (group != null && !withoutEmail) "Email address" else "Email (optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                if (!inviteAfterSave) OutlinedTextField(phone, { phone = it; error = null }, label = { Text("Phone (optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
            } else TextButton({ optional = true }) { Text("Add email or phone") }
            if (group != null && !inviteAfterSave) TextButton({ withoutEmail = !withoutEmail; error = null }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) { Text(if (withoutEmail) "Use an email instead" else "Add without email") }
            Text(if (inviteAfterSave) "They accept after signing in with this verified Google email. No email message is sent automatically." else if (groupLink != null && !withoutEmail) "After you add them to the shared group, they can accept in Kitna with this email. No email message is sent." else if (group != null && !withoutEmail) "Save their email for an invitation later. No invitation is sent automatically." else "No account is needed. You can invite them later.", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
        if (!busy) { localBusy = true; error = null; scope.launch {
            try {
                val address = EmailAddress.normalize(email)
                require(group == null || inviteAfterSave || withoutEmail || address.isNotBlank()) { "Enter an email address, or choose Add without email." }
                val existing = book.people.find { it.id != "self" && ((email.isNotBlank() && it.email.equals(email.trim(), true)) || (phone.isNotBlank() && it.phone.filter(Char::isDigit) == phone.filter(Char::isDigit)) || it.name.equals(name.trim(), true)) }
                require(!inviteAfterSave || existing == null || existing.email.equals(email.trim(), true)) { "This name is already saved. Open that friend to add their email, then invite them." }
                val person = existing?.let { if (address.isNotBlank() && it.email.isBlank()) it.copy(email = address) else it } ?: Person(id = personId, name = name.trim(), email = address, phone = phone)
                require(group == null || withoutEmail || person.email.isNotBlank()) { "Add their email first, or choose Add without email." }
                if (existing != person) vm.savePerson(person).getOrThrow()
                if (person.hiddenFromFriends) vm.restorePerson(person.id).getOrThrow()
                if (inviteAfterSave) {
                    if (group != null) {
                        if (person.id !in members && !(groupLink != null && person.id in formerMembers)) vm.addGroupMembers(group.id, setOf(person.id)).getOrThrow()
                        vm.cloud.inviteEmail(group.id, person.id, person.name, email).getOrThrow()
                    } else vm.cloud.sendFriendEmail(person.id, email).getOrThrow()
                    notice = "Invitation ready. They can accept in Kitna."
                } else { if (group != null && person.id !in members) selected = ArrayList((selected + person.id).distinct()); notice = if (existing == null) "${person.name} added" else "${person.name} is already a friend" }
                manual = false
            } catch (failure: Exception) { if (failure is CancellationException) throw failure; error = failure.message ?: "Could not add this friend." }
            finally { localBusy = false }
        } }
    }, enabled = !busy && name.isNotBlank() && (!inviteAfterSave || email.isNotBlank()) && (group == null || withoutEmail || email.isNotBlank()), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (busy) "Adding…" else if (inviteAfterSave) "Invite" else if (group != null) "Select member" else "Add friend") }
            TextButton({ manual = false }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
    memberEmailId?.let { id -> book.people.find { it.id == id }?.let { person ->
        GroupMemberEmailPrompt(person, busy, onDismiss = { memberEmailId = null },
            onSaveEmail = { address -> vm.savePerson(person.copy(email = address)) },
            onSelected = { selected = ArrayList((selected + person.id).distinct()); memberEmailId = null })
    } }
}

internal fun shareInvitation(context: android.content.Context, message: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message) }, "Invite with Kitna"))
}
