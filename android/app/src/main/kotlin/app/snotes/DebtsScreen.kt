package app.snotes

import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.math.BigDecimal
import java.time.LocalDate

fun isDebtCategory(category: String): Boolean = category.trim().lowercase() == DEBT_CATEGORY

private class DebtEntry(
    val id: String,
    val name: String,
    val debt: BankDebt?,
    val versions: List<Version>,
) {
    val conflict: Boolean get() = versions.size > 1
}

private class Existing(val id: String, val name: String, val debt: BankDebt)

/** A saved draft of a new debt, as read back from the Drafts category. */
private class DebtDraft(
    val id: String,
    val name: String,
    val monthly: String,
    val calendar: CalKind,
    val date: CalDate?,
    val count: String,
)

private const val DD_CATEGORY = "Drafts"
private const val DD_HEADER = "Draft category: "
private const val DD_UNTITLED = "Untitled draft"
private const val DD_DELAY_MS = 10_000L

private fun EditText.watch(action: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            action()
        }
    })
}

/** The Bank Debts screens: list, month-by-month detail, and the add/edit form. */
class DebtsScreen(private val a: NotesActivity) {

    private val ui get() = a.ui
    private val p get() = a.p

    private fun dp(v: Int): Int = ui.dp(v)
    private fun tag(): String = Lang.current(a)
    private fun view(): CalKind = if (tag() == Lang.FA) CalKind.JALALI else CalKind.GREGORIAN
    private fun back(): String = if (Lang.isRtl(tag())) "›" else "‹"
    private fun num(v: Int): String = Lang.localizeDigits(v.toString(), tag())
    private fun money(v: BigDecimal): String = formatAmount(v, tag())

    private fun dateText(d: BankDebt, k: Int): String {
        val shown = JalaliDate.convert(d.dueDate(k), d.calendar, view())
        return Lang.localizeDigits(JalaliDate.display(shown), tag())
    }

    private fun header(title: String, onBack: () -> Unit): LinearLayout {
        val row = ui.row()
        row.addView(ui.pill(back(), filled = false) { onBack() }, ui.lp(width = WRAP, end = 12))
        row.addView(ui.label(title, 28f, bold = true), ui.lp(width = 0, weight = 1f))
        return row
    }

    private fun load(done: (List<DebtEntry>) -> Unit) {
        val rows = a.notes.filter { isDebtCategory(it.category) }
        a.inBackground(
            work = {
                rows.map { r ->
                    val versions = NativeVault.show(r.id)
                    val single = versions.size == 1 && !versions[0].deleted
                    val debt = if (single) BankDebt.parse(r.title, versions[0].body) else null
                    DebtEntry(r.id, r.title, debt, versions)
                }
            },
            done = done,
        )
    }

    private fun confirmDelete(id: String, messageRes: Int) {
        AlertDialog.Builder(a)
            .setMessage(a.getString(messageRes))
            .setPositiveButton(a.getString(R.string.delete)) { _, _ ->
                a.inBackground(
                    work = {
                        NativeVault.delete(id)
                        NativeVault.list()
                    },
                    done = {
                        a.notes = it
                        showList()
                    },
                )
            }
            .setNegativeButton(a.getString(R.string.cancel), null)
            .show()
    }

    // ------------------------------------------------------------------- list

    fun showList() {
        load { renderList(it) }
    }

    /** Opens the detail of one debt (for example from a search result). */
    fun openById(id: String) {
        load { entries ->
            val e = entries.firstOrNull { it.id == id }
            when {
                e == null -> renderList(entries)
                e.conflict -> a.showConflict(e.id, e.versions)
                e.debt != null -> showDetail(e.id, e.name, e.debt)
                else -> renderList(entries)
            }
        }
    }

