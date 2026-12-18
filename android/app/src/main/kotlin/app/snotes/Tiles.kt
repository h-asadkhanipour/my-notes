package app.snotes

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.util.Locale

/** A small picture for the usual categories. Any other category gets a folder. */
fun categoryIcon(category: String): String = when (category.trim().lowercase(Locale.ROOT)) {
    "drafts" -> "📝"
    "fast notes" -> "⚡"
    "bank debts" -> "🏦"
    "people debts" -> "👥"
    "cards", "card", "credit cards", "credit card", "کارت", "کارت\u200cها", "کارتها" -> "💳"
    "receipts", "receipt", "رسید", "رسیدها" -> "🧾"
    "expenses", "expense", "household", "household expenses", "هزینه", "هزینه\u200cها", "هزینهها" -> "💰"
    "rent", "landlord", "payments", "landlord payments", "اجاره" -> "🏠"
    "todo", "to-do", "todos", "tasks", "کار", "کارها", "لیست کارها" -> "✅"
    else -> "📁"
}

/** One tile of the home screen: a category with its icon, name and note count. */
fun Ui.tile(
    category: String,
    count: Int,
    conflicts: Int,
    displayName: String? = null,
    pinned: Boolean = false,
    onClick: () -> Unit,
): LinearLayout {
    val accent = p.accentFor(category)
    val tile = column()
    tile.background = shape(tint(accent, if (p.dark) 70 else 44), 20, tint(accent, 130))
    tile.setPadding(dp(14), dp(14), dp(14), dp(14))

    val top = row()
    val icon = label(categoryIcon(category), 22f)
    icon.gravity = Gravity.CENTER
    icon.background = shape(tint(accent, 80), 14)
    top.addView(icon, lp(width = dp(44), height = dp(44)))
    top.addView(View(tile.context), lp(width = 0, height = 1, weight = 1f))
    if (pinned) {
        top.addView(label("📌", 16f), lp(width = WRAP, end = 6))
    }
    if (conflicts > 0) {
        top.addView(
            badge(tile.context.getString(R.string.conflict), p.danger, p.danger, userText = false),
            lp(width = WRAP),
        )
    }
    tile.addView(top, lp())

    tile.addView(View(tile.context), lp(height = 0, weight = 1f))
    // The icon and accent always use the stored category; only the shown name may differ.
    val shownName = displayName ?: category.ifEmpty { tile.context.getString(R.string.uncategorized) }
    val name = label(shownName, 17f, bold = true, userText = displayName == null && category.isNotEmpty())
    name.maxLines = 2
    tile.addView(name, lp())
    val countText = tile.context.resources.getQuantityString(
        R.plurals.notes_count,
        count,
        Lang.localizeDigits(count.toString(), Lang.current(tile.context)),
    )
    tile.addView(label(countText, 13f, p.muted, userText = false), lp(top = 2))

    ripple(tile, 20)
    tile.setOnClickListener { onClick() }
    return tile
}
