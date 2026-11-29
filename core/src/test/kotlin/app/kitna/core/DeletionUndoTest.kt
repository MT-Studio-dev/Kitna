package app.kitna.core

import org.junit.Assert.*
import org.junit.Test

class DeletionUndoTest {
    private val group = Group("trip", "Trip", listOf("self", "friend"))
    private val expense = Expense("bill", group.id, "Dinner", 1001, mapOf("self" to 1001L), mapOf("self" to 500L, "friend" to 501L), notes = "Keep notes")
    private val payment = Settlement("payment", group.id, "friend", "self", 200, reference = "Paid once")
    private fun sample() = Book(people = listOf(Person("self", "You"), Person("friend", "Alex")), groups = listOf(group), expenses = listOf(expense), settlements = listOf(payment))
    private fun rejected(block: () -> Unit) { try { block(); fail("Expected stale undo to fail") } catch (_: IllegalArgumentException) { } }

    @Test fun expenseUndoRestoresExactAllocationsNotesAndBalanceWithoutAnotherExpense() {
        val original = sample()
        val deleted = BookActions.deleteExpense(original, expense.id)
        val token = DeletionUndo.captureExpense(deleted, expense)
        val restored = DeletionUndo.expense(deleted, token)
        BookValidation.validate(restored)
        assertEquals(original.expenses, restored.expenses)
        assertEquals(Accounting.balances(original, group.id), Accounting.balances(restored, group.id))
        assertEquals(2, restored.revisions.size)
        rejected { DeletionUndo.expense(restored, token) }
    }

    @Test fun undoCannotOverwriteAnExpenseEditedOrRestoredAfterDeletion() {
        val deleted = BookActions.deleteExpense(sample(), expense.id)
        val token = DeletionUndo.captureExpense(deleted, expense)
        rejected { DeletionUndo.expense(deleted.copy(expenses = listOf(expense.copy(deleted = true, notes = "Newer change"))), token) }
        rejected { DeletionUndo.expense(BookActions.restoreExpense(deleted, expense.id), token) }
        assertTrue(deleted.expenses.single().deleted)
    }

    @Test fun repaymentUndoRestoresItsOriginalFinancialEffectAndRejectsRepeat() {
        val original = sample()
        val deleted = BookActions.deleteSettlement(original, payment.id)
        val token = DeletionUndo.captureSettlements(deleted, listOf(payment))
        val restored = DeletionUndo.settlements(deleted, token)
        BookValidation.validate(restored)
        assertEquals(original.settlements, restored.settlements)
        assertEquals(Accounting.friendBalances(original), Accounting.friendBalances(restored))
        rejected { DeletionUndo.settlements(restored, token) }
    }

    @Test fun allocatedPaymentUndoChecksEveryPortionBeforeRestoringAny() {
        val second = payment.copy(id = "portion-two", amount = 100)
        val original = sample().copy(settlements = listOf(payment, second))
        val deleted = BookActions.deleteSettlement(BookActions.deleteSettlement(original, payment.id), second.id)
        val token = DeletionUndo.captureSettlements(deleted, listOf(payment, second))
        val changed = deleted.copy(settlements = deleted.settlements.map { if (it.id == second.id) it.copy(reference = "Later change") else it })
        rejected { DeletionUndo.settlements(changed, token) }
        assertTrue(changed.settlements.all { it.deleted })
        assertEquals(original.settlements, DeletionUndo.settlements(deleted, token).settlements)
    }

    @Test fun undoHonorsArchivedGroupAndMissingRecordRules() {
        val deleted = BookActions.deleteExpense(sample(), expense.id)
        val token = DeletionUndo.captureExpense(deleted, expense)
        rejected { DeletionUndo.expense(deleted.copy(groups = listOf(group.copy(archived = true))), token) }
        rejected { DeletionUndo.expense(deleted.copy(expenses = emptyList()), token) }
        rejected { DeletionUndo.captureSettlements(sample(), emptyList()) }
        rejected { DeletionUndo.captureSettlements(sample(), listOf(payment, payment)) }
    }

    @Test fun localRestoreThenDeleteWithIdenticalPayloadInvalidatesOldUndo() {
        val deletedExpense = BookActions.deleteExpense(sample(), expense.id)
        val expenseToken = DeletionUndo.captureExpense(deletedExpense, expense)
        val deletedAgain = BookActions.deleteExpense(BookActions.restoreExpense(deletedExpense, expense.id), expense.id)
        assertEquals(expense.copy(deleted = true), deletedAgain.expenses.single())
        rejected { DeletionUndo.expense(deletedAgain, expenseToken) }

        val deletedPayment = BookActions.deleteSettlement(sample(), payment.id)
        val paymentToken = DeletionUndo.captureSettlements(deletedPayment, listOf(payment))
        val deletedPaymentAgain = BookActions.deleteSettlement(BookActions.saveSettlement(deletedPayment, payment), payment.id)
        assertEquals(payment.copy(deleted = true), deletedPaymentAgain.settlements.single())
        rejected { DeletionUndo.settlements(deletedPaymentAgain, paymentToken) }
    }

