package app.kitna

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.core.*
import app.kitna.data.GroupSplitPreference
import app.kitna.ui.ExpenseEditor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ExpenseDefaultSplitRuntimeTest {
    @get:Rule(order = 0) val clean = CleanLocalBookRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val group = Group("default-trip", "Default trip", listOf("self", "alex"))
    private val book = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group))
    private fun model(source: Book = book): KitnaViewModel {
        compose.activity.getSharedPreferences("group_split_defaults", Context.MODE_PRIVATE).edit().clear().commit()
        val vm = KitnaViewModel(compose.activity.application as Application)
        compose.waitUntil(10000) { vm.book.value != null }
        runBlocking { vm.store.replace(source) }
        GroupSplitPreference(compose.activity).save(source, group, null, mapOf("self" to 1L, "alex" to 3L))
        return vm
    }
    @Test fun newBillUsesPersonalWeightsAndSelectingGroupAfterStartingAppliesThem() {
        val vm = model()
        compose.setContent { MaterialTheme { ExpenseEditor(book, null, null, vm) {} } }
        compose.onNodeWithText("Choose group").performClick()
        compose.onNodeWithText(group.name).performClick()
        compose.onNodeWithText("Description").performTextInput("Dinner")
        compose.onNodeWithText("Total amount").performTextInput("100")
        compose.onNodeWithContentDescription("Save expense").performClick()
        compose.waitUntil(10000) { vm.book.value!!.expenses.size == 1 }
        val saved = vm.book.value!!.expenses.single()
        assertEquals("Shares", saved.splitMode)
        assertEquals(mapOf("self" to 2500L, "alex" to 7500L), saved.shares)
        assertEquals(mapOf("self" to 1L, "alex" to 3L), saved.splitWeights)
    }
    @Test fun editingAndDuplicatingKeepTheirOriginalAllocationDespiteANewDefault() {
        val old = Expense("old", group.id, "Original", 10000, mapOf("self" to 10000), mapOf("self" to 5000, "alex" to 5000), splitMode = "Equal", splitWeights = mapOf("self" to 1L, "alex" to 1L))
        val source = book.copy(expenses = listOf(old))
        val vm = model(source)
        compose.setContent { MaterialTheme { ExpenseEditor(source, old, group.id, vm, duplicate = true) {} } }
        compose.onNodeWithContentDescription("Save expense").performClick()
        compose.waitUntil(10000) { vm.book.value!!.expenses.size == 2 }
        assertEquals(old, vm.book.value!!.expenses.single { it.id == old.id })
        val duplicate = vm.book.value!!.expenses.single { it.id != old.id }
        assertEquals(old.shares, duplicate.shares)
        assertEquals("Equal", duplicate.splitMode)
    }
    @Test fun aNewDefaultDoesNotOverwriteAnOpenEditorsSavedDraft() {
        val vm = model()
        compose.setContent { MaterialTheme { ExpenseEditor(book, null, group.id, vm) {} } }
        compose.onNodeWithText("Description").performTextInput("Draft dinner")
        compose.onNodeWithText("Total amount").performTextInput("100")
        GroupSplitPreference(compose.activity).save(book, group, null, emptyMap())
        compose.onNodeWithContentDescription("Save expense").performClick()
        compose.waitUntil(10000) { vm.book.value!!.expenses.size == 1 }
        assertEquals(mapOf("self" to 2500L, "alex" to 7500L), vm.book.value!!.expenses.single().shares)
    }
}
