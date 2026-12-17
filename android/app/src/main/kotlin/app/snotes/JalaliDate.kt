package app.snotes

import java.time.LocalDate
import java.time.YearMonth

enum class CalKind(val key: String) {
    JALALI("jalali"),
    GREGORIAN("gregorian");

    companion object {
        fun fromKey(key: String): CalKind? = values().firstOrNull { it.key == key }
    }
}

data class CalDate(val year: Int, val month: Int, val day: Int) : Comparable<CalDate> {
    override fun compareTo(other: CalDate): Int =
        compareValuesBy(this, other, { it.year }, { it.month }, { it.day })
}

object JalaliDate {
    private const val ANCHOR_YEAR = 1405
    private val anchorDay = LocalDate.of(2026, 3, 21).toEpochDay()
    private val acceptedYears = 1380..1450
    private val leapRemainders = setOf(1, 5, 9, 13, 17, 22, 26, 30)
    private val pattern = Regex("([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})")

    fun isLeap(year: Int): Boolean = Math.floorMod(year, 33) in leapRemainders

    private fun yearLength(year: Int): Int = if (isLeap(year)) 366 else 365

    fun monthLength(year: Int, month: Int, kind: CalKind): Int = when {
        kind == CalKind.GREGORIAN -> YearMonth.of(year, month).lengthOfMonth()
        month <= 6 -> 31
        month <= 11 -> 30
        isLeap(year) -> 30
        else -> 29
    }

    fun toLocal(date: CalDate, kind: CalKind): LocalDate {
        if (kind == CalKind.GREGORIAN) return LocalDate.of(date.year, date.month, date.day)
        var start = anchorDay
        var year = ANCHOR_YEAR
        while (year < date.year) {
            start += yearLength(year)
            year++
        }
        while (year > date.year) {
            year--
            start -= yearLength(year)
        }
        val before = (1 until date.month).sumOf { monthLength(date.year, it, kind) }
        return LocalDate.ofEpochDay(start + before + date.day - 1)
    }

    fun fromLocal(date: LocalDate, kind: CalKind): CalDate {
        if (kind == CalKind.GREGORIAN) {
            return CalDate(date.year, date.monthValue, date.dayOfMonth)
        }
        val target = date.toEpochDay()
        var start = anchorDay
        var year = ANCHOR_YEAR
        while (target < start) {
            year--
            start -= yearLength(year)
        }
        while (target >= start + yearLength(year)) {
            start += yearLength(year)
            year++
        }
        val index = (target - start).toInt()
        return if (index < 186) {
            CalDate(year, index / 31 + 1, index % 31 + 1)
        } else {
            val rest = index - 186
            CalDate(year, rest / 30 + 7, rest % 30 + 1)
        }
    }

    fun convert(date: CalDate, from: CalKind, to: CalKind): CalDate =
        if (from == to) date else fromLocal(toLocal(date, from), to)

    fun addMonths(first: CalDate, n: Int, kind: CalKind): CalDate {
        val total = first.year * 12 + (first.month - 1) + n
        val year = Math.floorDiv(total, 12)
        val month = Math.floorMod(total, 12) + 1
        return CalDate(year, month, minOf(first.day, monthLength(year, month, kind)))
    }

    fun today(kind: CalKind): CalDate = fromLocal(LocalDate.now(), kind)

    fun asciiDigits(text: String): String = buildString {
        for (c in text) {
            append(
                when (c) {
                    in '۰'..'۹' -> '0' + (c - '۰')
                    in '٠'..'٩' -> '0' + (c - '٠')
                    else -> c
                },
            )
        }
    }

    fun parse(text: String, kind: CalKind): CalDate? {
        val match = pattern.matchEntire(asciiDigits(text.trim())) ?: return null
        val (year, month, day) = match.destructured.toList().map { it.toInt() }
        return validDate(year, month, day, kind)
    }

    fun validDate(year: Int, month: Int, day: Int, kind: CalKind): CalDate? {
        if (year !in 1..9999 || month !in 1..12) return null
        if (day < 1 || day > monthLength(year, month, kind)) return null
        val date = CalDate(year, month, day)
        val jalaliYear = convert(date, kind, CalKind.JALALI).year
        return if (jalaliYear in acceptedYears) date else null
    }

    fun format(date: CalDate): String =
        "%04d-%02d-%02d".format(java.util.Locale.US, date.year, date.month, date.day)

    /** The date as shown on screen and in exports: yyyy/mm/dd. Storage keeps yyyy-mm-dd. */
    fun display(date: CalDate): String =
        "%04d/%02d/%02d".format(java.util.Locale.US, date.year, date.month, date.day)
}