    private val owner = "11111111-1111-4111-8111-111111111111"
    private fun shared() = SharedBooks.prepareShare(sample(), group.id, owner).copy(pendingChanges = emptyList())
    private fun acknowledge(book: Book, kind: String, version: Long): Book {
        val command = book.pendingChanges.last { it.kind == kind }
        return book.copy(pendingChanges = book.pendingChanges.filterNot { it.id == command.id }, sharedGroups = book.sharedGroups.map { it.copy(versions = it.versions + ("$kind:${command.entityId}" to version)) })
    }

    @Test fun sharedOwnDeleteAcknowledgementKeepsUndoGenerationStable() {
        val base = shared()
        val deleted = SharedBooks.queueChanges(base, BookActions.deleteExpense(base, expense.id), owner)
        val token = DeletionUndo.captureExpense(deleted, expense)
        assertEquals(2L, token.generation.effectiveVersion)
        val acknowledged = acknowledge(deleted, "expense", 2)
        val restored = SharedBooks.queueChanges(acknowledged, DeletionUndo.expense(acknowledged, token), owner)
        assertEquals(expense, restored.expenses.single())
        assertEquals(2L, restored.pendingChanges.single().expectedVersion)
        BookValidation.validate(restored)
    }

    @Test fun sharedNewerRestoreDeleteGenerationRejectsUndoEvenWithIdenticalPayload() {
        val base = shared()
        val deleted = SharedBooks.queueChanges(base, BookActions.deleteExpense(base, expense.id), owner)
        val token = DeletionUndo.captureExpense(deleted, expense)
        val ownAck = acknowledge(deleted, "expense", 2)
        val remoteId = token.generation.remoteRecordId!!
        val newer = ownAck.copy(sharedGroups = ownAck.sharedGroups.map { it.copy(versions = it.versions + ("expense:$remoteId" to 4L)) })
        assertEquals(token.original.copy(deleted = true), newer.expenses.single())
        rejected { DeletionUndo.expense(newer, token) }

        val deletedPayment = SharedBooks.queueChanges(base, BookActions.deleteSettlement(base, payment.id), owner)
        val paymentToken = DeletionUndo.captureSettlements(deletedPayment, listOf(payment))
        val paymentAck = acknowledge(deletedPayment, "settlement", 2)
        assertEquals(payment, DeletionUndo.settlements(paymentAck, paymentToken).settlements.single())
        val remotePayment = paymentToken.generations.single().remoteRecordId!!
        val newerPayment = paymentAck.copy(sharedGroups = paymentAck.sharedGroups.map { it.copy(versions = it.versions + ("settlement:$remotePayment" to 4L)) })
        rejected { DeletionUndo.settlements(newerPayment, paymentToken) }
    }

    @Test fun settlementDeleteUndoKeepsBothDurableCommandsInOrder() {
        val base = shared()
        val deleted = SharedBooks.queueChanges(base, BookActions.deleteSettlement(base, payment.id), owner)
        val token = DeletionUndo.captureSettlements(deleted, listOf(payment))
        val restored = SharedBooks.queueChanges(deleted, DeletionUndo.settlements(deleted, token), owner)
        assertEquals(listOf(1L, 2L), restored.pendingChanges.map { it.expectedVersion })
        assertTrue(restored.pendingChanges.containsAll(deleted.pendingChanges))
        assertEquals(payment, restored.settlements.single())
        BookValidation.validate(restored)
    }

    @Test fun ownAcknowledgedPrefixIsAllowedButForeignAdvancesCannotHideBehindPendingEdits() {
        val base = shared()
        val first = SharedBooks.queueChanges(base, BookActions.saveExpense(base, expense.copy(notes = "First edit")), owner)
        val secondValue = expense.copy(notes = "Second edit")
        val second = SharedBooks.queueChanges(first, BookActions.saveExpense(first, secondValue), owner)
        val deleted = SharedBooks.queueChanges(second, BookActions.deleteExpense(second, expense.id), owner)
        val token = DeletionUndo.captureExpense(deleted, secondValue)
        assertEquals(4L, token.generation.effectiveVersion)
        assertEquals(listOf(1L, 2L, 3L), token.generation.queuedVersions.map { it.expectedVersion })
        val firstCommand = deleted.pendingChanges.first { it.kind == "expense" }
        val ownPrefixAck = deleted.copy(pendingChanges = deleted.pendingChanges.filterNot { it.id == firstCommand.id }, sharedGroups = deleted.sharedGroups.map { it.copy(versions = it.versions + ("expense:${firstCommand.entityId}" to 2L)) })
        assertEquals(secondValue, DeletionUndo.expense(ownPrefixAck, token).expenses.single())
        val foreignAdvance = deleted.copy(sharedGroups = deleted.sharedGroups.map { it.copy(versions = it.versions + ("expense:${firstCommand.entityId}" to 3L)) })
        rejected { DeletionUndo.expense(foreignAdvance, token) }
    }
}
