package app.snotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSettingsTest {

    @Test
    fun bodyRoundTrips() {
        val s = HomeSettings(listOf("cards", "bank debts"), listOf("todo", "rent"))
        assertEquals(s, HomeSettings.parse(s.toBody()))
    }

    @Test
    fun parseIgnoresUnknownAndBrokenLines() {
        val s = HomeSettings.parse("Home: 1\nnonsense\nFuture: x\nPin: \nPin: cards\n\nCategory: todo")
        assertEquals(listOf("cards"), s.pins)
        assertEquals(listOf("todo"), s.categories)
    }

    @Test
    fun pinAndUnpinIgnoreCase() {
        val pinned = HomeSettings().withPin("Cards", true)
        assertTrue(pinned.isPinned("cards"))
        assertFalse(pinned.withPin("CARDS", false).isPinned("cards"))
    }

    @Test
    fun pinningAgainMovesToTheEnd() {
        val s = HomeSettings().withPin("a", true).withPin("b", true).withPin("a", true)
        assertEquals(listOf("b", "a"), s.pins)
    }

    @Test
    fun categoriesAreUniqueAndNeverTheSettingsCategory() {
        val s = HomeSettings().withCategory("todo").withCategory("TODO").withCategory(" ")
            .withCategory(SETTINGS_CATEGORY)
        assertEquals(listOf("todo"), s.categories)
        assertTrue(s.withoutCategory("Todo").categories.isEmpty())
    }
}