    /** Opens a saved draft of a new debt in the form. */
    fun openDraft(id: String, title: String, body: String) {
        val values = HashMap<String, String>()
        for (line in body.lines()) {
            val colon = line.indexOf(':')
            if (colon > 0) values[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        val calendar = CalKind.fromKey(values["calendar"] ?: "") ?: view()
        val date = values["first due"]?.let { JalaliDate.parse(it, calendar) }
        showForm(null, DebtDraft(id, title, values["monthly"] ?: "", calendar, date, values["count"] ?: ""))
    }

    private fun renderList(entries: List<DebtEntry>) {
        a.onBack = { a.goHome() }
        val today = LocalDate.now()
        val sorted = entries.sortedWith(
            compareBy<DebtEntry>(
                { it.debt == null },
                { it.debt?.isFinished() ?: false },
                { e -> e.debt?.nextUnpaid()?.let { k -> e.debt.dueLocal(k).toEpochDay() } ?: Long.MAX_VALUE },
            ),
        )
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(110)) }
        col.addView(header(a.getString(R.string.bd_title)) { a.goHome() }, ui.lp(bottom = 16))

        val totals = debtTotals(entries.filter { !it.conflict }.mapNotNull { it.debt }, view(), today)
        val card = ui.card()
        card.addView(ui.label(a.getString(R.string.bd_due_month), 13f, p.muted))
        card.addView(ui.label(money(totals.dueThisMonth), 28f, p.primary, bold = true), ui.lp(top = 2, bottom = 10))
        card.addView(ui.label(a.getString(R.string.bd_total_left), 13f, p.muted))
        card.addView(ui.label(money(totals.left), 20f, bold = true), ui.lp(top = 2, bottom = 10))
        card.addView(ui.label(a.getString(R.string.bd_remaining), 13f, p.muted))
        card.addView(ui.label(num(totals.remainingCount), 20f, bold = true), ui.lp(top = 2))
        col.addView(card, ui.lp(bottom = 12))

        if (sorted.isEmpty()) {
            col.addView(
                ui.emptyState(a.getString(R.string.bd_empty_title), a.getString(R.string.bd_empty_hint)),
                ui.lp(top = 12),
            )
        }
        for (e in sorted) col.addView(row(e, today), ui.lp(bottom = 10))
        a.show(a.screen(col) { showForm(null) })
    }

    private fun row(e: DebtEntry, today: LocalDate): View {
        val card = ui.card()
        val top = ui.row()
        top.addView(ui.label(e.name, 17f, bold = true), ui.lp(width = 0, weight = 1f))
        val debt = e.debt
        when {
            e.conflict -> top.addView(
                ui.badge(a.getString(R.string.conflict), p.danger, p.danger),
                ui.lp(width = WRAP, start = 8),
            )
            debt == null -> top.addView(
                ui.badge(a.getString(R.string.bd_unreadable), p.danger, p.danger),
                ui.lp(width = WRAP, start = 8),
            )
            debt.isFinished() -> top.addView(
                ui.badge(a.getString(R.string.bd_finished), p.primary),
                ui.lp(width = WRAP, start = 8),
            )
            debt.isOverdue(debt.nextUnpaid() ?: 1, today) -> top.addView(
                ui.badge(a.getString(R.string.bd_overdue), p.danger, p.danger),
                ui.lp(width = WRAP, start = 8),
            )
        }
        card.addView(top, ui.lp())
        if (debt != null) {
            card.addView(
                ui.label(a.getString(R.string.bd_monthly, money(debt.monthly)), 15f),
                ui.lp(top = 6),
            )
            val next = debt.nextUnpaid()
            if (next != null) {
                card.addView(
                    ui.label(a.getString(R.string.bd_next_due, dateText(debt, next)), 14f, p.muted),
                    ui.lp(top = 2),
                )
            }
            card.addView(
                ui.label(
                    a.getString(R.string.bd_paid_of, num(debt.paid.size), num(debt.count)),
                    14f,
                    p.muted,
                ),
                ui.lp(top = 2),
            )
        }
        ui.ripple(card, 16)
        card.setOnClickListener {
            when {
                e.conflict -> a.showConflict(e.id, e.versions)
                debt == null -> confirmDelete(e.id, R.string.bd_unreadable_msg)
                else -> showDetail(e.id, e.name, debt)
            }
        }
        return card
    }

    // ----------------------------------------------------------------- detail

