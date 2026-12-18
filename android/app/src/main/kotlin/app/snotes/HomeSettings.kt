package app.snotes

/** Reserved category of the one encrypted note that keeps the home screen settings. */
const val SETTINGS_CATEGORY = "app settings"

/** Category of notes made with the plus button on the home screen. */
const val FAST_CATEGORY = "Fast notes"

fun isSettingsCategory(category: String): Boolean = category.trim().lowercase() == SETTINGS_CATEGORY

private const val KEY_PIN = "pin"
private const val KEY_CATEGORY = "category"
private const val HEADER = "Home: 1"

/**
 * Pinned tiles and the categories that keep a tile while they have no notes.
 * Stored as the body of the reserved note:
 *
 *     Home: 1
 *     Pin: cards
 *     Category: todo
 */
data class HomeSettings(
    val pins: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
) {
    fun isPinned(category: String): Boolean = pins.any { it.equals(category.trim(), ignoreCase = true) }

    fun pinIndex(category: String): Int = pins.indexOfFirst { it.equals(category.trim(), ignoreCase = true) }

    fun withPin(category: String, pinned: Boolean): HomeSettings {
        val key = category.trim()
        if (key.isEmpty()) return this
        val rest = pins.filterNot { it.equals(key, ignoreCase = true) }
        return copy(pins = if (pinned) rest + key else rest)
    }

    fun withCategory(category: String): HomeSettings {
        val key = category.trim()
        if (key.isEmpty() || isSettingsCategory(key)) return this
        if (categories.any { it.equals(key, ignoreCase = true) }) return this
        return copy(categories = categories + key)
    }

    fun withoutCategory(category: String): HomeSettings =
        copy(categories = categories.filterNot { it.equals(category.trim(), ignoreCase = true) })

    fun toBody(): String {
        val sb = StringBuilder(HEADER)
        for (p in pins) sb.append("\nPin: ").append(p.replace('\n', ' ').trim())
        for (c in categories) sb.append("\nCategory: ").append(c.replace('\n', ' ').trim())
        return sb.toString()
    }

    companion object {
        /** Unknown or broken lines are ignored, so an older or newer app never fails on them. */
        fun parse(body: String): HomeSettings {
            var settings = HomeSettings()
            for (line in body.lines()) {
                val colon = line.indexOf(':')
                if (colon < 0) continue
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                if (value.isEmpty()) continue
                settings = when (key) {
                    KEY_PIN -> settings.withPin(value, true)
                    KEY_CATEGORY -> settings.withCategory(value)
                    else -> settings
                }
            }
            return settings
        }
    }
}
