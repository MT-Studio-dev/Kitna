package app.kitna

import app.kitna.core.*
import app.kitna.ui.groupActionAvailability
import org.junit.Assert.*
import org.junit.Test

class GroupActionAvailabilityTest {
    @Test fun localGroupsOfferArchiveButNeverLeaveAndArchivedGroupsOfferRestore() {
        val group = Group("local", "Home", listOf("self"))
        val book = Book(groups = listOf(group))
        val actions = groupActionAvailability(book, group, null)
        assertTrue(actions.canAddExpense)
        assertTrue(actions.canAddMembers)
        assertNull(actions.archiveUnavailableReason)
        assertFalse(actions.showLeave)
        val restored = group.copy(archived = true)
        val archived = groupActionAvailability(book.copy(groups = listOf(restored)), restored, null)
        assertFalse(archived.canAddExpense)
        assertFalse(archived.canAddMembers)
        assertNull(archived.archiveUnavailableReason)
    }

    @Test fun wrongAccountAndRevokedMembershipCannotModifyOrLeave() {
        val fixture = sharingFixture()
        val group = fixture.accepted.groups.single()
        val wrong = groupActionAvailability(fixture.accepted, group, "another-account")
        assertFalse(wrong.canAddExpense)
        assertFalse(wrong.canAddMembers)
        assertFalse(wrong.showLeave)
        assertTrue(wrong.archiveUnavailableReason!!.contains("Sign in"))
        val revoked = fixture.accepted.copy(sharedGroups = fixture.accepted.sharedGroups.map { it.copy(revoked = true) })
        val ended = groupActionAvailability(revoked, group, sharingOwner)
        assertFalse(ended.canAddExpense)
        assertFalse(ended.canAddMembers)
        assertFalse(ended.showLeave)
        assertTrue(ended.archiveUnavailableReason!!.contains("ended"))
    }

    @Test fun ownersNeedAJoinedReplacementAndNoUnsentChangesBeforeLeaving() {
        val fixture = sharingFixture()
        val group = fixture.accepted.groups.single()
        assertTrue(groupActionAvailability(fixture.accepted, group, sharingOwner).leaveUnavailableReason!!.contains("Another friend must join"))
        val joined = fixture.accepted.copy(sharedGroups = fixture.accepted.sharedGroups.map { link ->
            val snapshot = requireNotNull(link.snapshot)
            link.copy(snapshot = snapshot.copy(participants = snapshot.participants.map { if (it.id == link.myParticipantId) it else it.copy(userId = "joined-friend") }))
        })
        val allowed = groupActionAvailability(joined, group, sharingOwner)
        assertTrue(allowed.showLeave)
        assertNull(allowed.leaveUnavailableReason)
        val queued = joined.copy(pendingChanges = listOf(SharedChange(accountId = sharingOwner, groupId = group.id, kind = "group", entityId = group.id, payload = "{}")))
        assertTrue(groupActionAvailability(queued, group, sharingOwner).leaveUnavailableReason!!.contains("saved changes"))
    }

    @Test fun regularJoinedMembersCanAddExpensesAndLeaveButCannotChangeGroupSettings() {
        val fixture = sharingFixture()
        val group = fixture.accepted.groups.single()
        val memberBook = fixture.accepted.copy(sharedGroups = fixture.accepted.sharedGroups.map { link ->
            val snapshot = requireNotNull(link.snapshot)
            link.copy(snapshot = snapshot.copy(group = snapshot.group.copy(ownerId = "other-owner")))
        })
        val actions = groupActionAvailability(memberBook, group, sharingOwner)
        assertTrue(actions.canAddExpense)
        assertFalse(actions.canAddMembers)
        assertTrue(actions.showLeave)
        assertNull(actions.leaveUnavailableReason)
        assertTrue(actions.archiveUnavailableReason!!.contains("Only the group owner"))
    }

    @Test fun pendingReviewDisablesNewEditsAndInactiveMembersCannotLeave() {
        val fixture = sharingFixture()
        val group = fixture.accepted.groups.single()
        val review = fixture.accepted.copy(pendingChanges = listOf(SharedChange(accountId = sharingOwner, groupId = group.id, kind = "expense", entityId = "bill", payload = "{}", error = "Conflict", conflict = true)))
        val actions = groupActionAvailability(review, group, sharingOwner)
        assertFalse(actions.canAddExpense)
        assertFalse(actions.canAddMembers)
        assertTrue(actions.archiveUnavailableReason!!.contains("Review"))
        val inactive = fixture.accepted.copy(sharedGroups = fixture.accepted.sharedGroups.map { link ->
            val snapshot = requireNotNull(link.snapshot)
            link.copy(snapshot = snapshot.copy(participants = snapshot.participants.map { it.copy(active = it.id != link.myParticipantId) }))
        })
        assertFalse(groupActionAvailability(inactive, group, sharingOwner).showLeave)
    }
}
