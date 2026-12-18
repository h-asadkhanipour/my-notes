package app.snotes

import java.math.BigDecimal

/** Receipts of payments made for other people. */
private val RECEIPT_CATEGORIES = setOf(
    "receipts",
    "receipt",
    "رسید",
    "رسیدها",
)

/**
 * Notes in these categories carry an amount that the app adds up.
 * The amount is stored as the first line of the note body ("Amount: 125000"),
 * so the vault format does not change.
 */
private val MONEY_CATEGORIES = setOf(
    "expenses",
    "expense",
    "household",
    "household expenses",
    "rent",
    "landlord",
    "payments",
    "landlord payments",
    "هزینه",
    "هزینه ها",
    "هزینه\u200cها",
    "هزینه\u200cهای خانه",
    "اجاره",
) + RECEIPT_CATEGORIES

private const val AMOUNT_PREFIX = "amount:"
private const val SEPARATORS = ",\u066C \u00A0\u200C"
private val NUMBER = Regex("^-?[0-9]+(\\.[0-9]+)?$")

fun isMoneyCategory(category: String): Boolean = category.trim().lowercase() in MONEY_CATEGORIES

fun isReceiptCategory(category: String): Boolean = category.trim().lowercase() in RECEIPT_CATEGORIES

/** A note body split into its amount text (may be empty) and the rest. */
class AmountSplit(val amount: String, val text: String)

fun splitAmount(body: String): AmountSplit {
    val nl = body.indexOf('\n')
    val first = if (nl < 0) body else body.substring(0, nl)
    val trimmed = first.trim()
    if (trimmed.startsWith(AMOUNT_PREFIX, ignoreCase = true)) {
        val rest = if (nl < 0) "" else body.substring(nl + 1)
        return AmountSplit(trimmed.substring(AMOUNT_PREFIX.length).trim(), rest)
    }
    return AmountSplit("", body)
}

fun joinAmount(amount: String, text: String): String =
    if (amount.isBlank()) text else "Amount: ${amount.trim()}\n$text"

private fun asciiDigits(s: String): String {
    val out = StringBuilder(s.length)
    for (c in s) {
        out.append(
            when (c) {
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                '\u066B' -> '.'
                else -> c
            },
        )
    }
    return out.toString()
}

/** Reads "125000", "125,000", "۱۲۵٬۰۰۰" and "12.5". Returns null if it is not a number. */
fun parseAmount(text: String): BigDecimal? {
    val cleaned = asciiDigits(text.trim()).filter { it !in SEPARATORS }
    if (!NUMBER.matches(cleaned)) return null
    return cleaned.toBigDecimalOrNull()
}

/** 1234567.5 becomes "1,234,567.5". With [tag] = "fa" the digits and separators are Persian. */
fun formatAmount(value: BigDecimal, tag: String = Lang.EN): String {
    val plain = value.stripTrailingZeros().toPlainString()
    val negative = plain.startsWith("-")
    val digits = plain.removePrefix("-")
    val dot = digits.indexOf('.')
    val whole = if (dot < 0) digits else digits.substring(0, dot)
    val fraction = if (dot < 0) "" else digits.substring(dot)
    val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
    return Lang.localizeDigits((if (negative) "-" else "") + grouped + fraction, tag)
}

/**
 * Groups the integer part of a typed amount in threes while the user types.
 * English digits get ",", Persian digits get "٬". Digits stay as typed. Text that is
 * not a plain number is returned unchanged, so validation can report it.
 */
fun groupAmountInput(text: String): String {
    val persian = text.any { it in '\u06F0'..'\u06F9' || it in '\u0660'..'\u0669' }
    val sep = if (persian) '\u066C' else ','
    val clean = text.filter { it !in SEPARATORS }
    val negative = clean.startsWith("-")
    val body = clean.removePrefix("-")
    val dot = body.indexOfFirst { it == '.' || it == '\u066B' }
    val whole = if (dot < 0) body else body.substring(0, dot)
    val fraction = if (dot < 0) "" else body.substring(dot)
    if (whole.any { it !in '0'..'9' && it !in '\u06F0'..'\u06F9' && it !in '\u0660'..'\u0669' }) return text
    val grouped = whole.reversed().chunked(3).joinToString(sep.toString()).reversed()
    return (if (negative) "-" else "") + grouped + fraction
}

/** Where the cursor goes in [grouped] so that it stays after the same number of digits as in [original]. */
fun groupedCursor(original: String, cursor: Int, grouped: String): Int {
    val keep = original.substring(0, cursor.coerceIn(0, original.length)).count { it !in SEPARATORS }
    if (keep == 0) return 0
    var seen = 0
    for (i in grouped.indices) {
        if (grouped[i] !in SEPARATORS) seen++
        if (seen == keep) return i + 1
    }
    return grouped.length
}

/** The amount as it is stored: ASCII digits, no separators ("۱٬۲۳۴" becomes "1234"). Text that is not a number is only trimmed. */
fun normalizeAmount(text: String): String = parseAmount(text)?.toPlainString() ?: text.trim()

/** The amounts found for the notes of one category, by note id. */
class AmountInfo(val amounts: Map<String, BigDecimal>)
