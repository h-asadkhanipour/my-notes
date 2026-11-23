package app.snotes

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Colors for the light and the dark look. The app follows the phone's day/night setting. */
class Palette(val dark: Boolean) {
    private fun c(light: String, night: String): Int = Color.parseColor(if (dark) night else light)

    val bg = c("#F3F6F4", "#0E1614")
    val surface = c("#FFFFFF", "#17221F")
    val outline = c("#D6DFDB", "#2A3A36")
    val text = c("#16231F", "#E6EEEB")
    val muted = c("#5A6B66", "#9DB0AA")
    val primary = c("#1F6F5C", "#5CC8A9")
    val onPrimary = c("#FFFFFF", "#06231B")
    val danger = c("#B3261E", "#FFB4AB")
    val warnBg = c("#FFF1D6", "#3A2D10")
    val warnText = c("#6B4200", "#FFD58A")

    private val accents = listOf(
        c("#1F6F5C", "#5CC8A9"),
        c("#2F5DA8", "#8AB4F8"),
        c("#8E4A9E", "#D7A8E6"),
        c("#B25E09", "#F2B26B"),
        c("#B3264E", "#F28DA9"),
        c("#4F6B1D", "#B5D27A"),
    )

    /** The same category always gets the same color. */
    fun accentFor(category: String): Int =
        accents[(category.lowercase().hashCode() and 0x7fffffff) % accents.size]

    companion object {
        fun of(context: Context): Palette {
            val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return Palette(mode == Configuration.UI_MODE_NIGHT_YES)
        }
    }

}
