package app.kitna

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.kitna.core.*
import app.kitna.data.GroupSplitPreference
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GroupSplitPreferenceRuntimeTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val group = Group("trip", "Trip", listOf("self", "alex"))
    private val book = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group))
    @Before fun clear() { context.getSharedPreferences("group_split_defaults", Context.MODE_PRIVATE).edit().clear().commit() }
    @Test fun defaultsAreIsolatedByAccountAndGroupAndSurviveStorageRecreation() {
        val storage = GroupSplitPreference(context)
        storage.save(book, group, "first-account", mapOf("self" to 1L, "alex" to 3L))
        assertEquals("Shares", GroupSplitPreference(context).read(book, group, "first-account").mode)
        assertEquals("Equal", storage.read(book, group, "second-account").mode)
        assertEquals("Equal", storage.read(book, group, null).mode)
        assertEquals("Equal", storage.read(book, group.copy(id = "other"), "first-account").mode)
        storage.save(book, group, null, mapOf("self" to 2L, "alex" to 1L))
        assertEquals(2L, storage.read(book, group, null).weights["self"])
        assertEquals(1L, storage.read(book, group, "first-account").weights["self"])
    }
    @Test fun changedActiveMembersInvalidateInsteadOfApplyingOldShares() {
        val storage = GroupSplitPreference(context)
        storage.save(book, group, null, mapOf("self" to 1L, "alex" to 3L))
        val changed = group.copy(inactiveMembers = setOf("alex"))
        assertEquals("Equal", storage.read(book.copy(groups = listOf(changed)), changed, null).mode)
        assertEquals("Equal", storage.read(book, group, null).mode)
    }
    @Test fun invalidWeightsAreRejectedAndSavingEqualDoesNotTouchBookRecords() {
        val storage = GroupSplitPreference(context)
        val bill = Expense("bill", group.id, "Dinner", 10000, mapOf("self" to 10000), mapOf("self" to 5000, "alex" to 5000))
        val source = book.copy(expenses = listOf(bill))
        assertThrows(IllegalArgumentException::class.java) { storage.save(source, group, null, mapOf("self" to 1L)) }
        assertThrows(IllegalArgumentException::class.java) { storage.save(source, group, null, mapOf("self" to 0L, "alex" to 0L)) }
        storage.save(source, group, null, mapOf("self" to 1L, "alex" to 3L))
        storage.save(source, group, null, emptyMap())
        assertEquals("Equal", storage.read(source, group, null).mode)
        assertEquals(bill, source.expenses.single())
    }
}
