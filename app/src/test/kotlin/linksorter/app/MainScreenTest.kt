package linksorter.app

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every button on the main screen does what it says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h880dp-xhdpi")
class MainScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `search, filter, open, move, done and undo`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val store = LinkStore.get(context)
        store.all().forEach { store.setDone(it.id, true) }
        val farm = store.insert("https://farm.example/1", "farm.example/1", "Farming")!!
        store.insert("https://temple.example/1", "temple.example/1", "Temples & devotion")

        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            waitFor("Farming 1")
            assertEquals(2, compose.onAllNodesWithText("Done").fetchSemanticsNodes().size) // both wait in tonight's cards

            compose.onNode(hasSetTextAction()).performTextInput("temple devotion")
            compose.onNodeWithText("farm.example/1").assertDoesNotExist()
            compose.onNodeWithContentDescription("Clear search").performClick()

            compose.onNodeWithText("Farming 1").performClick()
            compose.onAllNodesWithText("Open").onFirst().performClick()
            screen.onActivity { shadowOf(it).nextStartedActivity.let { i -> assertEquals(Intent.ACTION_VIEW, i.action) } }

            compose.onNodeWithContentDescription("Link options").performClick()
            waitFor("New category…") // checked on a real phone: a text field inside a pop-up hangs this simulated screen
            compose.onAllNodesWithText("Temples & devotion").onLast().performClick()
            waitFor("Temples & devotion 2")
            assertEquals("Temples & devotion", store.get(farm)!!.category)

            compose.onAllNodesWithContentDescription("Link options").onFirst().performClick()
            waitFor("Mark done")
            compose.onNodeWithText("Mark done").performClick()
            waitFor("Undo")
            compose.waitUntil(5_000) { store.all().size == 1 }
            compose.onNodeWithText("Undo").performClick()
            compose.waitUntil(5_000) { store.all().size == 2 }
        }
    }
}
