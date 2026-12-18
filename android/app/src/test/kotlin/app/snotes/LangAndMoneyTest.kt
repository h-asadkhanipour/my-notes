package app.snotes

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LangAndMoneyTest {

    // ---- first-run decision

    @Test
    fun freshInstallShowsThePicker() {
        assertTrue(Lang.needsPicker(null, hasDirPref = false, vaultFound = false))
    }

    @Test
    fun savedLanguageSkipsThePicker() {
        assertFalse(Lang.needsPicker("fa", hasDirPref = false, vaultFound = false))
        assertFalse(Lang.needsPicker("en", hasDirPref = false, vaultFound = false))
    }

    @Test
    fun existingInstallSkipsThePicker() {
        assertFalse(Lang.needsPicker(null, hasDirPref = true, vaultFound = false))
        assertFalse(Lang.needsPicker(null, hasDirPref = false, vaultFound = true))
    }

    // ---- digits

    @Test
    fun englishDigitsAreUnchanged() {
        assertEquals("1,234.5", Lang.localizeDigits("1,234.5", Lang.EN))
    }

    @Test
    fun persianDigitsAndSeparators() {
        assertEquals("\u06F1\u066C\u06F2\u06F3\u06F4\u066B\u06F5", Lang.localizeDigits("1,234.5", Lang.FA))
        assertEquals("abc \u06F0", Lang.localizeDigits("abc 0", Lang.FA))
    }

    @Test
    fun isolateWrapsTheText() {
        assertEquals("\u2066x\u2069", Lang.isolate("x"))
    }

    // ---- amounts

    @Test
    fun formatAmountEnglish() {
        assertEquals("1,234,567.5", formatAmount(BigDecimal("1234567.5")))
        assertEquals("-1,000", formatAmount(BigDecimal("-1000")))
        assertEquals("0", formatAmount(BigDecimal.ZERO))
    }

    @Test
    fun formatAmountPersian() {
        val expected = "\u06F1\u066C\u06F2\u06F3\u06F4\u066C\u06F5\u06F6\u06F7\u066B\u06F5"
        assertEquals(expected, formatAmount(BigDecimal("1234567.5"), Lang.FA))
    }

    @Test
    fun parseAmountReadsAsciiAndPersianDigits() {
        assertEquals(0, BigDecimal("125000").compareTo(parseAmount("125000")))
        assertEquals(0, BigDecimal("125000").compareTo(parseAmount("125,000")))
        assertEquals(0, BigDecimal("125000").compareTo(parseAmount("\u06F1\u06F2\u06F5\u066C\u06F0\u06F0\u06F0")))
        assertEquals(0, BigDecimal("12.5").compareTo(parseAmount("\u06F1\u06F2\u066B\u06F5")))
    }

    @Test
    fun parseAmountRejectsText() {
        assertNull(parseAmount("abc"))
        assertNull(parseAmount(""))
        assertNull(parseAmount("12x"))
    }

    @Test
    fun parsingWhatWasFormattedGivesTheSameValue() {
        val value = BigDecimal("1234567.5")
        val back = parseAmount(formatAmount(value, Lang.FA))
        assertNotNull(back)
        assertEquals(0, value.compareTo(back))
    }

    // ---- live grouping

    @Test
    fun groupingEnglish() {
        assertEquals("1,234,567", groupAmountInput("1234567"))
        assertEquals("123", groupAmountInput("123"))
        assertEquals("1,234.5", groupAmountInput("1234.5"))
        assertEquals("1,234,567", groupAmountInput("1,234,5 67"))
        assertEquals("-1,000", groupAmountInput("-1000"))
    }

    @Test
    fun groupingPersian() {
        assertEquals("\u06F1\u066C\u06F2\u06F3\u06F4", groupAmountInput("\u06F1\u06F2\u06F3\u06F4"))
    }

    @Test
    fun groupingLeavesTextAlone() {
        assertEquals("12x", groupAmountInput("12x"))
        assertEquals("", groupAmountInput(""))
    }

    @Test
    fun cursorKeepsItsDigitPosition() {
        assertEquals(5, groupedCursor("1234", 4, "1,234"))
        assertEquals(1, groupedCursor("12345", 1, "12,345"))
        assertEquals(0, groupedCursor("12345", 0, "12,345"))
    }

    @Test
    fun normalizeAmountGivesAsciiDigits() {
        assertEquals("1234567", normalizeAmount("1,234,567"))
        assertEquals("1234", normalizeAmount("\u06F1\u066C\u06F2\u06F3\u06F4"))
        assertEquals("abc", normalizeAmount(" abc "))
    }

    // ---- categories and the stored amount line

    @Test
    fun persianMoneyCategoriesAreRecognized() {
        assertTrue(isMoneyCategory("\u0647\u0632\u06CC\u0646\u0647\u200C\u0647\u0627"))
        assertTrue(isMoneyCategory("\u0627\u062C\u0627\u0631\u0647"))
        assertTrue(isMoneyCategory("\u0631\u0633\u06CC\u062F\u0647\u0627"))
        assertTrue(isReceiptCategory("\u0631\u0633\u06CC\u062F\u0647\u0627"))
        assertFalse(isMoneyCategory("cards"))
    }

    @Test
    fun amountLineStaysEnglishInTheVault() {
        val body = joinAmount("125000", "rent for May")
        assertEquals("Amount: 125000\nrent for May", body)
        val split = splitAmount(body)
        assertEquals("125000", split.amount)
        assertEquals("rent for May", split.text)
    }

    @Test
    fun bodyWithoutAmountIsLeftAlone() {
        val split = splitAmount("just a note")
        assertEquals("", split.amount)
        assertEquals("just a note", split.text)
    }
}
