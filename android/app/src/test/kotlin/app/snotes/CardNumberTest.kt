package app.snotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardNumberTest {

    @Test
    fun digitsAreAsciiAndLimitedToSixteen() {
        assertEquals("1234567890123456", cardDigits("1234 5678 9012 3456 78"))
        assertEquals("0123456789", cardDigits("\u06F0\u06F1\u06F2\u06F3\u06F4\u06F5\u06F6\u06F7\u06F8\u06F9"))
        assertEquals("0123456789", cardDigits("\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669"))
        assertEquals("12", cardDigits("a-1 b2"))
    }

    @Test
    fun formatGroupsInFours() {
        assertEquals("1234 5678 9012 3456", formatCard("1234567890123456"))
        assertEquals("1234 56", formatCard("123456"))
        assertEquals("", formatCard(""))
    }

    @Test
    fun splitReadsTheLeadingCardLine() {
        val s = splitCard("Card: 1234 5678 9012 3456\nhello")
        assertEquals("1234 5678 9012 3456", s.card)
        assertEquals("hello", s.rest)
    }

    @Test
    fun splitWithoutCardLeavesBodyUnchanged() {
        val s = splitCard("hello\nworld")
        assertEquals("", s.card)
        assertEquals("hello\nworld", s.rest)
    }

    @Test
    fun joinRoundTrips() {
        val body = joinCard("1234567890123456", "note")
        assertEquals("Card: 1234 5678 9012 3456\nnote", body)
        val s = splitCard(body)
        assertEquals("1234 5678 9012 3456", s.card)
        assertEquals("note", s.rest)
    }

    @Test
    fun emptyCardLeavesBodyUnchanged() {
        assertEquals("note", joinCard("", "note"))
        assertEquals("note", joinCard("abc", "note"))
    }

    @Test
    fun cardCategoryIsRecognised() {
        assertTrue(isCardCategory("cards"))
        assertTrue(isCardCategory("  Cards "))
        assertFalse(isCardCategory("receipts"))
    }
}
