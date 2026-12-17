package app.snotes

import java.math.BigDecimal
import java.time.LocalDate

const val DEBT_CATEGORY = "bank debts"

private const val KEY_CALENDAR = "calendar"
private const val KEY_FIRST_DUE = "first due"
private const val KEY_COUNT = "count"
private const val KEY_PAID = "paid"
private const val MAX_COUNT = 600

data class BankDebt(
    val name: String,
    val monthly: BigDecimal,
    val calendar: CalKind,
    val firstDue: CalDate,
    val count: Int,
    val paid: Set<Int>,
) {
    /** Due date of month [k] (1-based), in the calendar the debt was entered in. */
    fun dueDate(k: Int): CalDate = JalaliDate.addMonths(firstDue, k - 1, calendar)

    fun dueLocal(k: Int): LocalDate = JalaliDate.toLocal(dueDate(k), calendar)

    fun unpaidMonths(): List<Int> = (1..count).filter { it !in paid }

    fun nextUnpaid(): Int? = unpaidMonths().firstOrNull()

    fun isFinished(): Boolean = nextUnpaid() == null

    fun isOverdue(k: Int, today: LocalDate): Boolean = k !in paid && dueLocal(k).isBefore(today)

    /** Unpaid months due by the end of the current month of the [view] calendar. */
    fun dueByMonthEnd(view: CalKind, today: LocalDate): List<Int> {
        val now = JalaliDate.fromLocal(today, view)
        val lastDay = JalaliDate.monthLength(now.year, now.month, view)
        val end = JalaliDate.toLocal(CalDate(now.year, now.month, lastDay), view)
        return unpaidMonths().filter { !dueLocal(it).isAfter(end) }
    }

    fun amountLeft(): BigDecimal = monthly.multiply(unpaidMonths().size.toBigDecimal())

    fun withPaid(k: Int, isPaid: Boolean): BankDebt {
        if (k !in 1..count) return this
        return copy(paid = if (isPaid) paid + k else paid - k)
    }

    /** The note body. The name is stored as the note title. */
    fun toBody(): String = joinAmount(
        monthly.toPlainString(),
        "Calendar: ${calendar.key}\n" +
            "First due: ${JalaliDate.format(firstDue)}\n" +
            "Count: $count\n" +
            "Paid: ${paid.sorted().joinToString(",")}",
    )

    companion object {
        /** Returns null if the body is not a readable debt. */
        fun parse(name: String, body: String): BankDebt? {
            val split = splitAmount(body)
            val monthly = parseAmount(split.amount) ?: return null
            if (monthly.signum() <= 0) return null

            val known = setOf(KEY_CALENDAR, KEY_FIRST_DUE, KEY_COUNT, KEY_PAID)
            val values = mutableMapOf<String, String>()
            for (line in split.text.lines()) {
                if (line.isBlank()) continue
                val colon = line.indexOf(':')
                if (colon < 0) return null
                val key = line.substring(0, colon).trim().lowercase()
                if (key !in known || key in values) return null
                values[key] = line.substring(colon + 1).trim()
            }

            val calendar = CalKind.fromKey(values[KEY_CALENDAR]?.lowercase() ?: return null)
                ?: return null
            val firstDue = JalaliDate.parse(values[KEY_FIRST_DUE] ?: return null, calendar)
                ?: return null
            val count = JalaliDate.asciiDigits(values[KEY_COUNT] ?: return null).toIntOrNull()
                ?: return null
            if (count !in 1..MAX_COUNT) return null

            val paid = mutableSetOf<Int>()
            for (part in values[KEY_PAID].orEmpty().split(',', '،')) {
                if (part.isBlank()) continue
                val k = JalaliDate.asciiDigits(part.trim()).toIntOrNull() ?: return null
                if (k in 1..count) paid.add(k)
            }
            return BankDebt(name, monthly, calendar, firstDue, count, paid)
        }
    }
}

/** The sums shown on top of the list. */
data class DebtTotals(
    val dueThisMonth: BigDecimal,
    val left: BigDecimal,
    val remainingCount: Int,
)

fun debtTotals(debts: List<BankDebt>, view: CalKind, today: LocalDate): DebtTotals {
    var due = BigDecimal.ZERO
    var left = BigDecimal.ZERO
    var remaining = 0
    for (debt in debts) {
        val months = debt.dueByMonthEnd(view, today).size
        if (months > 0) remaining++
        due = due.add(debt.monthly.multiply(months.toBigDecimal()))
        left = left.add(debt.amountLeft())
    }
    return DebtTotals(due, left, remaining)
}
