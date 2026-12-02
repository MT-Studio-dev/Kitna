package app.kitna

import app.kitna.core.*
import app.kitna.data.*
import app.kitna.ui.groupMemberPresentation
import org.junit.Assert.*
import org.junit.Test

class GroupMemberPresentationTest {
    private val cloud = CloudUiState(session = sharingSession, ready = true, invitationsReady = true)
    private fun contact(book: Book, id: String = "alex", email: String? = "invited@example.com", source: String? = "invitation", canEdit: Boolean = true, status: String = "invited") = SharedMemberContact(
        participantId = book.sharedGroups.single().people.getValue(id), email = email, emailSource = source, canEditEmail = canEdit, status = status, expiresAt = null
    )

    @Test fun localEmailEditingAndRemovalDoNotRequireAnAccountOrZeroBalance() {
        val fixture = sharingFixture().local
        val details = groupMemberPresentation(fixture, fixture.groups.single(), "alex", CloudUiState())
        assertTrue(details.canEditEmail)
        assertTrue(details.showRemove)
        assertNull(details.removeUnavailableReason)
        assertEquals("No account needed", details.status)
        assertEquals(-15000L, details.balance)
    }

    @Test fun ownersSeeOnlyTheAuthorizedInvitationEmailForAnUnclaimedMember() {
        val book = sharingFixture().accepted
        val details = groupMemberPresentation(book, book.groups.single(), "alex", cloud, contact(book))
        assertEquals("invited@example.com", details.email)
        assertEquals("Invited", details.status)
        assertTrue(details.canEditEmail)
        assertTrue(details.showRemove)
    }

    @Test fun cachedLocalEmailIsNeverASharedAccountEmailSource() {
        val original = sharingFixture().accepted
        val book = original.copy(people = original.people.map { if (it.id == "alex") it.copy(email = "private-cache@example.com") else it })
        val details = groupMemberPresentation(book, book.groups.single(), "alex", cloud, contact(book, email = null, source = null, canEdit = false))
        assertNull(details.email)
        assertFalse(details.canEditEmail)
        assertEquals("This member's email is private.", details.emailExplanation)
    }

    @Test fun anOwnershipChangeImmediatelyHidesStaleInvitationContactAndControls() {
        val original = sharingFixture().accepted
        val staleContact = contact(original)
        val book = original.copy(sharedGroups = original.sharedGroups.map { link ->
            val snapshot = requireNotNull(link.snapshot)
            link.copy(snapshot = snapshot.copy(group = snapshot.group.copy(ownerId = "new-owner")))
        })
        val details = groupMemberPresentation(book, book.groups.single(), "alex", cloud, staleContact)
        assertNull(details.email)
        assertFalse(details.canEditEmail)
        assertFalse(details.showRemove)
        assertEquals("Only the group owner can remove members.", details.removeUnavailableReason)
    }

    @Test fun aJoinedIdentityCannotBeEditedEvenWithAStaleInvitationResponse() {
        val original = sharingFixture().accepted
        val staleContact = contact(original)
        val book = original.copy(sharedGroups = original.sharedGroups.map { link ->
            val snapshot = requireNotNull(link.snapshot)
            link.copy(snapshot = snapshot.copy(participants = snapshot.participants.map { if (it.id == link.people["alex"]) it.copy(userId = "joined-friend") else it }))
        })
        val details = groupMemberPresentation(book, book.groups.single(), "alex", cloud, staleContact)
        assertEquals("Joined", details.status)
        assertNull(details.email)
        assertFalse(details.canEditEmail)
    }

    @Test fun wrongAccountsAndInactiveMembersCannotReuseDetailsOrManagementControls() {
        val book = sharingFixture().accepted
        val wrong = groupMemberPresentation(book, book.groups.single(), "alex", cloud.copy(session = sharingSession.copy(id = "other-account")), contact(book))
        assertNull(wrong.email)
        assertFalse(wrong.canEditEmail)
        assertFalse(wrong.showRemove)
        val inactive = book.copy(groups = book.groups.map { it.copy(inactiveMembers = setOf("alex")) })
        val left = groupMemberPresentation(inactive, inactive.groups.single(), "alex", cloud, contact(book))
        assertEquals("Left group", left.status)
        assertFalse(left.canEditEmail)
        assertFalse(left.showRemove)
    }

    @Test fun selfUsesOnlyItsVerifiedEmailAndPendingChangesBlockMemberChanges() {
        val book = sharingFixture().accepted
        val self = groupMemberPresentation(book, book.groups.single(), "self", cloud, contact(book, id = "self", email = "owner@example.com", source = "account", canEdit = false, status = "joined"))
        assertEquals("owner@example.com", self.email)
        assertEquals("Verified Google email", self.emailExplanation)
        assertFalse(self.canEditEmail)
        assertFalse(self.showRemove)
        val queued = book.copy(pendingChanges = listOf(SharedChange(accountId = sharingOwner, groupId = book.groups.single().id, kind = "expense", entityId = "bill", payload = "{}")))
        val waiting = groupMemberPresentation(queued, queued.groups.single(), "alex", cloud, contact(book))
        assertFalse(waiting.canEditEmail)
        assertTrue(waiting.removeUnavailableReason!!.contains("saved changes"))
    }
}
