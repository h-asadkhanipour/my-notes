package app.snotes

import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText

/** First line of a note body that holds a debit card number. */
const val CARD_PREFIX = "Card: "

private const val CARD_DIGITS = 16

/** True for the category that holds debit cards. */
fun isCardCategory(name: String): Boolean = name.trim().lowercase() == "cards"

/** Keeps only digits, as ASCII, at most 16. Persian and Arabic-Indic digits are converted. */
fun cardDigits(input: String): String {
    val sb = StringBuilder()
    for (ch in input) {
        val digit: Char? = when (ch) {
            in '0'..'9' -> ch
            in '\u06F0'..'\u06F9' -> '0' + (ch - '\u06F0')
            in '\u0660'..'\u0669' -> '0' + (ch - '\u0660')
            else -> null
        }
        if (digit != null && sb.length < CARD_DIGITS) sb.append(digit)
    }
    return sb.toString()
}

/** `1234567890123456` becomes `1234 5678 9012 3456`; shorter input is grouped the same way. */
fun formatCard(input: String): String = cardDigits(input).chunked(4).joinToString(" ")

class CardSplit(val card: String, val rest: String)

/** Splits a leading `Card: ...` line from a note body. */
fun splitCard(body: String): CardSplit {
    if (!body.startsWith(CARD_PREFIX)) return CardSplit("", body)
    val nl = body.indexOf('\n')
    val line = if (nl < 0) body else body.substring(0, nl)
    val rest = if (nl < 0) "" else body.substring(nl + 1)
    return CardSplit(formatCard(line.substring(CARD_PREFIX.length)), rest)
}

/** Puts the card line in front of the body; an empty card leaves the body unchanged. */
fun joinCard(card: String, body: String): String {
    val formatted = formatCard(card)
    return if (formatted.isEmpty()) body else CARD_PREFIX + formatted + "\n" + body
}

/** Groups the digits of [field] in fours while the user types; the cursor keeps its digit position. */
fun attachCardFormatting(field: EditText) {
    var busy = false
    field.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

        override fun afterTextChanged(s: Editable?) {
            if (busy || s == null) return
            val text = s.toString()
            val formatted = formatCard(text)
            if (formatted == text) return
            val cursor = field.selectionStart.coerceIn(0, text.length)
            val digitsBefore = cardDigits(text.substring(0, cursor)).length
            busy = true
            try {
                s.replace(0, s.length, formatted)
            } finally {
                busy = false
            }
            var seen = 0
            var pos = 0
            while (pos < formatted.length && seen < digitsBefore) {
                if (formatted[pos] != ' ') seen++
                pos++
            }
            field.setSelection(pos.coerceAtMost(formatted.length))
        }
    })
}
