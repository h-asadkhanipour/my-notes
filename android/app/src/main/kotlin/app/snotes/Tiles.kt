package app.snotes

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/** A small picture for the usual categories. Any other category gets a folder. */
fun categoryIcon(category: String): String = when (category.trim().lowercase()) {
    "drafts" -> "📝"
    DEBT_CATEGORY -> "🏦"
    "cards", "card", "credit cards", "credit card" -> "💳"
    "receipts", "receipt", "رسید", "رسیدها" -> "🧾"
    "expenses", "expense", "household", "household expenses" -> "💰"
    "rent", "landlord", "payments", "landlord payments", "اجاره" -> "🏠"
    "todo", "to-do", "todos", "tasks" -> "✅"
    else -> "📁"
}

/** One tile of the home screen: a category with its icon, name and note count. */
fun Ui.tile(category: String, count: Int, conflicts: Int, onClick: () -> Unit): LinearLayout {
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
    if (conflicts > 0) {
        val conflict = tile.context.getString(R.string.conflict_badge)
        top.addView(badge(conflict, p.danger, p.danger), lp(width = WRAP))
    }
    tile.addView(top, lp())

    tile.addView(View(tile.context), lp(height = 0, weight = 1f))
    val shown = when {
        category.isEmpty() -> tile.context.getString(R.string.uncategorized)
        category.equals("Drafts", ignoreCase = true) -> tile.context.getString(R.string.drafts)
        else -> category
    }
    val name = label(shown, 17f, bold = true)
    name.maxLines = 2
    tile.addView(name, lp())
    val notesText = tile.context.resources.getQuantityString(
        R.plurals.note_count,
        count,
        Lang.number(tile.context, count),
    )
    tile.addView(label(notesText, 13f, p.muted), lp(top = 2))

    ripple(tile, 20)
    tile.setOnClickListener { onClick() }
    return tile
}