    private fun showDetail(id: String, name: String, start: BankDebt) {
        a.onBack = { showList() }
        var debt = start
        val today = LocalDate.now()
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        col.addView(header(name) { showList() }, ui.lp(bottom = 16))

        val summary = ui.card()
        summary.addView(ui.label(a.getString(R.string.bd_monthly, money(debt.monthly)), 16f, bold = true))
        val paidText = ui.label("", 14f, p.muted)
        val leftText = ui.label("", 20f, p.primary, bold = true)
        summary.addView(paidText, ui.lp(top = 4))
        summary.addView(leftText, ui.lp(top = 8))
        col.addView(summary, ui.lp(bottom = 12))

        val buttons = ui.row()
        buttons.addView(
            ui.outlineButton(a.getString(R.string.bd_edit)) { showForm(Existing(id, name, debt)) },
            ui.lp(width = 0, weight = 1f, end = 6),
        )
        buttons.addView(
            ui.dangerButton(a.getString(R.string.bd_delete)) { confirmDelete(id, R.string.bd_delete_confirm) },
            ui.lp(width = 0, weight = 1f, start = 6),
        )
        col.addView(buttons, ui.lp(bottom = 16))

        val cards = ArrayList<LinearLayout>()
        val labels = ArrayList<TextView>()

        fun paintSummary() {
            paidText.text = a.getString(R.string.bd_paid_of, num(debt.paid.size), num(debt.count))
            leftText.text = a.getString(R.string.bd_left, money(debt.amountLeft()))
        }

        fun paint(k: Int) {
            val paid = k in debt.paid
            val overdue = debt.isOverdue(k, today)
            val status = when {
                paid -> a.getString(R.string.bd_status_paid)
                overdue -> a.getString(R.string.bd_overdue)
                else -> a.getString(R.string.bd_status_unpaid)
            }
            labels[k - 1].text = a.getString(
                R.string.bd_month_row,
                num(k),
                dateText(debt, k),
                money(debt.monthly),
            ) + "\n" + status
            labels[k - 1].setTextColor(if (overdue) p.danger else p.text)
            cards[k - 1].background = ui.shape(if (paid) ui.tint(p.primary, 40) else p.surface, 16, p.outline)
        }

        for (k in 1..debt.count) {
            val card = ui.card()
            val label = ui.label("", 15f)
            card.addView(label)
            cards.add(card)
            labels.add(label)
            ui.ripple(card, 16)
            card.setOnClickListener {
                val next = debt.withPaid(k, k !in debt.paid)
                a.inBackground(
                    work = { NativeVault.edit(id, DEBT_CATEGORY, name, next.toBody()) },
                    done = {
                        debt = next
                        paint(k)
                        paintSummary()
                    },
                )
            }
            col.addView(card, ui.lp(bottom = 8))
        }
        for (k in 1..debt.count) paint(k)
        paintSummary()
        a.show(a.scrolled(col))
    }

    // ------------------------------------------------------------------- form

