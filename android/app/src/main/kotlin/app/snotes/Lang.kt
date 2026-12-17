package app.snotes

import android.content.Context
import android.content.res.Configuration
import java.io.File
import java.util.Locale

/**
 * The app language. It is saved in the plain "snotes" preferences, outside the vault,
 * because it must be known before any vault or passphrase exists. It is not secret.
 */
object Lang {
    const val EN = "en"
    const val FA = "fa"
    val SUPPORTED = listOf(EN, FA)

    private const val PREFS = "snotes"
    private const val KEY = "lang"
    private const val DIR_KEY = "dir"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The saved language tag, or null when the user has not chosen one yet. */
    fun saved(context: Context): String? =
        prefs(context).getString(KEY, null)?.takeIf { it in SUPPORTED }

    fun current(context: Context): String = saved(context) ?: EN

    fun save(context: Context, tag: String) {
        if (tag in SUPPORTED) prefs(context).edit().putString(KEY, tag).apply()
    }

    fun isRtl(tag: String): Boolean = tag == FA

    /** Each language is shown in its own name. */
    fun nativeName(tag: String): String = if (tag == FA) "\u0641\u0627\u0631\u0633\u06CC" else "English"

    /**
     * The first-run picker is shown only on a fresh install: no saved language, no saved
     * vault folder and no vault file in the default folder. Existing installs keep English.
     */
    fun needsPicker(savedTag: String?, hasDirPref: Boolean, vaultFound: Boolean): Boolean =
        savedTag == null && !hasDirPref && !vaultFound

    fun needsPicker(context: Context): Boolean {
        val vaultFound = File(context.filesDir, "vault").listFiles()
            ?.any { it.name.startsWith("vault-") && it.name.endsWith(".log") } == true
        return needsPicker(saved(context), prefs(context).contains(DIR_KEY), vaultFound)
    }

    /** For attachBaseContext: a context whose resources and layout direction follow the saved language. */
    fun wrap(base: Context): Context {
        val locale = Locale.forLanguageTag(current(base))
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** Persian digits and separators for display. Stored data and parsing are not touched. */
    fun localizeDigits(text: String, tag: String): String {
        if (tag != FA) return text
        val out = StringBuilder(text.length)
        for (c in text) {
            out.append(
                when (c) {
                    in '0'..'9' -> '\u06F0' + (c - '0')
                    ',' -> '\u066C'
                    '.' -> '\u066B'
                    else -> c
                },
            )
        }
        return out.toString()
    }

    /** Keeps ids, paths and numbers in the middle of a Persian sentence from reordering. */
    fun isolate(text: String): String = "\u2066$text\u2069"
}
