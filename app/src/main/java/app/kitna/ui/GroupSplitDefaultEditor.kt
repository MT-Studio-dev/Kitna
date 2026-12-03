@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.kitna.core.*
import app.kitna.data.GroupSplitPreference

@Composable internal fun GroupSplitDefaultEditor(book: Book, group: Group, accountId: String?, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val storage = remember(context) { GroupSplitPreference(context) }
    val initial = remember(group.id, accountId) { storage.read(book, group, accountId) }
    var custom by remember { mutableStateOf(initial.weights.isNotEmpty()) }
    val roster = book.activeMemberIds(group)
    var weights by remember { mutableStateOf(roster.associateWith { initial.weights[it]?.toString() ?: "1" }) }
    var error by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Your default split", style = MaterialTheme.typography.titleLarge)
            Text("Used for new expenses you add to this group on this phone. Existing expenses and other members' defaults stay the same.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!custom, { custom = false; error = null }, label = { Text("Equally") })
                FilterChip(custom, { custom = true; error = null }, label = { Text("Custom shares") })
            }
            if (custom) roster.forEach { id -> OutlinedTextField(weights[id].orEmpty(), { weights = weights + (id to it); error = null }, label = { Text("${book.personName(id)} · shares") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()) }
            Text("If the active members change, Kitna returns this default to an equal split.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({ runCatching { storage.save(book, group, accountId, if (custom) weights.mapValues { it.value.toLongOrNull() ?: error("Enter whole-number shares for every member.") } else emptyMap()) }.onSuccess { onSaved() }.onFailure { error = it.message } }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Save default") }
            TextButton(onDismiss, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
}
