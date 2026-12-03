package app.kitna.ui

import app.kitna.core.EmailAddress
import app.kitna.core.Person

/** Record each acknowledged invitation immediately, so retrying a later failure
 * does not repeat the invitations that already succeeded. A changed address is
 * a new invitation and must be confirmed again. */
internal suspend fun confirmMemberEmailInvitations(
    people: List<Person>, completed: Map<String, String>,
    send: suspend (Person) -> Result<Unit>, onCompleted: (String, String) -> Unit
) {
    val receipts = completed.toMutableMap()
    people.distinctBy { it.id }.forEach { person ->
        val email = EmailAddress.normalize(person.email).also { require(it.isNotBlank()) { "Enter their Google email." } }
        if (receipts[person.id] != email) {
            send(person.copy(email = email)).getOrThrow()
            receipts[person.id] = email
            onCompleted(person.id, email)
        }
    }
}
