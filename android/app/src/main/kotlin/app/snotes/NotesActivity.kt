package app.snotes

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.math.BigDecimal

private const val SOURCE_URL = "https://github.com/h-asadkhanipour/my-notes"

// Unsaved new notes are kept as encrypted notes in this reserved category.
private const val DRAFT_CATEGORY = "Drafts"
private const val DRAFT_HEADER = "Draft category: "
private const val UNTITLED = "Untitled draft"
private const val DRAFT_DELAY_MS = 10_000L

// How long a shared receipt waits for the vault to be unlocked.
private const val SHARE_TTL_MS = 120_000L

/** Something another app shared into Secure Notes, for example a payment receipt. */
private class Shared(val text: String, val subject: String, val hasFile: Boolean)

private fun readShare(intent: Intent?): Shared? {
    if (intent == null || intent.action != Intent.ACTION_SEND) return null
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(50_000)
    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
    val hasFile = intent.hasExtra(Intent.EXTRA_STREAM)
    if (text.isBlank() && !hasFile) return null
    return Shared(text, subject, hasFile)
}

private fun EditText.onChanged(action: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            action()
        }
    })
}

/**
 * The whole UI. It only shows what the Rust library returns and sends the user's
 * input back. Passphrases are never stored in plain text; the app locks itself
 * whenever it leaves the screen.
 *
 * Screens: unlock -> home (one tile per category) -> category (its notes, with a
 * total for money categories) -> editor. Settings and About are reachable from
 * the gear button, About also from the unlock screen.
 *
 * Drafts: while a new note is being written, its text is saved into the vault (so
 * encrypted) a few seconds after the last keystroke and again when the app leaves
 * the screen. Drafts show up as the "Drafts" tile after the next unlock.
 *
 * Export: one note, or a whole category, can be written as a text file or a PDF
 * into Downloads/SecureNotes. Those files are not encrypted, so the user confirms first.
 *
 * Sharing in: text shared from another app (a payment receipt, for example) waits in
 * memory until the vault is unlocked, then opens as a new receipt note.
 */
class NotesActivity : Activity() {

    internal lateinit var p: Palette
    internal lateinit var ui: Ui
    private lateinit var bio: Biometric
    private lateinit var host: LinearLayout

    internal val handler = Handler(Looper.getMainLooper())

    internal val debts by lazy { DebtsScreen(this) }
    internal val people by lazy { PeopleScreen(this) }

    private var busy = false
    internal var onBack: (() -> Unit)? = null
    private var autoPrompt: (() -> Unit)? = null

    // Saves the draft of the editor that is on screen (new notes only).
    internal var editorFlush: (() -> Unit)? = null

    internal var notes: List<NoteRow> = emptyList()
        set(value) {
            val row = value.firstOrNull { isSettingsCategory(it.category) }
            settingsRow = row
            homeSettings = row?.let { r ->
                runCatching {
                    HomeSettings.parse(NativeVault.show(r.id).firstOrNull { !it.deleted }?.body ?: "")
                }.getOrNull()
            } ?: HomeSettings()
            field = value.filter { !isSettingsCategory(it.category) }
        }
    internal var settingsRow: NoteRow? = null
    internal var homeSettings: HomeSettings = HomeSettings()
    private var openCategory: String? = null
    private var query = ""

    // Amounts of the open money category, filled in by a background thread.
    private var amountInfo: AmountInfo? = null
    private var screenId = 0

    // A receipt or text that another app shared in, waiting for the vault to be unlocked.
    private var pendingShare: Shared? = null
    private var sharedAt = 0L

    private companion object {
        // Keeps a shared receipt alive across the recreate() that applies a new language.
        private var carriedShare: Shared? = null
        private var carriedAt = 0L
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Lang.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots, and no preview in the recent-apps list.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        p = Palette.of(this)
        ui = Ui(this, p)
        bio = Biometric(this)
        window.setBackgroundDrawable(ColorDrawable(p.bg))
        if (savedInstanceState == null) {
            readShare(intent)?.let { share ->
                pendingShare = share
                sharedAt = SystemClock.elapsedRealtime()
            }
        } else {
            carriedShare?.let { share ->
                pendingShare = share
                sharedAt = carriedAt
            }
            carriedShare = null
        }
        showStart()
    }

    /** Another app shared something while this one was already running. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val share = readShare(intent) ?: return
        pendingShare = share
        sharedAt = SystemClock.elapsedRealtime()
        lockNow()
    }

    override fun onResume() {
        super.onResume()
        // Ask for the fingerprint as soon as the unlock screen is in front.
        val go = autoPrompt
        autoPrompt = null
        go?.invoke()
    }

    override fun onStop() {
        super.onStop()
        // A phone call, another app, the screen turning off: keep what was typed,
        // still encrypted, and only then lock.
        editorFlush?.invoke()
        // Auto-lock: wipe the vault from memory and drop the note views.
        bio.cancel()
        lockNow()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        val handler = onBack
        if (handler != null) handler() else super.onBackPressed()
    }

    // ---------------------------------------------------------------- helpers

    private fun dp(value: Int): Int = ui.dp(value)

    /** The back arrow points the other way in a right-to-left language. */
    private fun backGlyph(): String = if (Lang.isRtl(Lang.current(this))) "›" else "‹"

    /** A whole number for display: Persian digits when the app language is Persian. */
    private fun num(n: Int): String = Lang.localizeDigits(n.toString(), Lang.current(this))

    /** A category name for display. Stored names stay as typed; only the empty and the reserved Drafts name are translated. */
    private fun displayCategory(category: String): String = when {
        category.isEmpty() -> getString(R.string.uncategorized)
        category == DRAFT_CATEGORY -> getString(R.string.drafts)
        else -> category
    }

    private fun prefs() = getSharedPreferences("snotes", Context.MODE_PRIVATE)

    private fun currentDir(): String =
        prefs().getString("dir", null) ?: File(filesDir, "vault").absolutePath

