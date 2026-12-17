package app.snotes

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

object Lang {
    const val EN = "en"
    const val FA = "fa"
    private const val PREFS = "snotes"
    private const val KEY = "lang"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun code(context: Context): String =
        if (prefs(context).getString(KEY, EN) == FA) FA else EN

    fun isPersian(context: Context): Boolean = code(context) == FA

    fun set(context: Context, code: String) {
        prefs(context).edit().putString(KEY, if (code == FA) FA else EN).apply()
    }

    fun calendar(context: Context): CalKind =
        if (isPersian(context)) CalKind.JALALI else CalKind.GREGORIAN

    fun wrap(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(code(base)))
        return base.createConfigurationContext(config)
    }

    fun digits(context: Context, text: String): String {
        if (!isPersian(context)) return text
        return buildString {
            for (c in text) append(if (c in '0'..'9') '۰' + (c - '0') else c)
        }
    }

    fun number(context: Context, value: Int): String = digits(context, value.toString())
}