    private fun showForm(ex: Existing?, draft: DebtDraft? = null) {
        val cal = ex?.debt?.calendar ?: draft?.calendar ?: view()
        a.onBack = { if (ex != null) showDetail(ex.id, ex.name, ex.debt) else showList() }
        val first = draft?.date ?: ex?.debt?.firstDue ?: JalaliDate.today(cal)

        val name = ui.field(ex?.name ?: draft?.name ?: "", a.getString(R.string.bd_name))
        val monthly = ui.field(
            ex?.debt?.monthly?.let { Lang.localizeDigits(it.stripTrailingZeros().toPlainString(), tag()) } ?: "",
            a.getString(R.string.bd_monthly_label),
            ltr = true,
            groupAmount = true,
        )
        var selYear = first.year
        var selMonth = first.month
        var selDay = first.day
        val years = if (cal == CalKind.JALALI) (1380..1450).toList() else (2001..2072).toList()
        val monthNames = a.resources.getStringArray(
            if (cal == CalKind.JALALI) R.array.bd_months_jalali else R.array.bd_months_gregorian,
        ).toList()
        var dateChanged: () -> Unit = {}
        lateinit var yearBtn: TextView
        lateinit var monthBtn: TextView
        lateinit var dayBtn: TextView

        fun refreshDate() {
            selDay = minOf(selDay, JalaliDate.monthLength(selYear, selMonth, cal))
            yearBtn.text = Lang.localizeDigits(selYear.toString(), tag())
            monthBtn.text = monthNames[selMonth - 1]
            dayBtn.text = Lang.localizeDigits(selDay.toString(), tag())
            dateChanged()
        }

        fun choose(title: String, items: List<String>, onPick: (Int) -> Unit) {
            AlertDialog.Builder(a)
                .setTitle(title)
                .setItems(items.toTypedArray()) { _, index ->
                    onPick(index)
                    refreshDate()
                }
                .show()
        }

        yearBtn = ui.outlineButton("") {
            choose(a.getString(R.string.bd_year), years.map { Lang.localizeDigits(it.toString(), tag()) }) {
                selYear = years[it]
            }
        }
        monthBtn = ui.outlineButton("") {
            choose(a.getString(R.string.bd_month), monthNames) { selMonth = it + 1 }
        }
        dayBtn = ui.outlineButton("") {
            val days = (1..JalaliDate.monthLength(selYear, selMonth, cal)).toList()
            choose(a.getString(R.string.bd_day), days.map { Lang.localizeDigits(it.toString(), tag()) }) {
                selDay = days[it]
            }
        }
        refreshDate()
        val count = ui.field(
            Lang.localizeDigits((ex?.debt?.count ?: 12).toString(), tag()),
            a.getString(R.string.bd_count),
            ltr = true,
        )

        fun intOf(f: EditText): Int? = JalaliDate.asciiDigits(f.text.toString().trim()).toIntOrNull()

        draft?.let {
            monthly.setText(it.monthly)
            count.setText(it.count.ifEmpty { "12" })
        }

        // ---- draft of a new debt, kept as an encrypted draft like other notes
        var draftId: String? = draft?.id
        var draftSaved = false
        fun sig(): String = listOf(
            name.text.toString(),
            monthly.text.toString().trim(),
            "$selYear-$selMonth-$selDay",
            count.text.toString().trim(),
        ).joinToString("\u0000")
        val startSig = sig()
        var lastDraft = startSig

        fun flush() {
            if (ex != null || draftSaved) return
            val now = sig()
            if (now == lastDraft) return
            val n = name.text.toString().trim()
            val m = monthly.text.toString().trim()
            try {
                val current = draftId
                if (n.isEmpty() && m.isEmpty()) {
                    if (current != null) NativeVault.delete(current)
                    draftId = null
                } else {
                    val text = DD_HEADER + DEBT_CATEGORY + "\n" +
                        "Monthly: " + m + "\n" +
                        "Calendar: " + cal.key + "\n" +
                        "First due: " + JalaliDate.format(CalDate(selYear, selMonth, selDay)) + "\n" +
                        "Count: " + count.text.toString().trim()
                    val title = n.ifEmpty { DD_UNTITLED }
                    if (current == null) {
                        draftId = NativeVault.add(DD_CATEGORY, title, text)
                    } else {
                        NativeVault.edit(current, DD_CATEGORY, title, text)
                    }
                }
                lastDraft = now
            } catch (e: Exception) {
                // The vault is locked: the draft is not updated.
            }
        }

        val tick = Runnable { flush() }
        fun schedule() {
            if (ex != null) return
            a.handler.removeCallbacks(tick)
            a.handler.postDelayed(tick, DD_DELAY_MS)
        }
        dateChanged = { schedule() }

        fun leave() {
            if (sig() == startSig) {
                showList()
                return
            }
            AlertDialog.Builder(a)
                .setMessage(a.getString(R.string.keep_draft_message))
                .setPositiveButton(a.getString(R.string.keep_draft)) { _, _ ->
                    flush()
                    showList()
                }
                .setNegativeButton(a.getString(R.string.discard)) { _, _ ->
                    draftSaved = true
                    draftId?.let { d -> runCatching { NativeVault.delete(d) } }
                    showList()
                }
                .setNeutralButton(a.getString(R.string.keep_editing), null)
                .show()
        }
        if (ex == null) a.onBack = { leave() }

        fun save() {
            val n = name.text.toString().trim()
            val m = parseAmount(monthly.text.toString())
            val date = JalaliDate.validDate(selYear, selMonth, selDay, cal)
            val c = intOf(count)
            if (n.isEmpty()) {
                a.toast(a.getString(R.string.bd_err_name))
                return
            }
            if (m == null || m.signum() <= 0) {
                a.toast(a.getString(R.string.bd_err_amount))
                return
            }
            if (date == null) {
                a.toast(a.getString(R.string.bd_err_date))
                return
            }
            if (c == null || c !in 1..600) {
                a.toast(a.getString(R.string.bd_err_count))
                return
            }
            val paid = (ex?.debt?.paid ?: emptySet()).filter { it <= c }.toSet()
            val debt = BankDebt(n, m, cal, date, c, paid)
            draftSaved = true
            a.inBackground(
                work = {
                    if (ex == null) {
                        NativeVault.add(DEBT_CATEGORY, n, debt.toBody())
                        draftId?.let { d -> runCatching { NativeVault.delete(d) } }
                    } else {
                        NativeVault.edit(ex.id, DEBT_CATEGORY, n, debt.toBody())
                    }
                    NativeVault.list()
                },
                done = {
                    a.notes = it
                    if (ex == null) showList() else showDetail(ex.id, n, debt)
                },
            )
        }

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val top = ui.row()
        top.addView(
            ui.pill(a.getString(R.string.back), filled = false) { a.onBack?.invoke() },
            ui.lp(width = WRAP),
        )
        top.addView(View(a), ui.lp(width = 0, height = 1, weight = 1f))
        top.addView(ui.pill(a.getString(R.string.save), filled = true) { save() }, ui.lp(width = WRAP))
        col.addView(top, ui.lp(bottom = 16))
        col.addView(
            ui.label(a.getString(if (ex == null) R.string.bd_form_new else R.string.bd_form_edit), 28f, bold = true),
            ui.lp(bottom = 16),
        )

        col.addView(ui.label(a.getString(R.string.field_title), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(name, ui.lp(bottom = 16))
        col.addView(ui.label(a.getString(R.string.bd_monthly_label), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(monthly, ui.lp(bottom = 16))

        val calName = a.getString(if (cal == CalKind.JALALI) R.string.bd_cal_jalali else R.string.bd_cal_gregorian)
        col.addView(ui.label(a.getString(R.string.bd_first_due, calName), 13f, p.muted), ui.lp(bottom = 4))
        fun dateCell(label: String, btn: TextView): LinearLayout {
            val cell = ui.column()
            cell.addView(ui.label(label, 12f, p.muted), ui.lp(bottom = 4))
            cell.addView(btn, ui.lp())
            return cell
        }
        // Always year (left), month (middle), day (right), also in Persian.
        val dateRow = ui.row().apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        dateRow.addView(dateCell(a.getString(R.string.bd_year), yearBtn), ui.lp(width = 0, weight = 1.2f, end = 8))
        dateRow.addView(dateCell(a.getString(R.string.bd_month), monthBtn), ui.lp(width = 0, weight = 1.5f, end = 8))
        dateRow.addView(dateCell(a.getString(R.string.bd_day), dayBtn), ui.lp(width = 0, weight = 0.9f))
        col.addView(dateRow, ui.lp(bottom = 16))

        col.addView(ui.label(a.getString(R.string.bd_count), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(count, ui.lp())
        if (draft != null) {
            col.addView(
                ui.dangerButton(a.getString(R.string.delete_draft)) {
                    AlertDialog.Builder(a)
                        .setMessage(a.getString(R.string.delete_draft_confirm))
                        .setPositiveButton(a.getString(R.string.delete)) { _, _ ->
                            draftSaved = true
                            draftId?.let { d -> runCatching { NativeVault.delete(d) } }
                            showList()
                        }
                        .setNegativeButton(a.getString(R.string.cancel), null)
                        .show()
                },
                ui.lp(top = 24),
            )
        }
        a.show(a.scrolled(col))
        if (ex == null) {
            // Set after show(), which clears it: leaving the screen saves the draft first.
            a.editorFlush = { flush() }
            name.watch { schedule() }
            monthly.watch { schedule() }
            count.watch { schedule() }
        }
    }
}
