package app.snotes

import android.app.AlertDialog
import android.view.View
import android.widget.LinearLayout
import java.math.BigDecimal
import java.time.LocalDate

private class PersonRow(
    val id: String,
    val name: String,
    val account: PersonDebt?,
    val versions: List<Version>,
) {
    val conflict: Boolean get() = versions.size > 1
}

/** The People debts screens: list with totals, account detail, and the new account form. */
class PeopleScreen(private val a: NotesActivity) {

    private val ui get() = a.ui
    private val p get() = a.p

    private fun dp(v: Int): Int = ui.dp(v)
    private fun tag(): String = Lang.current(a)
    private fun view(): CalKind = if (tag() == Lang.FA) CalKind.JALALI else CalKind.GREGORIAN
    private fun back(): String = if (Lang.isRtl(tag())) "›" else "‹"
    private fun num(v: Int): String = Lang.localizeDigits(v.toString(), tag())
    private fun money(v: BigDecimal): String = formatAmount(v, tag())

    private fun dateText(d: LocalDate): String =
        Lang.localizeDigits(JalaliDate.display(JalaliDate.fromLocal(d, view())), tag())

    private fun wayText(w: Way): String =
        a.getString(if (w == Way.OWE) R.string.pd_way_owe else R.string.pd_way_owed)

    private fun header(title: String, onBack: () -> Unit): LinearLayout {
        val row = ui.row()
        row.addView(ui.pill(back(), filled = false) { onBack() }, ui.lp(width = WRAP, end = 12))
        row.addView(ui.label(title, 28f, bold = true), ui.lp(width = 0, weight = 1f))
        return row
    }