    internal fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    internal fun show(view: View) {
        screenId++
        handler.removeCallbacksAndMessages(null)
        editorFlush = null
        setContentView(view)
        window.statusBarColor = p.bg
        window.navigationBarColor = p.bg
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (p.dark) 0 else mask, mask)
    }

    internal fun scrolled(content: View): ScrollView = ScrollView(this).apply {
        setBackgroundColor(p.bg)
        isFillViewport = true
        addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    /** A scrolling screen with the round "+" button in the corner. */
    internal fun screen(col: LinearLayout, fabAction: () -> Unit): FrameLayout {
        val root = FrameLayout(this).apply { setBackgroundColor(p.bg) }
        root.addView(
            ScrollView(this).apply { addView(col, FrameLayout.LayoutParams(MATCH, WRAP)) },
            FrameLayout.LayoutParams(MATCH, MATCH),
        )
        root.addView(
            ui.fab(fabAction),
            FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(dp(20), dp(20), dp(20), dp(24))
            },
        )
        return root
    }

    private fun centered(view: TextView): TextView = view.apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }

    /** Runs slow work (key derivation takes a second or two) off the UI thread. */
    internal fun <T> inBackground(work: () -> T, onFail: () -> Unit = {}, done: (T) -> Unit) {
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
                        toast(
                            it.message?.let { m -> friendlyMessage(this, m) }
                                ?: getString(R.string.something_went_wrong),
                        )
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
        openCategory = null
        amountInfo = null
        showStart()
    }

    /** The language gate: the first-run picker on a fresh install, the unlock screen otherwise. */
    private fun showStart() {
        if (Lang.needsPicker(this)) showLanguagePicker() else showUnlock()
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
            showUnlock(e.message?.let { m -> friendlyMessage(this, m) })
            return
        }
        val share = takeShare()
        if (share != null) {
            openShared(share)
            return
        }
        showBrowse(warnings)
    }

    private fun takeShare(): Shared? {
        val share = pendingShare ?: return null
        pendingShare = null
        val fresh = SystemClock.elapsedRealtime() - sharedAt <= SHARE_TTL_MS
        return if (fresh) share else null
    }

    /** Shows what another app shared: text becomes a new receipt note, files are explained. */
    private fun openShared(share: Shared) {
        val category = notes.firstOrNull { isReceiptCategory(it.category) }?.category ?: "receipts"
        if (share.text.isBlank()) {
            showBrowse()
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.shared_file_title))
                .setMessage(getString(R.string.shared_file_message))
                .setPositiveButton(getString(R.string.write_a_note)) { _, _ ->
                    showEditor(null, category, share.subject.take(120), "")
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show()
            return
        }
        if (share.hasFile) toast(getString(R.string.shared_text_only))
        showEditor(null, category, share.subject.take(120), share.text, null, true)
    }

    private fun showBrowse(warnings: String = "") {
        val cat = openCategory
        if (cat != null && (notes.any { it.category == cat } || homeSettings.categories.any { it.equals(cat, ignoreCase = true) })) {
            showCategory(warnings)
        } else {
            openCategory = null
            showHome(warnings)
        }
    }

    internal fun goHome() {
        openCategory = null
        query = ""
        showHome("")
    }

    // ----------------------------------------------------------------- export

    /** One dialog: the warning, then the format. The export itself runs in the background. */
    private fun askExport(baseName: String, loader: () -> List<Line>) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.export))
            .setMessage(getString(R.string.export_warning))
            .setPositiveButton(getString(R.string.export_pdf)) { _, _ -> runExport(baseName, true, loader) }
            .setNegativeButton(getString(R.string.export_text)) { _, _ -> runExport(baseName, false, loader) }
            .setNeutralButton(getString(R.string.cancel), null)
            .show()
    }

    private fun runExport(baseName: String, pdf: Boolean, loader: () -> List<Line>) {
        inBackground(
            work = { exportToDownloads(this, baseName, pdf, loader()) },
            done = { folder -> toast(getString(R.string.saved_to, Lang.isolate(folder))) },
        )
    }

    /** Reads every current version of every note of a category. Runs off the UI thread. */
    private fun loadCategoryItems(category: String, inCat: List<NoteRow>): List<ExportItem> {
        val money = isMoneyCategory(category)
        val items = ArrayList<ExportItem>()
        for (n in inCat) {
            val versions = NativeVault.show(n.id)
            versions.forEachIndexed { index, v ->
                if (v.deleted) return@forEachIndexed
                val split = if (money) splitAmount(v.body) else AmountSplit("", v.body)
                val label = if (versions.size > 1) {
                    getString(R.string.conflict_version, num(index + 1), num(versions.size))
                } else {
                    null
                }
                items.add(ExportItem(v.category, v.title, split.amount, split.text, label))
            }
        }
        return items
    }

    // ------------------------------------------------------------ new category

    private fun askNewCategory() {
        val field = ui.field("", getString(R.string.category_name))
        val holder = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(field, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.new_category))
            .setMessage(getString(R.string.new_category_message))
            .setView(holder)
            .setPositiveButton(getString(R.string.continue_button)) { _, _ ->
                val name = field.text.toString().trim()
                when {
                    name.isEmpty() -> toast(getString(R.string.give_category_name))
                    name.equals(DRAFT_CATEGORY, ignoreCase = true) ->
                        toast(getString(R.string.reserved_draft, Lang.isolate(DRAFT_CATEGORY)))
                    isDebtCategory(name) -> toast(getString(R.string.bd_reserved, Lang.isolate(DEBT_CATEGORY)))
                    isPeopleCategory(name) -> toast(getString(R.string.pd_reserved, Lang.isolate(PEOPLE_CATEGORY)))
                    isSettingsCategory(name) -> toast(getString(R.string.reserved_settings, Lang.isolate(SETTINGS_CATEGORY)))
                    else -> {
                        val existing = notes.firstOrNull { it.category.equals(name, ignoreCase = true) }?.category
                        if (existing != null) {
                            openCategory = existing
                            query = ""
                            showBrowse()
                        } else {
                            showEditor(null, name, "", "")
                        }
                    }
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    // ------------------------------------------------------------ fingerprint

    private fun offerFingerprint(dir: String, pw: String) {
        val prefs = prefs()
        if (!bio.available() || bio.enabledFor(dir) || prefs.getBoolean("bio_declined", false)) return
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.fingerprint_offer_title))
            .setMessage(getString(R.string.fingerprint_offer_message))
            .setPositiveButton(getString(R.string.turn_on)) { _, _ -> enableFingerprint(dir, pw) }
            .setNegativeButton(getString(R.string.not_now), null)
            .setNeutralButton(getString(R.string.dont_ask_again)) { _, _ ->
                prefs.edit().putBoolean("bio_declined", true).apply()
            }
            .show()
    }

    private fun enableFingerprint(dir: String, pw: String) {
        bio.enable(
            pw,
            dir,
            onSuccess = { toast(getString(R.string.fingerprint_on)) },
            onFail = { message -> if (message != null) toast(message) },
        )
    }

    private fun showSettings() {
        val dir = currentDir()
        val items = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        if (bio.available()) {
            val enabled = bio.enabledFor(dir)
            items.add(
                getString(if (enabled) R.string.turn_off_fingerprint else R.string.turn_on_fingerprint),
            )
            actions.add {
                if (enabled) {
                    bio.disable()
                    toast(getString(R.string.fingerprint_off))
                } else {
                    askPassphraseThenEnable(dir)
                }
            }
        }
        items.add(getString(R.string.language))
        actions.add { showLanguagePicker { showBrowse() } }
        items.add(getString(R.string.about))
        actions.add { showAbout { showBrowse() } }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.settings))
            .setItems(items.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    private fun askPassphraseThenEnable(dir: String) {
        val field = ui.field("", getString(R.string.passphrase), password = true, ltr = true)
        val holder = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(field, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.confirm_passphrase))
            .setView(holder)
            .setPositiveButton(getString(R.string.continue_button)) { _, _ ->
                val pw = field.text.toString()
                val device = prefs().getString("device", null) ?: "phone"
                // Opening the vault again proves the passphrase is right before it is stored.
                inBackground(
                    work = { NativeVault.unlock(dir, device, pw) },
                    done = {
                        prefs().edit().putBoolean("bio_declined", false).apply()
                        enableFingerprint(dir, pw)
                    },
                )
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    // ----------------------------------------------------------------- unlock

    private fun showUnlock(
        message: String? = null,
        createMode: Boolean? = null,
        dirIn: String? = null,
        deviceIn: String? = null,
    ) {
        onBack = null
        autoPrompt = null
        val prefs = prefs()
        val dir0 = dirIn ?: currentDir()
        val dev0 = deviceIn ?: prefs.getString("device", null) ?: "phone"
        val create = createMode ?: !vaultExists(dir0)
        val bioReady = !create && bio.available() && bio.enabledFor(dir0)

        val folder = ui.field(dir0, getString(R.string.vault_folder), fill = p.bg, ltr = true)
        val device = ui.field(dev0, getString(R.string.device_name), fill = p.bg, ltr = true)
        val pass = ui.field("", getString(R.string.passphrase), password = true, fill = p.bg, ltr = true)
        val pass2 = ui.field("", getString(R.string.repeat_passphrase), password = true, fill = p.bg, ltr = true)
        val buttonLabel = getString(if (create) R.string.create_vault else R.string.unlock)
        var passButton: TextView? = null

        fun submit(pw: String, viaFingerprint: Boolean) {
            val dir = folder.text.toString().trim()
            val dev = device.text.toString().trim()
            if (dir.isEmpty() || dev.isEmpty() || pw.isEmpty()) {
                toast(getString(R.string.fields_required))
                return
            }
            if (needsAllFilesAccess(dir)) {
                toast(getString(R.string.allow_all_files))
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName"),
                    ),
                )
                return
            }
            prefs.edit().putString("dir", dir).putString("device", dev).apply()
            val button = passButton
            button?.text = getString(R.string.working)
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
                    if (!viaFingerprint) offerFingerprint(dir, pw)
                },
            )
        }

        fun fingerprint() {
            val dir = folder.text.toString().trim()
            bio.unlock(
                dir,
                onSecret = { secret -> submit(secret, true) },
                onFail = { m -> if (m != null) showUnlock(m) },
            )
        }

        fun go() {
            val pw = pass.text.toString()
            if (create && pw != pass2.text.toString()) {
                toast(getString(R.string.passphrases_mismatch))
                return
            }
            submit(pw, false)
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
        col.addView(centered(ui.label(getString(R.string.app_name), 28f, bold = true)), ui.lp(top = 16))
        col.addView(
            centered(ui.label(getString(R.string.tagline), 14f, p.muted)),
            ui.lp(top = 4, bottom = 16),
        )
        col.addView(ui.banner(getString(R.string.prerelease_fake)), ui.lp(bottom = 12))
        if (pendingShare != null) {
            col.addView(ui.banner(getString(R.string.unlock_to_save_receipt)), ui.lp(bottom = 12))
        }
        if (message != null) col.addView(ui.banner(message, danger = true), ui.lp(bottom = 12))

        val card = ui.card()
        card.addView(
            ui.label(getString(if (create) R.string.create_your_vault else R.string.welcome_back), 18f, bold = true),
        )
        card.addView(
            ui.label(
                when {
                    create -> getString(R.string.create_hint)
                    bioReady -> getString(R.string.bio_ready_hint)
                    else -> getString(R.string.unlock_hint)
                },
                14f,
                p.muted,
            ),
            ui.lp(top = 4, bottom = 12),
        )
        card.addView(pass, ui.lp())
        if (create) card.addView(pass2, ui.lp(top = 10))

        val advanced = ui.column().apply { visibility = View.GONE }
        advanced.addView(ui.label(getString(R.string.vault_folder), 13f, p.muted), ui.lp(top = 14, bottom = 4))
        advanced.addView(folder, ui.lp())
        advanced.addView(
            ui.label(getString(R.string.device_name_help), 13f, p.muted),
            ui.lp(top = 12, bottom = 4),
        )
        advanced.addView(device, ui.lp())
        card.addView(advanced, ui.lp())
        col.addView(card, ui.lp())

        if (bioReady) {
            col.addView(
                ui.primaryButton(getString(R.string.unlock_with_fingerprint)) { fingerprint() },
                ui.lp(top = 16),
            )
            val b = ui.outlineButton(buttonLabel) { go() }
            passButton = b
            col.addView(b, ui.lp(top = 10))
        } else {
            val b = ui.primaryButton(buttonLabel) { go() }
            passButton = b
            col.addView(b, ui.lp(top = 16))
        }
        col.addView(
            ui.textButton(getString(if (create) R.string.i_have_vault else R.string.create_new_vault)) {
                showUnlock(null, !create, folder.text.toString().trim(), device.text.toString().trim())
            },
            ui.lp(top = 4),
        )
        col.addView(
            ui.textButton(getString(R.string.vault_folder_device)) {
                advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            },
            ui.lp(),
        )
        if (bioReady) {
            col.addView(
                ui.textButton(getString(R.string.turn_off_fingerprint)) {
                    bio.disable()
                    showUnlock()
                },
                ui.lp(),
            )
        }
        col.addView(ui.textButton(getString(R.string.language)) { showLanguagePicker { showUnlock() } }, ui.lp())
        col.addView(ui.textButton(getString(R.string.about)) { showAbout { showUnlock() } }, ui.lp())
        show(scrolled(col))

        autoPrompt = if (bioReady) {
            { fingerprint() }
        } else {
            null
        }
    }

    // --------------------------------------------------------------- language

    /**
     * The language picker. [back] is null on the first run (nothing to go back to) and
     * leads back to the previous screen when the picker is opened later.
     */
    private fun showLanguagePicker(back: (() -> Unit)? = null) {
        onBack = back
        autoPrompt = null

        fun choose(tag: String) {
            if (back != null && tag == Lang.current(this)) {
                back()
                return
            }
            carriedShare = pendingShare
            carriedAt = sharedAt
            Lang.save(this, tag)
            recreate()
        }

        val col = ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }
        if (back != null) {
            val top = ui.row()
            top.addView(ui.pill(backGlyph(), filled = false) { back() }, ui.lp(width = WRAP))
            col.addView(top, ui.lp(bottom = 16))
        }
        col.addView(centered(ui.label(getString(R.string.choose_language), 24f, bold = true)))
        col.addView(
            centered(ui.label(getString(R.string.choose_language_hint), 14f, p.muted)),
            ui.lp(top = 4, bottom = 24),
        )
        val chosen = Lang.saved(this)
        for (tag in Lang.SUPPORTED) {
            val button = if (tag == chosen) {
                ui.primaryButton(Lang.nativeName(tag)) { choose(tag) }
            } else {
                ui.outlineButton(Lang.nativeName(tag)) { choose(tag) }
            }
            col.addView(button, ui.lp(top = 10))
        }
        show(scrolled(col))
    }

    // ------------------------------------------------------------------ about

    @Suppress("DEPRECATION")
    private fun appVersion(): String =
        (try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            null
        }) ?: getString(R.string.unknown)

    private fun showAbout(back: () -> Unit) {
        onBack = back
        autoPrompt = null
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }

        val header = ui.row()
        header.addView(ui.pill(backGlyph(), filled = false) { back() }, ui.lp(width = WRAP, end = 12))
        header.addView(ui.label(getString(R.string.about), 28f, bold = true), ui.lp(width = 0, weight = 1f))
        col.addView(header, ui.lp(bottom = 16))

        col.addView(ui.label(getString(R.string.app_name), 22f, bold = true))
        col.addView(
            ui.label(getString(R.string.version, Lang.isolate(appVersion())), 14f, p.muted),
            ui.lp(bottom = 16),
        )

        val open = ui.card()
        open.addView(ui.label(getString(R.string.about_open_title), 18f, bold = true))
        open.addView(
            ui.label(
                getString(R.string.about_open_text),
                15f,
            ),
            ui.lp(top = 6),
        )
        open.addView(
            ui.primaryButton(getString(R.string.view_source)) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)))
                } catch (e: ActivityNotFoundException) {
                    toast(SOURCE_URL)
                }
            },
            ui.lp(top = 14),
        )
        col.addView(open, ui.lp(bottom = 12))

        val author = ui.card()
        author.addView(ui.label(getString(R.string.about_author_title), 18f, bold = true))
        author.addView(ui.label(Lang.isolate("h-asadkhanipour"), 15f), ui.lp(top = 6))
        author.addView(
            ui.primaryButton(getString(R.string.about_author_github)) {
                val authorUrl = "https://github.com/h-asadkhanipour"
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authorUrl)))
                } catch (e: ActivityNotFoundException) {
                    toast(authorUrl)
                }
            },
            ui.lp(top = 14),
        )
        col.addView(author, ui.lp(bottom = 12))

        val privacy = ui.card()
        privacy.addView(ui.label(getString(R.string.about_private_title), 18f, bold = true))
        privacy.addView(
            ui.label(
                getString(R.string.about_private_text),
                15f,
            ),
            ui.lp(top = 6),
        )
        col.addView(privacy, ui.lp(bottom = 12))

        col.addView(
            ui.banner(getString(R.string.about_prerelease)),
            ui.lp(),
        )
        show(scrolled(col))
    }

    // ------------------------------------------------------------------- home

    private fun header(
        title: String,
        subtitle: String,
        back: (() -> Unit)?,
        userTitle: Boolean = false,
    ): LinearLayout {
        val row = ui.row()
        if (back != null) {
            row.addView(ui.pill(backGlyph(), filled = false) { back() }, ui.lp(width = WRAP, end = 12))
        }
        val titles = ui.column()
        titles.addView(ui.label(title, 28f, bold = true, userText = userTitle))
        titles.addView(ui.label(subtitle, 14f, p.muted))
        row.addView(titles, ui.lp(width = 0, weight = 1f))
        row.addView(ui.pill("⚙", filled = false) { showSettings() }, ui.lp(width = WRAP, end = 8))
        row.addView(ui.pill(getString(R.string.lock_button), filled = false) { lockNow() }, ui.lp(width = WRAP))
        return row
    }

    private fun searchField(onChange: () -> Unit): View {
        val search = ui.field(query, getString(R.string.search_hint))
        search.onChanged {
            query = search.text.toString()
            onChange()
        }
        return search
    }

    private fun showHome(warnings: String) {
        onBack = null
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(110)) }

        val categories = notes.map { it.category }.distinct().size
        val notesText = resources.getQuantityString(R.plurals.notes_count, notes.size, num(notes.size))
        val catsText = resources.getQuantityString(R.plurals.categories_count, categories, num(categories))
        val subtitle = "$notesText · $catsText"
        col.addView(header(getString(R.string.notes_title), subtitle, null), ui.lp(bottom = 12))

        if (warnings.isNotEmpty()) {
            col.addView(
                ui.banner(getString(R.string.files_unreadable, Lang.isolate(warnings))),
                ui.lp(bottom = 12),
            )
        }
        val drafts = notes.count { it.category == DRAFT_CATEGORY }
        if (drafts > 0) {
            val text = resources.getQuantityString(R.plurals.drafts_banner, drafts, num(drafts))
            col.addView(ui.banner(text), ui.lp(bottom = 12))
        }
        if (notes.any { it.conflict }) {
            col.addView(
                ui.banner(getString(R.string.conflict_home_banner)),
                ui.lp(bottom = 12),
            )
        }

        col.addView(
            ui.outlineButton(getString(R.string.new_category_button)) { askNewCategory() },
            ui.lp(bottom = 12),
        )
        if (notes.isNotEmpty()) col.addView(searchField { fillHome() }, ui.lp(bottom = 12))

        host = ui.column()
        col.addView(host, ui.lp())
        fillHome()
        show(screen(col) { showEditor(null, FAST_CATEGORY, "", "") })
    }

    /** Writes the reserved settings note (creates it the first time). Call off the UI thread. */
    private fun writeSettings(s: HomeSettings) {
        val row = settingsRow
        if (row == null) {
            val id = NativeVault.add(SETTINGS_CATEGORY, "settings", s.toBody())
            settingsRow = NoteRow(id, SETTINGS_CATEGORY, "settings", false)
        } else {
            NativeVault.edit(row.id, SETTINGS_CATEGORY, row.title, s.toBody())
        }
        homeSettings = s
    }

    private fun askPin(category: String) {
        val pinned = homeSettings.isPinned(category)
        val label = getString(if (pinned) R.string.unpin_tile else R.string.pin_tile)
        AlertDialog.Builder(this)
            .setItems(arrayOf(label)) { _, _ ->
                val s = homeSettings.withPin(category, !pinned)
                inBackground(
                    work = {
                        writeSettings(s)
                        Unit
                    },
                    onFail = { },
                    done = { showHome("") },
                )
            }
            .show()
    }

    private fun fillHome() {
        host.removeAllViews()
        val q = query.trim().lowercase()
        if (q.isNotEmpty()) {
            val hits = notes.filter {
                it.title.lowercase().contains(q) || it.category.lowercase().contains(q)
            }
            if (hits.isEmpty()) {
                host.addView(
                    ui.emptyState(getString(R.string.no_match_title), getString(R.string.no_match_hint)),
                    ui.lp(top = 24),
                )
            } else {
                for (n in hits) host.addView(noteCard(n, true, null), ui.lp(bottom = 10))
            }
            return
        }

        // The Drafts tile comes first, then the categories in alphabetical order.
        val groups = LinkedHashMap<String, List<NoteRow>>()
        for ((k, v) in notes.groupBy { it.category }) {
            if (!isDebtCategory(k) && !isPeopleCategory(k)) groups[k] = v
        }
        for (c in homeSettings.categories) {
            if (groups.keys.none { it.equals(c, ignoreCase = true) }) groups[c] = emptyList()
        }
        groups[DEBT_CATEGORY] = notes.filter { isDebtCategory(it.category) }
        groups[PEOPLE_CATEGORY] = notes.filter { isPeopleCategory(it.category) }
        val entries = groups.entries.sortedWith(
            compareBy(
                { homeSettings.pinIndex(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } },
                { it.key != DRAFT_CATEGORY },
                { it.key.lowercase() },
            ),
        )
        var i = 0
        while (i < entries.size) {
            val line = ui.row()
            for (j in 0..1) {
                val e = entries.getOrNull(i + j)
                val start = if (j == 1) 6 else 0
                val end = if (j == 0) 6 else 0
                val params = ui.lp(width = 0, height = dp(132), start = start, end = end, weight = 1f)
                if (e == null) {
                    line.addView(View(this), params)
                } else {
                    val category = e.key
                    val tileView = ui.tile(
                        category,
                        e.value.size,
                        e.value.count { it.conflict },
                        displayName = when {
                            category == DRAFT_CATEGORY -> displayCategory(category)
                            isDebtCategory(category) -> getString(R.string.bd_title)
                            isPeopleCategory(category) -> getString(R.string.pd_title)
                            else -> null
                        },
                        pinned = homeSettings.isPinned(category),
                    ) {
                        when {
                            isDebtCategory(category) -> debts.showList()
                            isPeopleCategory(category) -> people.showList()
                            else -> {
                                openCategory = category
                                query = ""
                                showBrowse()
                            }
                        }
                    }
                    tileView.setOnLongClickListener {
                        askPin(category)
                        true
                    }
                    line.addView(tileView, params)
                }
            }
            host.addView(line, ui.lp(bottom = 12))
            i += 2
        }
    }

    // --------------------------------------------------------------- category

    private fun showCategory(warnings: String) {
        val cat = openCategory
        if (cat == null) {
            showHome(warnings)
            return
        }
        onBack = { goHome() }
        amountInfo = null
        val inCat = notes.filter { it.category == cat }
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(110)) }

        val subtitle = resources.getQuantityString(R.plurals.notes_count, inCat.size, num(inCat.size))
        col.addView(
            header(displayCategory(cat), subtitle, { goHome() }, userTitle = cat != DRAFT_CATEGORY),
            ui.lp(bottom = 12),
        )

        if (warnings.isNotEmpty()) {
            col.addView(
                ui.banner(getString(R.string.files_unreadable, Lang.isolate(warnings))),
                ui.lp(bottom = 12),
            )
        }
        if (cat == DRAFT_CATEGORY) {
            col.addView(
                ui.banner(getString(R.string.drafts_category_banner)),
                ui.lp(bottom = 12),
            )
        }
        if (inCat.any { it.conflict }) {
            col.addView(
                ui.banner(getString(R.string.conflict_category_banner)),
                ui.lp(bottom = 12),
            )
        }
        col.addView(
            ui.outlineButton(getString(R.string.export_category)) {
                askExport("category-" + safeName(cat, "category")) {
                    buildCategoryLines(this, cat, loadCategoryItems(cat, inCat), isMoneyCategory(cat))
                }
            },
            ui.lp(bottom = 12),
        )
        col.addView(searchField { fillCategory(inCat) }, ui.lp(bottom = 12))

        host = ui.column()
        col.addView(host, ui.lp())
        fillCategory(inCat)
        show(screen(col) { showEditor(null, if (cat == DRAFT_CATEGORY) "" else cat, "", "") })
        if (isMoneyCategory(cat)) loadAmounts(inCat, screenId)
    }

    /** Reads the amount of every note of a money category, off the UI thread. */
    private fun loadAmounts(inCat: List<NoteRow>, token: Int) {
        val ids = inCat.filter { !it.conflict }.map { it.id }
        Thread {
            val found = HashMap<String, BigDecimal>()
            try {
                for (id in ids) {
                    val versions = NativeVault.show(id)
                    if (versions.size == 1 && !versions[0].deleted) {
                        val amount = parseAmount(splitAmount(splitCard(versions[0].body).rest).amount)
                        if (amount != null) found[id] = amount
                    }
                }
            } catch (e: Exception) {
                // The vault was locked while reading; the unlock screen is already showing.
                return@Thread
            }
            runOnUiThread {
                if (token == screenId) {
                    amountInfo = AmountInfo(found)
                    fillCategory(inCat)
                }
            }
        }.start()
    }

    private fun fillCategory(inCat: List<NoteRow>) {
        host.removeAllViews()
        val q = query.trim().lowercase()
        val visible = inCat.filter { q.isEmpty() || it.title.lowercase().contains(q) }
        val money = openCategory?.let { isMoneyCategory(it) } == true
        if (money) host.addView(totalCard(visible, q.isNotEmpty()), ui.lp(bottom = 12))
        if (visible.isEmpty()) {
            host.addView(
                ui.emptyState(getString(R.string.no_match_title), getString(R.string.no_match_hint)),
                ui.lp(top = 12),
            )
            return
        }
        for (n in visible) {
            val amount = if (money) amountInfo?.amounts?.get(n.id) else null
            host.addView(noteCard(n, false, amount), ui.lp(bottom = 10))
        }
    }

    private fun totalCard(visible: List<NoteRow>, filtered: Boolean): View {
        val card = ui.card()
        card.addView(
            ui.label(getString(if (filtered) R.string.total_matching else R.string.total), 13f, p.muted),
        )
        val info = amountInfo
        if (info == null) {
            card.addView(ui.label(getString(R.string.adding_up), 16f, p.muted), ui.lp(top = 4))
            return card
        }
        var total = BigDecimal.ZERO
        var counted = 0
        for (n in visible) {
            val amount = info.amounts[n.id]
            if (amount != null) {
                total = total.add(amount)
                counted++
            }
        }
        card.addView(
            ui.label(formatAmount(total, Lang.current(this)), 30f, p.primary, bold = true),
            ui.lp(top = 4),
        )
        val without = visible.size - counted
        if (without > 0) {
            card.addView(
                ui.label(
                    getString(R.string.not_counted, num(without), num(visible.size)),
                    13f,
                    p.muted,
                ),
                ui.lp(top = 4),
            )
        }
        return card
    }

    private fun noteCard(n: NoteRow, withCategory: Boolean, amount: BigDecimal?): View {
        val card = ui.card()
        if (withCategory || n.conflict) {
            val top = ui.row()
            if (withCategory) {
                top.addView(
                    ui.badge(displayCategory(n.category), p.accentFor(n.category), userText = true),
                    ui.lp(width = WRAP),
                )
            }
            if (n.conflict) {
                top.addView(
                    ui.badge(getString(R.string.conflict), p.danger, p.danger),
                    ui.lp(width = WRAP, start = if (withCategory) 8 else 0),
                )
            }
            card.addView(top, ui.lp(bottom = 8))
        }
        val line = ui.row()
        line.addView(ui.label(n.title, 17f, bold = true, userText = true), ui.lp(width = 0, weight = 1f))
        if (amount != null) {
            line.addView(
                ui.label(formatAmount(amount, Lang.current(this)), 17f, p.primary, bold = true),
                ui.lp(width = WRAP, start = 12),
            )
        }
        card.addView(line, ui.lp())
        card.setOnClickListener { showNote(n.id) }
        ui.ripple(card, 16)
        return card
    }

    private fun showNote(id: String) {
        val versions = try {
            NativeVault.show(id)
        } catch (e: VaultException) {
            toast(e.message?.let { m -> friendlyMessage(this, m) } ?: getString(R.string.could_not_read_note))
            return
        }
        if (versions.size == 1 && !versions[0].deleted) {
            val v = versions[0]
            if (isPeopleCategory(v.category)) {
                people.openById(id)
            } else if (isDebtCategory(v.category)) {
                debts.openById(id)
            } else if (v.category == DRAFT_CATEGORY) {
                openDraft(id, v)
            } else {
                showEditor(id, v.category, v.title, v.body)
            }
        } else {
            showConflict(id, versions)
        }
    }

    /** Opens a draft in the editor as a new note. Saving it removes the draft. */
    private fun openDraft(id: String, v: Version) {
        val nl = v.body.indexOf('\n')
        val first = if (nl < 0) v.body else v.body.substring(0, nl)
        val hasHeader = first.startsWith(DRAFT_HEADER)
        val category = if (hasHeader) first.substring(DRAFT_HEADER.length).trim() else ""
        val body = when {
            !hasHeader -> v.body
            nl < 0 -> ""
            else -> v.body.substring(nl + 1)
        }
        val title = if (v.title == UNTITLED) "" else v.title
        if (isDebtCategory(category)) {
            debts.openDraft(id, title, body)
            return
        }
        showEditor(null, category, title, body, id)
    }

    // ----------------------------------------------------------------- editor

    /**
     * [id] is the note being edited, or null for a new note. [draft] is the id of the
     * draft note this editor was opened from, if any.
     * [fromShare] is true when the text came from another app, so leaving the editor
     * without saving still keeps it as a draft.
     */
    private fun showEditor(
        id: String?,
        category: String,
        title: String,
        body: String,
        draft: String? = null,
        fromShare: Boolean = false,
    ) {
        val cardSplit = splitCard(body)
        val split = splitAmount(cardSplit.rest)
        val cat = ui.field(category, getString(R.string.field_category))
        val ttl = ui.field(title, getString(R.string.field_title))
        val amt = ui.field(split.amount, getString(R.string.hint_amount), ltr = true, groupAmount = true)
        val bod = ui.field(split.text, getString(R.string.hint_note), multiline = true)

        // Debit card number: only shown for the cards category, always ASCII digits as 4 groups of 4.
        val cardField = ui.field(cardSplit.card, "1234 5678 9012 3456", ltr = true)
        attachCardFormatting(cardField)
        val cardBox = ui.column()
        cardBox.addView(ui.label(getString(R.string.field_card_number), 13f, p.muted), ui.lp(bottom = 4))
        cardBox.addView(cardField, ui.lp(bottom = 16))

        // The amount field only appears for money categories such as expenses and rent.
        val amtBox = ui.column()
        amtBox.addView(ui.label(getString(R.string.field_amount), 13f, p.muted), ui.lp(bottom = 4))
        amtBox.addView(amt, ui.lp(bottom = 16))

        // A new receipt can also be recorded in the account of a person.
        var personOn = false
        var personKind = 0
        val personName = ui.field("", getString(R.string.pd_person_name))
        val kindRow = ui.column()
        fun paintKinds() {
            kindRow.removeAllViews()
            kindRow.addView(
                ui.chip(getString(R.string.pd_kind_paid_to), personKind == 0, p.primary) {
                    personKind = 0
                    paintKinds()
                },
                ui.lp(width = WRAP, bottom = 8),
            )
            kindRow.addView(
                ui.chip(getString(R.string.pd_kind_paid_for), personKind == 1, p.primary) {
                    personKind = 1
                    paintKinds()
                },
                ui.lp(width = WRAP),
            )
        }
        paintKinds()
        val personDetails = ui.column().apply { visibility = View.GONE }
        personDetails.addView(personName, ui.lp(bottom = 12))
        personDetails.addView(kindRow, ui.lp())
        val personSwitch = android.widget.Switch(this).apply {
            text = getString(R.string.pd_switch)
            setTextColor(p.text)
            setOnCheckedChangeListener { _, on ->
                personOn = on
                personDetails.visibility = if (on) View.VISIBLE else View.GONE
            }
        }
        val personBox = ui.column()
        personBox.addView(personSwitch, ui.lp(bottom = 12))
        personBox.addView(personDetails, ui.lp(bottom = 8))
        amtBox.addView(personBox, ui.lp())
        fun syncPerson() {
            personBox.visibility =
                if (id == null && isReceiptCategory(cat.text.toString())) View.VISIBLE else View.GONE
        }
        syncPerson()
        cat.onChanged { syncPerson() }
        fun syncAmount() {
            amtBox.visibility = if (isMoneyCategory(cat.text.toString())) View.VISIBLE else View.GONE
            cardBox.visibility = if (isCardCategory(cat.text.toString())) View.VISIBLE else View.GONE
        }
        syncAmount()

        // Receipts of payments made for other people get hints that fit them.
        fun syncHints() {
            val receipt = isReceiptCategory(cat.text.toString())
            ttl.hint = getString(if (receipt) R.string.hint_title_receipt else R.string.field_title)
            bod.hint = getString(if (receipt) R.string.hint_note_receipt else R.string.hint_note)
        }
        syncHints()

        // ---- drafts (new notes only)
        var draftId: String? = draft
        var saved = false

        fun sig(): String = listOf(
            cat.text.toString(),
            ttl.text.toString(),
            amt.text.toString().trim(),
            bod.text.toString(),
            cardDigits(cardField.text.toString()),
        ).joinToString("\u0000")

        // Text that came from another app counts as unsaved, so it is kept as a draft.
        var lastDraft = if (fromShare) "" else sig()

        fun flushDraft() {
            if (id != null || saved) return
            val now = sig()
            if (now == lastDraft) return
            val t = ttl.text.toString().trim()
            val a = normalizeAmount(amt.text.toString())
            val b = bod.text.toString()
            val cardNow = cardDigits(cardField.text.toString())
            try {
                val current = draftId
                if (t.isEmpty() && a.isEmpty() && b.isBlank() && cardNow.isEmpty()) {
                    // Everything was erased: nothing is worth keeping.
                    if (current != null) NativeVault.delete(current)
                    draftId = null
                } else {
                    val text = DRAFT_HEADER + cat.text.toString().trim() + "\n" + joinCard(cardNow, joinAmount(a, b))
                    val name = t.ifEmpty { UNTITLED }
                    if (current == null) {
                        draftId = NativeVault.add(DRAFT_CATEGORY, name, text)
                    } else {
                        NativeVault.edit(current, DRAFT_CATEGORY, name, text)
                    }
                }
                lastDraft = now
            } catch (e: Exception) {
                // The vault is locked, or the draft is in conflict: the draft is not updated.
            }
        }

        val tick = Runnable { flushDraft() }
        fun schedule() {
            if (id != null) return
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, DRAFT_DELAY_MS)
        }

        cat.onChanged {
            syncAmount()
            syncHints()
            schedule()
        }
        ttl.onChanged { schedule() }
        amt.onChanged { schedule() }
        bod.onChanged { schedule() }
        // The shared text is saved as a draft soon, even if nothing more is typed.
        if (fromShare) schedule()

        fun changed(): Boolean =
            fromShare ||
                cat.text.toString() != category ||
                ttl.text.toString() != title ||
                normalizeAmount(amt.text.toString()) != normalizeAmount(split.amount) ||
                bod.text.toString() != split.text ||
                cardDigits(cardField.text.toString()) != cardDigits(cardSplit.card)

        fun leave() {
            if (!changed()) {
                showBrowse()
                return
            }
            val dialog = AlertDialog.Builder(this)
            if (id == null) {
                dialog.setMessage(getString(R.string.keep_draft_message))
                dialog.setPositiveButton(getString(R.string.keep_draft)) { _, _ ->
                    flushDraft()
                    showBrowse()
                }
                dialog.setNegativeButton(getString(R.string.discard)) { _, _ ->
                    saved = true
                    draftId?.let { d -> runCatching { NativeVault.delete(d) } }
                    showBrowse()
                }
                dialog.setNeutralButton(getString(R.string.keep_editing), null)
            } else {
                dialog.setMessage(getString(R.string.discard_changes_message))
                dialog.setPositiveButton(getString(R.string.discard)) { _, _ -> showBrowse() }
                dialog.setNegativeButton(getString(R.string.keep_editing), null)
            }
            dialog.show()
        }

        fun save() {
            val c = cat.text.toString().trim()
            val t = ttl.text.toString().trim()
            val a = normalizeAmount(amt.text.toString())
            val b = joinCard(cardField.text.toString(), joinAmount(a, bod.text.toString()))
            if (c.isEmpty() || t.isEmpty()) {
                toast(getString(R.string.category_title_required))
                return
            }
            if (c.equals(DRAFT_CATEGORY, ignoreCase = true)) {
                toast(getString(R.string.reserved_draft_choose, Lang.isolate(DRAFT_CATEGORY)))
                return
            }
            if (isDebtCategory(c)) {
                toast(getString(R.string.bd_reserved, Lang.isolate(DEBT_CATEGORY)))
                return
            }
            if (isPeopleCategory(c)) {
                toast(getString(R.string.pd_reserved, Lang.isolate(PEOPLE_CATEGORY)))
                return
            }
            if (isSettingsCategory(c)) {
                toast(getString(R.string.reserved_settings, Lang.isolate(SETTINGS_CATEGORY)))
                return
            }
            if (isMoneyCategory(c) && a.isNotEmpty() && parseAmount(a) == null) {
                toast(getString(R.string.amount_invalid, num(125000)))
                return
            }
            val usePerson = id == null && personOn && isReceiptCategory(c)
            val personAmount = if (usePerson) parseAmount(a) else null
            val personNameText = personName.text.toString().trim()
            val personWay = if (personKind == 0) Way.OWE else Way.OWED
            val personIsDebt = personKind != 0
            if (usePerson) {
                if (personNameText.isEmpty()) {
                    toast(getString(R.string.pd_err_name))
                    return
                }
                if (personAmount == null || personAmount.signum() <= 0) {
                    toast(getString(R.string.pd_err_person_amount))
                    return
                }
            }
            saved = true
            inBackground(
                work = {
                    if (id == null) NativeVault.add(c, t, b) else NativeVault.edit(id, c, t, b)
                    if (usePerson && personAmount != null) {
                        recordPersonEntry(personNameText, personWay, personIsDebt, personAmount, t)
                    }
                    if (homeSettings.categories.none { it.equals(c, ignoreCase = true) }) {
                        writeSettings(homeSettings.withCategory(c))
                    }
                    Unit
                },
                onFail = { saved = false },
                done = {
                    // The note is safe now, so its draft is no longer needed.
                    draftId?.let { d -> runCatching { NativeVault.delete(d) } }
                    openCategory = c
                    openList("")
                },
            )
        }

        onBack = { leave() }

        val heading = when {
            id != null -> getString(R.string.edit_note)
            draft != null -> getString(R.string.draft)
            else -> getString(R.string.new_note)
        }

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val header = ui.row()
        header.addView(ui.pill(getString(R.string.back), filled = false) { leave() }, ui.lp(width = WRAP))
        header.addView(View(this), ui.lp(width = 0, height = 1, weight = 1f))
        header.addView(ui.pill(getString(R.string.save), filled = true) { save() }, ui.lp(width = WRAP))
        col.addView(header, ui.lp(bottom = 16))
        col.addView(ui.label(heading, 28f, bold = true), ui.lp(bottom = 16))

        col.addView(ui.label(getString(R.string.field_category), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(cat, ui.lp())

        val suggestions = (resources.getStringArray(R.array.suggested_categories).toList() + notes.map { it.category })
            .filter { it.isNotEmpty() && it != DRAFT_CATEGORY && !isDebtCategory(it) && !isPeopleCategory(it) }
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

        col.addView(ui.label(getString(R.string.field_title), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(ttl, ui.lp(bottom = 16))
        col.addView(cardBox, ui.lp())
        col.addView(amtBox, ui.lp())
        col.addView(ui.label(getString(R.string.field_note), 13f, p.muted), ui.lp(bottom = 4))
        col.addView(bod, ui.lp())

        if (id != null) {
            col.addView(
                ui.outlineButton(getString(R.string.export_note)) {
                    // Exports what is on the screen now, including edits not saved yet.
                    val item = ExportItem(
                        cat.text.toString().trim(),
                        ttl.text.toString().trim(),
                        amt.text.toString().trim(),
                        bod.text.toString(),
                        null,
                    )
                    val lines = buildNoteLines(this, item)
                    askExport(safeName(item.title)) { lines }
                },
                ui.lp(top = 24),
            )
            col.addView(
                ui.dangerButton(getString(R.string.delete_note)) { confirmDelete(id) },
                ui.lp(top = 12),
            )
        }
        if (draft != null) {
            col.addView(
                ui.dangerButton(getString(R.string.delete_draft)) {
                    AlertDialog.Builder(this)
                        .setMessage(getString(R.string.delete_draft_confirm))
                        .setPositiveButton(getString(R.string.delete)) { _, _ ->
                            val d = draftId
                            saved = true
                            if (d != null) {
                                inBackground(
                                    work = { NativeVault.delete(d) },
                                    onFail = { saved = false },
                                    done = { openList("") },
                                )
                            } else {
                                openList("")
                            }
                        }
                        .setNegativeButton(getString(R.string.cancel), null)
                        .show()
                },
                ui.lp(top = 24),
            )
        }
        show(scrolled(col))
        // Set after show(), which clears it: leaving the screen saves the draft first.
        if (id == null) editorFlush = { flushDraft() }
    }

    private fun confirmDelete(id: String) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_note_confirm))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                inBackground(work = { NativeVault.delete(id) }, done = { openList("") })
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    // --------------------------------------------------------------- conflict

    internal fun showConflict(id: String, versions: List<Version>) {
        onBack = { showBrowse() }
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val header = ui.row()
        header.addView(ui.pill(getString(R.string.back), filled = false) { showBrowse() }, ui.lp(width = WRAP))
        col.addView(header, ui.lp(bottom = 16))
        col.addView(ui.label(getString(R.string.conflict_title), 28f, bold = true))
        col.addView(
            ui.banner(
                getString(R.string.conflict_explain),
            ),
            ui.lp(top = 12, bottom = 12),
        )
        for (v in versions) {
            val card = ui.card()
            val counter = Lang.localizeDigits(v.counter.toString(), Lang.current(this))
            card.addView(
                ui.label(getString(R.string.version_edit, Lang.isolate(v.id.take(8)), counter), 13f, p.muted),
            )
            val content = if (v.deleted) getString(R.string.deleted_marker) else "${v.category} · ${v.title}\n\n${v.body}"
            card.addView(ui.label(content, 16f, userText = true), ui.lp(top = 8, bottom = 12))
            card.addView(
                ui.primaryButton(getString(R.string.keep_this_version)) {
                    inBackground(work = { NativeVault.resolve(id, v.id) }, done = { openList("") })
                },
            )
            col.addView(card, ui.lp(bottom = 12))
        }
        show(scrolled(col))
    }
}
