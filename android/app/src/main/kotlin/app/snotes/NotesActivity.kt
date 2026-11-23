package app.snotes

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**

 * The whole UI. It only shows what the Rust library returns and sends the user's
 * input back. Passphrases are never stored; the app locks itself whenever it
 * leaves the screen.
 */
class NotesActivity : Activity() {

    private lateinit var p: Palette
    private lateinit var ui: Ui

    private var busy = false
    private var onBack: (() -> Unit)? = null

    private var notes: List<NoteRow> = emptyList()
    private var query = ""
    private var selectedCategory: String? = null

    private lateinit var chipsRow: LinearLayout
    private lateinit var cardsHost: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots, and no preview in the recent-apps list.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        p = Palette.of(this)
        ui = Ui(this, p)
        window.setBackgroundDrawable(ColorDrawable(p.bg))
        showUnlock()
    }

    override fun onStop() {
        super.onStop()
        // Auto-lock: wipe the vault from memory and drop the note views.
        lockNow()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        val handler = onBack
        if (handler != null) handler() else super.onBackPressed()
    }

    // ---------------------------------------------------------------- helpers

    private fun dp(value: Int): Int = ui.dp(value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    private fun show(view: View) {
        setContentView(view)
        window.statusBarColor = p.bg
        window.navigationBarColor = p.bg
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (p.dark) 0 else mask, mask)
    }

    private fun scrolled(content: View): ScrollView = ScrollView(this).apply {
        setBackgroundColor(p.bg)
        isFillViewport = true
        addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    private fun centered(view: TextView): TextView = view.apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }

    /** Runs slow work (key derivation takes a second or two) off the UI thread. */
    private fun <T> inBackground(work: () -> T, onFail: () -> Unit = {}, done: (T) -> Unit) {
        if (busy) return
        busy = true
        Thread {
            val result = runCatching { work() }
            runOnUiThread {
                busy = false
                result.fold(
                    onSuccess = done,
                    onFailure = {
                        onFail()
                        toast(it.message ?: "Something went wrong")
                    },
                )
            }
        }.start()
    }

    private fun lockNow() {
        try {
            NativeVault.lock()
        } catch (e: Throwable) {
            // Nothing is unlocked, or the library did not load; either way nothing to wipe.
        }
        notes = emptyList()
        query = ""
        selectedCategory = null
        showUnlock()
    }

    private fun vaultExists(dir: String): Boolean =
        File(dir).listFiles()?.any { it.name.startsWith("vault-") && it.name.endsWith(".log") } == true

    private fun needsAllFilesAccess(dir: String): Boolean {
        val own = listOfNotNull(filesDir.absolutePath, getExternalFilesDir(null)?.absolutePath)
        val inside = own.any { dir == it || dir.startsWith("$it/") }
        return !inside && !Environment.isExternalStorageManager()
    }

    private fun openList(warnings: String) {
        try {
            notes = NativeVault.list()
        } catch (e: VaultException) {
            showUnlock(e.message)
            return
        }
        showList(warnings)
    }

    // ----------------------------------------------------------------- unlock

    private fun showUnlock(
        message: String? = null,
        createMode: Boolean? = null,
        dirIn: String? = null,
        deviceIn: String? = null,
    ) {
        onBack = null
        val prefs = getSharedPreferences("snotes", Context.MODE_PRIVATE)
        val dir0 = dirIn ?: prefs.getString("dir", null) ?: File(filesDir, "vault").absolutePath
        val dev0 = deviceIn ?: prefs.getString("device", null) ?: "phone"
        val create = createMode ?: !vaultExists(dir0)

        val folder = ui.field(dir0, "Vault folder", fill = p.bg)
        val device = ui.field(dev0, "Device name", fill = p.bg)
        val pass = ui.field("", "Passphrase", password = true, fill = p.bg)
        val pass2 = ui.field("", "Repeat passphrase", password = true, fill = p.bg)
        val buttonLabel = if (create) "Create vault" else "Unlock"
        var primaryRef: TextView? = null

        fun go() {
            val dir = folder.text.toString().trim()
            val dev = device.text.toString().trim()
            val pw = pass.text.toString()
            if (dir.isEmpty() || dev.isEmpty() || pw.isEmpty()) {
                toast("Folder, device name and passphrase are all required")
                return
            }
            if (create && pw != pass2.text.toString()) {
                toast("The two passphrases do not match")
                return
            }
            if (needsAllFilesAccess(dir)) {
                toast("Allow \"All files access\" for this app, then come back and try again")
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName"),
                    ),
                )
                return
            }
            prefs.edit().putString("dir", dir).putString("device", dev).apply()
            val button = primaryRef
            button?.text = "Working…"
            button?.alpha = 0.6f
            inBackground(
                work = {
                    if (create) NativeVault.create(dir, dev, pw) else NativeVault.unlock(dir, dev, pw)
                },
                onFail = {
                    button?.text = buttonLabel
                    button?.alpha = 1f
                },
                done = { warnings ->
                    pass.text.clear()
                    pass2.text.clear()
                    openList(warnings)
                },
            )
        }

        val col = ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }

        val badge = TextView(this).apply {
            text = "🔒"
            textSize = 34f
            gravity = Gravity.CENTER
            background = ui.shape(p.primary, 24)
        }
        col.addView(badge, LinearLayout.LayoutParams(dp(76), dp(76)))
        col.addView(centered(ui.label("Secure Notes", 28f, bold = true)), ui.lp(top = 16))
        col.addView(
            centered(ui.label("Your notes, encrypted on this device.", 14f, p.muted)),
            ui.lp(top = 4, bottom = 16),
        )
        col.addView(ui.banner("Pre-release software: use fake data only."), ui.lp(bottom = 12))
        if (message != null) col.addView(ui.banner(message, danger = true), ui.lp(bottom = 12))

        val card = ui.card()
        card.addView(ui.label(if (create) "Create your vault" else "Welcome back", 18f, bold = true))
        card.addView(
            ui.label(
                if (create) {
                    "Choose a long passphrase. It cannot be recovered if you forget it."
                } else {
                    "Enter your passphrase to unlock your notes."
                },
                14f,
                p.muted,
            ),
            ui.lp(top = 4, bottom = 12),
        )
        card.addView(pass, ui.lp())
        if (create) card.addView(pass2, ui.lp(top = 10))

        val advanced = ui.column().apply { visibility = View.GONE }
        advanced.addView(ui.label("Vault folder", 13f, p.muted), ui.lp(top = 14, bottom = 4))
        advanced.addView(folder, ui.lp())
        advanced.addView(
            ui.label("Device name (different on every device)", 13f, p.muted),
            ui.lp(top = 12, bottom = 4),
        )
        advanced.addView(device, ui.lp())
        card.addView(advanced, ui.lp())
        col.addView(card, ui.lp())

        val primary = ui.primaryButton(buttonLabel) { go() }
        primaryRef = primary
        col.addView(primary, ui.lp(top = 16))
        col.addView(
            ui.textButton(if (create) "I already have a vault" else "Create a new vault instead") {
                showUnlock(null, !create, folder.text.toString().trim(), device.text.toString().trim())
            },
            ui.lp(top = 4),
        )
        col.addView(
            ui.textButton("Vault folder & device") {
                advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            },
            ui.lp(),
        )
        show(scrolled(col))
    }

    // ------------------------------------------------------------------- list

    private fun showList(warnings: String) {
        onBack = null
        val categories = notes.map { it.category }.distinct().sorted()
        val selected = selectedCategory
        if (selected != null && selected !in categories) selectedCategory = null

        val root = FrameLayout(this).apply { setBackgroundColor(p.bg) }
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(110)) }

        val header = ui.row()
        val titles = ui.column()
        titles.addView(ui.label("Notes", 28f, bold = true))
        titles.addView(ui.label(if (notes.size == 1) "1 note" else "${notes.size} notes", 14f, p.muted))
        header.addView(titles, ui.lp(width = 0, weight = 1f))
        header.addView(ui.pill("🔒 Lock", filled = false) { lockNow() }, ui.lp(width = WRAP))
        col.addView(header, ui.lp(bottom = 12))

        if (warnings.isNotEmpty()) {
            col.addView(ui.banner("Some files could not be read:\n$warnings"), ui.lp(bottom = 12))
        }
        if (notes.any { it.conflict }) {
            col.addView(
                ui.banner("Some notes were edited on two devices. Open a note marked CONFLICT to choose which version to keep."),
                ui.lp(bottom = 12),
            )
        }

        if (notes.isNotEmpty()) {
            val search = ui.field(query, "Search titles and categories")
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    fillCards()
                }
            })
            col.addView(search, ui.lp(bottom = 12))
        }

        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        chipsRow = ui.row()
        chipScroll.addView(chipsRow, FrameLayout.LayoutParams(WRAP, WRAP))
        col.addView(chipScroll, ui.lp(bottom = 12))

        cardsHost = ui.column()
        col.addView(cardsHost, ui.lp())
        fillChips()
        fillCards()

        val scroll = ScrollView(this).apply {
            addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        val fab = ui.fab { showEditor(null, "", "", "") }
        root.addView(
            fab,
            FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(dp(20), dp(20), dp(20), dp(24))
            },
        )
        show(root)
    }

    private fun fillChips() {
        chipsRow.removeAllViews()
        val categories = notes.map { it.category }.distinct().sorted()
        if (categories.size < 2) return
        chipsRow.addView(
            ui.chip("All", selectedCategory == null, p.primary) { selectCategory(null) },
            ui.lp(width = WRAP, end = 8),
        )
        for (c in categories) {
            val label = c.ifEmpty { "uncategorized" }
            chipsRow.addView(
                ui.chip(label, selectedCategory == c, p.accentFor(c)) { selectCategory(c) },
                ui.lp(width = WRAP, end = 8),
            )
        }
    }

    private fun selectCategory(category: String?) {
        selectedCategory = category
        fillChips()
        fillCards()
    }

    private fun fillCards() {
        cardsHost.removeAllViews()
        if (notes.isEmpty()) {
            cardsHost.addView(
                ui.emptyState("No notes yet", "Tap + to write your first note."),
                ui.lp(top = 24),
            )
            return
        }
        val q = query.trim().lowercase()
        val visible = notes.filter { n ->
            (selectedCategory == null || n.category == selectedCategory) &&
                (q.isEmpty() || n.title.lowercase().contains(q) || n.category.lowercase().contains(q))
        }
        if (visible.isEmpty()) {
            cardsHost.addView(
                ui.emptyState("No matching notes", "Try a different search or category."),
                ui.lp(top = 24),
            )
            return
        }
        for (n in visible) cardsHost.addView(noteCard(n), ui.lp(bottom = 10))
    }

    private fun noteCard(n: NoteRow): View {
        val card = ui.card()
        val top = ui.row()
        top.addView(
            ui.badge(n.category.ifEmpty { "uncategorized" }, p.accentFor(n.category)),
            ui.lp(width = WRAP),
        )
        if (n.conflict) {
            top.addView(ui.badge("CONFLICT", p.danger, p.danger), ui.lp(width = WRAP, start = 8))
        }
        card.addView(top, ui.lp(bottom = 8))
        card.addView(ui.label(n.title, 17f, bold = true))
        card.setOnClickListener { showNote(n.id) }
        ui.ripple(card, 16)
        return card
    }

    private fun showNote(id: String) {
        val versions = try {
            NativeVault.show(id)
        } catch (e: VaultException) {
            toast(e.message ?: "Could not read the note")
            return
        }
        if (versions.size == 1 && !versions[0].deleted) {
            val v = versions[0]
            showEditor(id, v.category, v.title, v.body)
        } else {
            showConflict(id, versions)
        }
    }

    // ----------------------------------------------------------------- editor

    private fun showEditor(id: String?, category: String, title: String, body: String) {
        val cat = ui.field(category, "Category")
        val ttl = ui.field(title, "Title")
        val bod = ui.field(body, "Write your note…", multiline = true)

        fun changed(): Boolean =
            cat.text.toString() != category || ttl.text.toString() != title || bod.text.toString() != body

        fun leave() {
            if (!changed()) {
                showList("")
                return
            }
            AlertDialog.Builder(this)
                .setMessage("Discard your changes?")
                .setPositiveButton("Discard") { _, _ -> showList("") }
                .setNegativeButton("Keep editing", null)
                .show()
        }

        fun save() {
            val c = cat.text.toString().trim()
            val t = ttl.text.toString().trim()
            val b = bod.text.toString()
            if (c.isEmpty() || t.isEmpty()) {
                toast("Category and title are required")
                return
            }
            inBackground(
                work = { if (id == null) NativeVault.add(c, t, b) else NativeVault.edit(id, c, t, b) },
                done = { openList("") },
            )
        }

        onBack = { leave() }

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val header = ui.row()
        header.addView(ui.pill("Back", filled = false) { leave() }, ui.lp(width = WRAP))
        header.addView(View(this), ui.lp(width = 0, height = 1, weight = 1f))
        header.addView(ui.pill("Save", filled = true) { save() }, ui.lp(width = WRAP))
        col.addView(header, ui.lp(bottom = 16))
        col.addView(ui.label(if (id == null) "New note" else "Edit note", 28f, bold = true), ui.lp(bottom = 16))

        col.addView(ui.label("Category", 13f, p.muted), ui.lp(bottom = 4))
        col.addView(cat, ui.lp())

        val suggestions = (listOf("cards", "expenses", "rent", "todo") + notes.map { it.category })
            .filter { it.isNotEmpty() }
            .distinct()
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = ui.row()
        for (s in suggestions) {
            chipRow.addView(
                ui.chip(s, false, p.accentFor(s)) {
                    cat.setText(s)
                    cat.setSelection(s.length)
                },
                ui.lp(width = WRAP, end = 8),
            )
        }
        chipScroll.addView(chipRow, FrameLayout.LayoutParams(WRAP, WRAP))
        col.addView(chipScroll, ui.lp(top = 8, bottom = 16))

        col.addView(ui.label("Title", 13f, p.muted), ui.lp(bottom = 4))
        col.addView(ttl, ui.lp(bottom = 16))
        col.addView(ui.label("Note", 13f, p.muted), ui.lp(bottom = 4))
        col.addView(bod, ui.lp())

        if (id != null) col.addView(ui.dangerButton("Delete note") { confirmDelete(id) }, ui.lp(top = 24))
        show(scrolled(col))
    }

    private fun confirmDelete(id: String) {
        AlertDialog.Builder(this)
            .setMessage("Delete this note? Your other devices delete it too after they sync.")
            .setPositiveButton("Delete") { _, _ ->
                inBackground(work = { NativeVault.delete(id) }, done = { openList("") })
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --------------------------------------------------------------- conflict

    private fun showConflict(id: String, versions: List<Version>) {
        onBack = { showList("") }
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val header = ui.row()
        header.addView(ui.pill("Back", filled = false) { showList("") }, ui.lp(width = WRAP))
        col.addView(header, ui.lp(bottom = 16))
        col.addView(ui.label("Conflict", 28f, bold = true))
        col.addView(
            ui.banner(
                "This note was changed on two devices from the same version. " +
                    "Choose the version to keep. The others are replaced, " +
                    "but stay in the history files.",
            ),
            ui.lp(top = 12, bottom = 12),
        )
        for (v in versions) {
            val card = ui.card()
            card.addView(ui.label("Version ${v.id.take(8)} · edit #${v.counter}", 13f, p.muted))
            val content = if (v.deleted) "(deleted)" else "${v.category} · ${v.title}\n\n${v.body}"
            card.addView(ui.label(content, 16f), ui.lp(top = 8, bottom = 12))
            card.addView(
                ui.primaryButton("Keep this version") {
                    inBackground(work = { NativeVault.resolve(id, v.id) }, done = { openList("") })
                },
            )
            col.addView(card, ui.lp(bottom = 12))
        }
        show(scrolled(col))
    }
}
