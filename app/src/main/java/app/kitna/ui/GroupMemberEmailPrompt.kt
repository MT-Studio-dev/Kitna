package app.kitna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.kitna.core.EmailAddress
import app.kitna.core.Person
import kotlinx.coroutines.launch

/** Adding a name-only member always requires an explicit choice by the user. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun GroupMemberEmailPrompt(
    person: Person, busy: Boolean, onDismiss: () -> Unit,
    onSaveEmail: suspend (String) -> Result<Unit>, onSelected: () -> Unit
) {
    var email by rememberSaveable(person.id) { mutableStateOf(person.email) }
    var error by rememberSaveable(person.id) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val working = busy || saving
    ModalBottomSheet(onDismissRequest = { if (!working) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add ${person.name}", style = MaterialTheme.typography.titleLarge)
            Text("Add an email so you can invite them later, or choose to track their expenses without one.")
            OutlinedTextField(email, { email = it; error = null }, Modifier.fillMaxWidth(), label = { Text("Email address") },
                singleLine = true, enabled = !working, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                isError = error != null, supportingText = if (error == null) null else ({ Text(error!!, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }))
            Text("Saving an email does not send an invitation.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button({
            val address = runCatching { EmailAddress.normalize(email).also { require(it.isNotBlank()) { "Enter an email address, or choose Add without email." } } }
            address.onFailure { error = it.message }.onSuccess { normalized ->
                saving = true; error = null
                scope.launch { try { onSaveEmail(normalized).onSuccess { onSelected() }.onFailure { error = it.message ?: "Could not save this email. Try again." } } finally { saving = false } }
            }
            }, enabled = !working && email.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (saving) "Saving…" else "Save email & select") }
            OutlinedButton(onSelected, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !working) { Text("Add without email") }
            TextButton(onDismiss, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
}
