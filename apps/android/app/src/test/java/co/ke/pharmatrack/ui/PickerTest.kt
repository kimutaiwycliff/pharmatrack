package co.ke.pharmatrack.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import co.ke.pharmatrack.data.stock.Category
import co.ke.pharmatrack.designsystem.PharmaTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PickerTest {
    @get:Rule val compose = createComposeRule()

    private val cats = listOf(
        Category("c2", "Vitamins & Supplements", null),
        Category("s1", "Ulcer & reflux (PPIs)", "c1"),
        Category("c1", "Stomach & Digestion", null),
        Category("s2", "Vitamin C, Zinc & immunity", "c2"),
        Category("orphan", "Lost child", "gone"),
    )

    @Test fun categoriesAreGroupedUnderTheirParent() {
        val o = categoryOptions(cats)
        assertEquals(listOf(null, "orphan", "c1", "s1", "c2", "s2"), o.map { it.id })
        assertEquals("Stomach & Digestion › Ulcer & reflux (PPIs)", o.first { it.id == "s1" }.path)
        assertEquals(true, o.first { it.id == "s2" }.indent)
    }

    @Test fun searchAndPickASubcategory() {
        var picked: String? = "c2"
        compose.setContent {
            PharmaTrackTheme {
                var sel by remember { mutableStateOf<String?>("c2") }
                PickerField("Category", categoryOptions(cats), sel, { sel = it; picked = it }, searchAt = 3)
            }
        }
        compose.onNodeWithContentDescription("Category: Vitamins & Supplements").performClick()
        compose.onNodeWithText("Search").performTextInput("ulcer")
        compose.onNodeWithText("Stomach & Digestion › Ulcer & reflux (PPIs)").performClick()
        compose.waitForIdle()
        assertEquals("s1", picked)
        compose.onNodeWithContentDescription("Category: Stomach & Digestion › Ulcer & reflux (PPIs)").assertIsDisplayed()
    }
}
