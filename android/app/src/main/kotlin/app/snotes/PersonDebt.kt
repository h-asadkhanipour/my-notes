package app.snotes

import java.math.BigDecimal
import java.time.LocalDate

/** Each person account is an encrypted note in this reserved category. */
const val PEOPLE_CATEGORY = "people debts"

fun isPeopleCategory(category: String): Boolean = category.trim().lowercase() == PEOPLE_CATEGORY

private const val KEY_WAY = "way"
private const val KEY_ENTRY = "entry"
private const val KIND_DEBT = "debt"
private const val KIND_PAY = "pay"

/** OWE: I owe the person. OWED: the person owes me. */
enum class Way(val key: String) {
    OWE("owe"),
    OWED("owed");

    companion object {
        fun fromKey(key: String): Way? = values().firstOrNull { it.key == key }
    }
}

/** A debt entry raises the balance, a payment lowers it. */
data class PersonEntry(
    val date: LocalDate,
    val isDebt: Boolean,
    val amount: BigDecimal,
    val note: String,
)

/**
 * The account of one person. The name is the note title. The body looks like this:
 *
 *     Way: owe
 *     Entry: 2026-12-17|debt|500000|text
 *     Entry: 2026-12-20|pay|200000|text
 */
data class PersonDebt(val name: String, val way: Way, val entries: List<PersonEntry>) {

    fun balance(): BigDecimal {
        var total = BigDecimal.ZERO
        for (e in entries) total = if (e.isDebt) total.add(e.amount) else total.subtract(e.amount)
        return total
    }

    fun isSettled(): Boolean = entries.isNotEmpty() && balance().signum() <= 0

    fun withEntry(entry: PersonEntry): PersonDebt = copy(entries = entries + entry)

    fun toBody(): String {
        val sb = StringBuilder("Way: ").append(way.key)
        for (e in entries) {
            val note = e.note.replace('\n', ' ').replace('\r', ' ').trim()
            sb.append("\nEntry: ").append(e.date.toString())
                .append('|').append(if (e.isDebt) KIND_DEBT else KIND_PAY)
                .append('|').append(e.amount.toPlainString())
                .append('|').append(note)
        }
        return sb.toString()
    }

    companion object {
        /** Returns null if the body is not a readable account. */
        fun parse(name: String, body: String): PersonDebt? {
            var way: Way? = null
            val entries = ArrayList<PersonEntry>()
            for (line in body.lines()) {
                if (line.isBlank()) continue
                val colon = line.indexOf(':')
                if (colon < 0) return null
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                when (key) {
                    KEY_WAY -> {
                        if (way != null) return null
                        way = Way.fromKey(value.lowercase()) ?: return null
                    }
                    KEY_ENTRY -> {
                        val parts = value.split("|", limit = 4)
                        if (parts.size < 3) return null
                        val date = try {
                            LocalDate.parse(parts[0].trim())
                        } catch (e: Exception) {
                            return null
                        }
                        val isDebt = when (parts[1].trim()) {
                            KIND_DEBT -> true
                            KIND_PAY -> false
                            else -> return null
                        }
                        val amount = parseAmount(parts[2]) ?: return null
                        if (amount.signum() <= 0) return null
                        entries.add(PersonEntry(date, isDebt, amount, parts.getOrElse(3) { "" }.trim()))
                    }
                    else -> return null
                }
            }
            return PersonDebt(name, way ?: return null, entries)
        }
    }
}

/**
 * Adds one entry to the account of [name] and [way], or creates the account.
 * Reads and writes the vault, so call it off the UI thread.
 */
fun recordPersonEntry(name: String, way: Way, isDebt: Boolean, amount: BigDecimal, note: String) {
    val entry = PersonEntry(LocalDate.now(), isDebt, amount, note)
    val rows = NativeVault.list().filter {
        isPeopleCategory(it.category) && it.title.trim().equals(name, ignoreCase = true)
    }
    for (r in rows) {
        val versions = NativeVault.show(r.id)
        if (versions.size != 1 || versions[0].deleted) continue
        val account = PersonDebt.parse(r.title, versions[0].body) ?: continue
        if (account.way != way) continue
        NativeVault.edit(r.id, PEOPLE_CATEGORY, r.title, account.withEntry(entry).toBody())
        return
    }
    NativeVault.add(PEOPLE_CATEGORY, name, PersonDebt(name, way, listOf(entry)).toBody())
}