    private fun load(done: (List<PersonRow>) -> Unit) {
        val rows = a.notes.filter { isPeopleCategory(it.category) }
        a.inBackground(
            work = {
                rows.map { r ->
                    val versions = NativeVault.show(r.id)
                    val single = versions.size == 1 && !versions[0].deleted
                    val account = if (single) PersonDebt.parse(r.title, versions[0].body) else null
                    PersonRow(r.id, r.title, account, versions)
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

    /** Opens one account (for example from a search result). */
    fun openById(id: String) {
        load { rows ->
            val r = rows.firstOrNull { it.id == id }
            val account = r?.account
            when {
                r == null -> renderList(rows)
                r.conflict -> a.showConflict(r.id, r.versions)
                account != null -> showDetail(r.id, r.name, account)
                else -> renderList(rows)
            }
        }
    }

    private fun renderList(rows: List<PersonRow>) {
        a.onBack = { a.goHome() }
        var iOwe = BigDecimal.ZERO
        var owedToMe = BigDecimal.ZERO
        var open = 0
        for (r in rows) {
            val acc = r.account
            if (r.conflict || acc == null) continue
            val bal = acc.balance()
            if (bal.signum() > 0) {
                open++
                if (acc.way == Way.OWE) iOwe = iOwe.add(bal) else owedToMe = owedToMe.add(bal)
            }
        }
        val sorted = rows.sortedWith(
            compareBy<PersonRow>(
                { it.account == null },
                { it.account?.isSettled() ?: false },
                { it.name.lowercase() },
            ),
        )

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(110)) }
        col.addView(header(a.getString(R.string.pd_title)) { a.goHome() }, ui.lp(bottom = 16))

        val card = ui.card()
        card.addView(ui.label(a.getString(R.string.pd_i_owe), 13f, p.muted))
        card.addView(ui.label(money(iOwe), 24f, p.danger, bold = true), ui.lp(top = 2, bottom = 10))
        card.addView(ui.label(a.getString(R.string.pd_owed_to_me), 13f, p.muted))
        card.addView(ui.label(money(owedToMe), 24f, p.primary, bold = true), ui.lp(top = 2, bottom = 10))
        card.addView(ui.label(a.getString(R.string.pd_open_count), 13f, p.muted))
        card.addView(ui.label(num(open), 20f, bold = true), ui.lp(top = 2))
        col.addView(card, ui.lp(bottom = 12))

        if (sorted.isEmpty()) {
            col.addView(
                ui.emptyState(a.getString(R.string.pd_empty_title), a.getString(R.string.pd_empty_hint)),
                ui.lp(top = 12),
            )
        }
        for (r in sorted) col.addView(row(r), ui.lp(bottom = 10))
        a.show(a.screen(col) { showForm() })
    }

    private fun row(r: PersonRow): View {
        val card = ui.card()
        val top = ui.row()
        top.addView(ui.label(r.name, 17f, bold = true, userText = true), ui.lp(width = 0, weight = 1f))
        val acc = r.account
        when {
            r.conflict -> top.addView(
                ui.badge(a.getString(R.string.conflict), p.danger, p.danger),
                ui.lp(width = WRAP, start = 8),
            )
            acc == null -> top.addView(
                ui.badge(a.getString(R.string.bd_unreadable), p.danger, p.danger),
                ui.lp(width = WRAP, start = 8),
            )
            acc.isSettled() -> top.addView(
                ui.badge(a.getString(R.string.pd_settled), p.primary),
                ui.lp(width = WRAP, start = 8),
            )
        }
        card.addView(top, ui.lp())
        if (acc != null) {
            card.addView(ui.label(wayText(acc.way), 14f, p.muted), ui.lp(top = 4))
            card.addView(ui.label(a.getString(R.string.pd_balance, money(acc.balance())), 16f), ui.lp(top = 2))
        }
        ui.ripple(card, 16)
        card.setOnClickListener {
            when {
                r.conflict -> a.showConflict(r.id, r.versions)
                acc == null -> confirmDelete(r.id, R.string.bd_unreadable_msg)
                else -> showDetail(r.id, r.name, acc)
            }
        }
        return card
    }

    // ----------------------------------------------------------------- detail

    private fun askEntry(isDebt: Boolean, onSave: (BigDecimal, String) -> Unit) {
        val amount = ui.field("", a.getString(R.string.hint_amount), ltr = true, groupAmount = true)
        val note = ui.field("", a.getString(R.string.pd_note))
        val holder = ui.column().apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(amount, ui.lp(bottom = 10))
            addView(note, ui.lp())
        }
        AlertDialog.Builder(a)
            .setTitle(a.getString(if (isDebt) R.string.pd_add_debt else R.string.pd_add_payment))
            .setView(holder)
            .setPositiveButton(a.getString(R.string.save)) { _, _ ->
                val m = parseAmount(amount.text.toString())
                if (m == null || m.signum() <= 0) {
                    a.toast(a.getString(R.string.pd_err_amount))
                } else {
                    onSave(m, note.text.toString().trim())
                }
            }
            .setNegativeButton(a.getString(R.string.cancel), null)
            .show()
    }

    private fun showDetail(id: String, name: String, start: PersonDebt) {
        a.onBack = { showList() }
        var account = start
        var refresh: () -> Unit = {}

        fun save(next: PersonDebt) {
            a.inBackground(
                work = { NativeVault.edit(id, PEOPLE_CATEGORY, name, next.toBody()) },
                done = {
                    account = next
                    refresh()
                },
            )
        }

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        col.addView(header(name) { showList() }, ui.lp(bottom = 16))

        val summary = ui.card()
        val wayLabel = ui.label("", 14f, p.muted)
        val balanceLabel = ui.label("", 24f, p.primary, bold = true)
        summary.addView(wayLabel)
        summary.addView(balanceLabel, ui.lp(top = 4))
        col.addView(summary, ui.lp(bottom = 12))

        val buttons = ui.row()
        buttons.addView(
            ui.outlineButton(a.getString(R.string.pd_add_debt)) {
                askEntry(true) { amount, note ->
                    save(account.withEntry(PersonEntry(LocalDate.now(), true, amount, note)))
                }
            },
            ui.lp(width = 0, weight = 1f, end = 6),
        )
        buttons.addView(
            ui.outlineButton(a.getString(R.string.pd_add_payment)) {
                askEntry(false) { amount, note ->
                    save(account.withEntry(PersonEntry(LocalDate.now(), false, amount, note)))
                }
            },
            ui.lp(width = 0, weight = 1f, start = 6),
        )
        col.addView(buttons, ui.lp(bottom = 16))

        col.addView(ui.label(a.getString(R.string.pd_entries), 13f, p.muted), ui.lp(bottom = 8))
        val list = ui.column()
        col.addView(list, ui.lp(bottom = 16))
        col.addView(
            ui.dangerButton(a.getString(R.string.pd_delete)) { confirmDelete(id, R.string.pd_delete_confirm) },
            ui.lp(),
        )

        fun render() {
            wayLabel.text = wayText(account.way)
            val check = if (account.isSettled()) "  ✓" else ""
            balanceLabel.text = a.getString(R.string.pd_balance, money(account.balance())) + check
            list.removeAllViews()
            for (i in account.entries.indices.reversed()) {
                val e = account.entries[i]
                val card = ui.card()
                val kind = a.getString(if (e.isDebt) R.string.pd_entry_debt else R.string.pd_entry_pay)
                card.addView(
                    ui.label(a.getString(R.string.pd_entry_row, dateText(e.date), kind, money(e.amount)), 15f),
                )
                if (e.note.isNotEmpty()) {
                    card.addView(ui.label(e.note, 14f, p.muted, userText = true), ui.lp(top = 4))
                }
                ui.ripple(card, 16)
                card.setOnLongClickListener {
                    AlertDialog.Builder(a)
                        .setMessage(a.getString(R.string.pd_delete_entry))
                        .setPositiveButton(a.getString(R.string.delete)) { _, _ ->
                            save(account.copy(entries = account.entries.filterIndexed { j, _ -> j != i }))
                        }
                        .setNegativeButton(a.getString(R.string.cancel), null)
                        .show()
                    true
                }
                list.addView(card, ui.lp(bottom = 8))
            }
        }
        refresh = { render() }
        render()
        a.show(a.scrolled(col))
    }

    // ------------------------------------------------------------------- form

    private fun showForm() {
        a.onBack = { showList() }
        var way = Way.OWE
        val name = ui.field("", a.getString(R.string.pd_person_name))
        val amount = ui.field("", a.getString(R.string.pd_first_amount), ltr = true, groupAmount = true)
        val note = ui.field("", a.getString(R.string.pd_note))
        val wayRow = ui.column()
        fun paintWay() {
            wayRow.removeAllViews()
            wayRow.addView(
                ui.chip(a.getString(R.string.pd_way_owe_choice), way == Way.OWE, p.primary) {
                    way = Way.OWE
                    paintWay()
                },
                ui.lp(width = WRAP, bottom = 8),
            )
            wayRow.addView(
                ui.chip(a.getString(R.string.pd_way_owed_choice), way == Way.OWED, p.primary) {
                    way = Way.OWED
                    paintWay()
                },
                ui.lp(width = WRAP),
            )
        }
        paintWay()

        fun save() {
            val n = name.text.toString().trim()
            if (n.isEmpty()) {
                a.toast(a.getString(R.string.pd_err_name))
                return
            }
            val first = amount.text.toString().trim()
            val m = if (first.isEmpty()) null else parseAmount(first)
            if (first.isNotEmpty() && (m == null || m.signum() <= 0)) {
                a.toast(a.getString(R.string.pd_err_amount))
                return
            }
            val entries = if (m != null) {
                listOf(PersonEntry(LocalDate.now(), true, m, note.text.toString().trim()))
            } else {
                emptyList()
            }
            val account = PersonDebt(n, way, entries)
            a.inBackground(
                work = {
                    NativeVault.add(PEOPLE_CATEGORY, n, account.toBody())
                    NativeVault.list()
                },
                done = {
                    a.notes = it
                    showList()
                },
            )
        }

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val top = ui.row()
        top.addView(ui.pill(a.getString(R.string.back), filled = false) { showList() }, ui.lp(width = WRAP))
        top.addView(View(a), ui.lp(width = 0, height = 1, weight = 1f))
        top.addView(ui.pill(a.getString(R.string.save), filled = true) { save() }, ui.lp(width = WRAP))
        col.addView(top, ui.lp(bottom = 16))
        col.addView(ui.label(a.getString(R.string.pd_form_new), 28f, bold = true), ui.lp(bottom = 16))
        col.addView(ui.label(a.getString(R.string.pd_person_name), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(name, ui.lp(bottom = 16))
        col.addView(wayRow, ui.lp(bottom = 16))
        col.addView(ui.label(a.getString(R.string.pd_first_amount), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(amount, ui.lp(bottom = 16))
        col.addView(ui.label(a.getString(R.string.pd_note), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(note, ui.lp())
        a.show(a.scrolled(col))
    }
}
