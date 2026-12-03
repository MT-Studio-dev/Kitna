package app.kitna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.core.*
import kotlinx.coroutines.launch

@Composable internal fun FriendRelationshipActions(book: Book, existing: Person, vm: KitnaViewModel, onRemoved: () -> Unit, onRestored: () -> Unit) {
    val scope = rememberCoroutineScope()
    val saving by vm.saving.collectAsStateWithLifecycle()
    var localBusy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by rememberSaveable { mutableStateOf(false) }
    val busy = saving || localBusy

    if (existing.hiddenFromFriends) OutlinedButton(onClick = {
        scope.launch { localBusy = true; error = null; vm.restorePerson(existing.id).onSuccess { onRestored() }.onFailure { error = it.message }; localBusy = false }
    }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add back to friends") }
    else TextButton(onClick = { remove = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Remove from friends list", color = MaterialTheme.colorScheme.error) }
    if (remove) {
        val problem = BookActions.friendRemovalProblem(book, existing.id)
        AlertDialog(onDismissRequest = { if (!busy) remove = false }, title = { Text(if (problem == null) "Remove ${existing.name} from friends?" else "Settle up before removing ${existing.name}") }, text = { Text(problem ?: "They will leave your Friends list on this phone. Your shared groups, expenses and repayment history stay intact. You can add them back later.") }, confirmButton = {
            if (problem == null) TextButton(onClick = {
                scope.launch { localBusy = true; error = null; vm.deletePerson(existing.id).onSuccess { remove = false; onRemoved() }.onFailure { error = it.message; remove = false }; localBusy = false }
            }, enabled = !busy) { Text("Remove friend", color = MaterialTheme.colorScheme.error) }
            else TextButton({ remove = false }) { Text("OK") }
        }, dismissButton = { if (problem == null) TextButton({ remove = false }, enabled = !busy) { Text("Cancel") } })
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
