package app.kitna

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.kitna.core.*
import app.kitna.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class TotalsAndAppearanceRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun appearanceHasThreeFullRowChoicesAndBackReturnsToSettings() {
        var backed = false
        var selected = "Light"
        compose.setContent {
            var theme by remember { mutableStateOf("Light") }
            MangaTheme(theme == "Dark") { Surface(Modifier.fillMaxSize()) {
                SettingsScreen(theme, { theme = it; selected = it }, {}, {}, {}, {}, {}, { backed = true })
            } }
        }
        compose.onNodeWithText("Theme: Light").performClick()
        compose.onNodeWithText("Choose how Kitna looks").assertIsDisplayed()
        compose.onNodeWithText("Light").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Dark").performClick().assertIsSelected(); assertEquals("Dark", selected)
        compose.onNodeWithText("System").performClick().assertIsSelected(); assertEquals("System", selected)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Theme: System").assertIsDisplayed(); assertFalse(backed)
        compose.onNodeWithContentDescription("Back").performClick(); assertTrue(backed)
    }
    @Test fun periodChangesRefreshGroupSpendingAndPersonalPercentage() {
        val today = LocalDate.now()
        val group = Group("trip", "Weekend trip", listOf("self", "alex"))
        val source = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group), expenses = listOf(
            Expense("current", group.id, "Dinner", 10000, mapOf("self" to 10000), mapOf("self" to 2500, "alex" to 7500), date = today.toString()),
            Expense("older", group.id, "Taxi", 30000, mapOf("alex" to 30000), mapOf("self" to 15000, "alex" to 15000), date = today.minusMonths(1).withDayOfMonth(1).toString())
        ))
        compose.setContent { MangaTheme(false) { GroupTotalsScreen(source, group) {} } }
        compose.onNodeWithText("43.8% of group spending").assertIsDisplayed()
        compose.onNodeWithText("Period: All time").performClick()
        compose.onNodeWithText("This month").performClick()
        compose.onNodeWithText("25% of group spending").assertIsDisplayed()
        compose.onNodeWithText("1 expense").assertIsDisplayed()
    }
}
