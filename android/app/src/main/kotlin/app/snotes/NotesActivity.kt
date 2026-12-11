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

    private lateinit var p: Palette
    private lateinit var ui: Ui
    private lateinit var bio: Biometric
    private lateinit var host: LinearLayout

    private val handler = Handler(Looper.getMainLooper())

    private var busy = false
    private var onBack: (() -> Unit)? = null
    private var autoPrompt: (() -> Unit)? = null

    // Saves the draft of the editor that is on screen (new notes only).
    private var editorFlush: (() -> Unit)? = null

    private var notes: List<NoteRow> = emptyList()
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

    /** A whole number for display: Persian digits when the app language is Persian. */
    private fun num(n: Int): String = Lang.localizeDigits(n.toString(), Lang.current(this))

    private fun prefs() = getSharedPreferences("snotes", Context.MODE_PRIVATE)

    private fun currentDir(): String =
        prefs().getString("dir", null) ?: File(filesDir, "vault").absolutePath

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    private fun show(view: View) {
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

    private fun scrolled(content: View): ScrollView = ScrollView(this).apply {
        setBackgroundColor(p.bg)
        isFillViewport = true
        addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    /** A scrolling screen with the round "+" button in the corner. */
    private fun screen(col: LinearLayout, fabAction: () -> Unit): FrameLayout {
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
                        toast(it.message ?: getString(R.string.something_went_wrong))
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
            showUnlock(e.message)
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
        if (cat != null && notes.any { it.category == cat }) {
            showCategory(warnings)
        } else {
            openCategory = null
            showHome(warnings)
        }
    }

    private fun goHome() {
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
        val field = ui.field("", getString(R.string.passphrase), password = true)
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

        val folder = ui.field(dir0, "Vault folder", fill = p.bg)
        val device = ui.field(dev0, "Device name", fill = p.bg)
        val pass = ui.field("", "Passphrase", password = true, fill = p.bg)
        val pass2 = ui.field("", "Repeat passphrase", password = true, fill = p.bg)
        val buttonLabel = if (create) "Create vault" else "Unlock"
        var passButton: TextView? = null

        fun submit(pw: String, viaFingerprint: Boolean) {
            val dir = folder.text.toString().trim()
            val dev = device.text.toString().trim()
            if (dir.isEmpty() || dev.isEmpty() || pw.isEmpty()) {
                toast("Folder, device name and passphrase are all required")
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
            val button = passButton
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
                toast("The two passphrases do not match")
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
        col.addView(centered(ui.label("Secure Notes", 28f, bold = true)), ui.lp(top = 16))
        col.addView(
            centered(ui.label("Your notes, encrypted on this device.", 14f, p.muted)),
            ui.lp(top = 4, bottom = 16),
        )
        col.addView(ui.banner("Pre-release software: use fake data only."), ui.lp(bottom = 12))
        if (pendingShare != null) {
            col.addView(ui.banner("Unlock to save the shared receipt."), ui.lp(bottom = 12))
        }
        if (message != null) col.addView(ui.banner(message, danger = true), ui.lp(bottom = 12))

        val card = ui.card()
        card.addView(ui.label(if (create) "Create your vault" else "Welcome back", 18f, bold = true))
        card.addView(
            ui.label(
                when {
                    create -> "Choose a long passphrase. It cannot be recovered if you forget it."
                    bioReady -> "Use your fingerprint, or enter your passphrase."
                    else -> "Enter your passphrase to unlock your notes."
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

        if (bioReady) {
            col.addView(ui.primaryButton("👆  Unlock with fingerprint") { fingerprint() }, ui.lp(top = 16))
            val b = ui.outlineButton(buttonLabel) { go() }
            passButton = b
            col.addView(b, ui.lp(top = 10))
        } else {
            val b = ui.primaryButton(buttonLabel) { go() }
            passButton = b
            col.addView(b, ui.lp(top = 16))
        }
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
        if (bioReady) {
            col.addView(
                ui.textButton("Turn off fingerprint unlock") {
                    bio.disable()
                    showUnlock()
                },
                ui.lp(),
            )
        }
        col.addView(ui.textButton(getString(R.string.language)) { showLanguagePicker { showUnlock() } }, ui.lp())
        col.addView(ui.textButton("About") { showAbout { showUnlock() } }, ui.lp())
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
            top.addView(ui.pill("‹", filled = false) { back() }, ui.lp(width = WRAP))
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
        }) ?: "unknown"

    private fun showAbout(back: () -> Unit) {
        onBack = back
        autoPrompt = null
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }

        val header = ui.row()
        header.addView(ui.pill("‹", filled = false) { back() }, ui.lp(width = WRAP, end = 12))
        header.addView(ui.label("About", 28f, bold = true), ui.lp(width = 0, weight = 1f))
        col.addView(header, ui.lp(bottom = 16))

        col.addView(ui.label("Secure Notes", 22f, bold = true))
        col.addView(ui.label("Version ${appVersion()}", 14f, p.muted), ui.lp(bottom = 16))

        val open = ui.card()
        open.addView(ui.label("Open source and free to use", 18f, bold = true))
        open.addView(
            ui.label(
                "Secure Notes is free, and its source code is open. It is released under the " +
                    "MIT licence: anyone may use, copy, change and share it at no cost.",
                15f,
            ),
            ui.lp(top = 6),
        )
        open.addView(
            ui.primaryButton("View the source code") {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)))
                } catch (e: ActivityNotFoundException) {
                    toast(SOURCE_URL)
                }
            },
            ui.lp(top = 14),
        )
        col.addView(open, ui.lp(bottom = 12))

        val privacy = ui.card()
        privacy.addView(ui.label("Private by design", 18f, bold = true))
        privacy.addView(
            ui.label(
                "• Your notes are encrypted on this phone with Argon2id and XChaCha20-Poly1305.\n" +
                    "• The app has no internet permission. It never sends your notes anywhere, " +
                    "and it has no ads, no tracking and no accounts.\n" +
                    "• Syncing is done by a separate app of your choice, such as Syncthing, " +
                    "which only copies the encrypted files.\n" +
                    "• Files you export as text or PDF are not encrypted.",
                15f,
            ),
            ui.lp(top = 6),
        )
        col.addView(privacy, ui.lp(bottom = 12))

        col.addView(
            ui.banner("Pre-release software. It has not been reviewed by a security expert yet. Use fake data only."),
            ui.lp(),
        )
        show(scrolled(col))
    }

    // ------------------------------------------------------------------- home

    private fun header(title: String, subtitle: String, back: (() -> Unit)?): LinearLayout {
        val row = ui.row()
        if (back != null) {
            row.addView(ui.pill("‹", filled = false) { back() }, ui.lp(width = WRAP, end = 12))
        }
        val titles = ui.column()
        titles.addView(ui.label(title, 28f, bold = true))
        titles.addView(ui.label(subtitle, 14f, p.muted))
        row.addView(titles, ui.lp(width = 0, weight = 1f))
        row.addView(ui.pill("⚙", filled = false) { showSettings() }, ui.lp(width = WRAP, end = 8))
        row.addView(ui.pill("🔒 Lock", filled = false) { lockNow() }, ui.lp(width = WRAP))
        return row
    }

    private fun searchField(onChange: () -> Unit): View {
        val search = ui.field(query, "Search titles and categories")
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
        val subtitle = "${notes.size} ${if (notes.size == 1) "note" else "notes"} · " +
            "$categories ${if (categories == 1) "category" else "categories"}"
        col.addView(header("Notes", subtitle, null), ui.lp(bottom = 12))

        if (warnings.isNotEmpty()) {
            col.addView(ui.banner("Some files could not be read:\n$warnings"), ui.lp(bottom = 12))
        }
        val drafts = notes.count { it.category == DRAFT_CATEGORY }
        if (drafts > 0) {
            val text = if (drafts == 1) {
                "You have 1 unsaved draft. Open the Drafts tile to continue it."
            } else {
                "You have $drafts unsaved drafts. Open the Drafts tile to continue them."
            }
            col.addView(ui.banner(text), ui.lp(bottom = 12))
        }
        if (notes.any { it.conflict }) {
            col.addView(
                ui.banner("Some notes were edited on two devices. Open a tile marked CONFLICT to choose which version to keep."),
                ui.lp(bottom = 12),
            )
        }
        col.addView(ui.outlineButton("＋  New category") { askNewCategory() }, ui.lp(bottom = 12))
        if (notes.isNotEmpty()) col.addView(searchField { fillHome() }, ui.lp(bottom = 12))

        host = ui.column()
        col.addView(host, ui.lp())
        fillHome()
        show(screen(col) { showEditor(null, "", "", "") })
    }

    private fun fillHome() {
        host.removeAllViews()
        if (notes.isEmpty()) {
            host.addView(ui.emptyState("No notes yet", "Tap + to write your first note."), ui.lp(top = 24))
            return
        }
        val q = query.trim().lowercase()
        if (q.isNotEmpty()) {
            val hits = notes.filter {
                it.title.lowercase().contains(q) || it.category.lowercase().contains(q)
            }
            if (hits.isEmpty()) {
                host.addView(
                    ui.emptyState("No matching notes", "Try a different search."),
                    ui.lp(top = 24),
                )
            } else {
                for (n in hits) host.addView(noteCard(n, true, null), ui.lp(bottom = 10))
            }
            return
        }

        // The Drafts tile comes first, then the categories in alphabetical order.
        val entries = notes.groupBy { it.category }.entries
            .sortedWith(compareBy({ it.key != DRAFT_CATEGORY }, { it.key.lowercase() }))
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
                    line.addView(
                        ui.tile(category, e.value.size, e.value.count { it.conflict }) {
                            openCategory = category
                            query = ""
                            showBrowse()
                        },
                        params,
                    )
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

        val subtitle = if (inCat.size == 1) "1 note" else "${inCat.size} notes"
        col.addView(header(cat.ifEmpty { "uncategorized" }, subtitle, { goHome() }), ui.lp(bottom = 12))

        if (warnings.isNotEmpty()) {
            col.addView(ui.banner("Some files could not be read:\n$warnings"), ui.lp(bottom = 12))
        }
        if (cat == DRAFT_CATEGORY) {
            col.addView(
                ui.banner("Drafts are notes you did not save. Open one to continue it."),
                ui.lp(bottom = 12),
            )
        }
        if (inCat.any { it.conflict }) {
            col.addView(
                ui.banner("Open a note marked CONFLICT to choose which version to keep."),
                ui.lp(bottom = 12),
            )
        }
        col.addView(
            ui.outlineButton("Export this category (PDF / text)") {
                askExport("category-" + safeName(cat, "category")) {
                    buildCategoryLines(cat, loadCategoryItems(cat, inCat), isMoneyCategory(cat))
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
                        val amount = parseAmount(splitAmount(versions[0].body).amount)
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
            host.addView(ui.emptyState("No matching notes", "Try a different search."), ui.lp(top = 12))
            return
        }
        for (n in visible) {
            val amount = if (money) amountInfo?.amounts?.get(n.id) else null
            host.addView(noteCard(n, false, amount), ui.lp(bottom = 10))
        }
    }

    private fun totalCard(visible: List<NoteRow>, filtered: Boolean): View {
        val card = ui.card()
        card.addView(ui.label(if (filtered) "Total of matching notes" else "Total", 13f, p.muted))
        val info = amountInfo
        if (info == null) {
            card.addView(ui.label("Adding up…", 16f, p.muted), ui.lp(top = 4))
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
        card.addView(ui.label(formatAmount(total), 30f, p.primary, bold = true), ui.lp(top = 4))
        val without = visible.size - counted
        if (without > 0) {
            card.addView(
                ui.label(
                    "$without of ${visible.size} notes are not counted (no amount, or in conflict).",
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
                    ui.badge(n.category.ifEmpty { "uncategorized" }, p.accentFor(n.category)),
                    ui.lp(width = WRAP),
                )
            }
            if (n.conflict) {
                top.addView(
                    ui.badge("CONFLICT", p.danger, p.danger),
                    ui.lp(width = WRAP, start = if (withCategory) 8 else 0),
                )
            }
            card.addView(top, ui.lp(bottom = 8))
        }
        val line = ui.row()
        line.addView(ui.label(n.title, 17f, bold = true), ui.lp(width = 0, weight = 1f))
        if (amount != null) {
            line.addView(
                ui.label(formatAmount(amount), 17f, p.primary, bold = true),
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
            toast(e.message ?: "Could not read the note")
            return
        }
        if (versions.size == 1 && !versions[0].deleted) {
            val v = versions[0]
            if (v.category == DRAFT_CATEGORY) {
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
        val split = splitAmount(body)
        val cat = ui.field(category, "Category")
        val ttl = ui.field(title, "Title")
        val amt = ui.field(split.amount, "Amount (numbers only)")
        val bod = ui.field(split.text, "Write your note…", multiline = true)

        // The amount field only appears for money categories such as expenses and rent.
        val amtBox = ui.column()
        amtBox.addView(ui.label("Amount", 13f, p.muted), ui.lp(bottom = 4))
        amtBox.addView(amt, ui.lp(bottom = 16))
        fun syncAmount() {
            amtBox.visibility = if (isMoneyCategory(cat.text.toString())) View.VISIBLE else View.GONE
        }
        syncAmount()

        // Receipts of payments made for other people get hints that fit them.
        fun syncHints() {
            val receipt = isReceiptCategory(cat.text.toString())
            ttl.hint = if (receipt) "Title (for example: pharmacy, for Sara)" else "Title"
            bod.hint = if (receipt) "Who you paid for, what for, and the date…" else "Write your note…"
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
        ).joinToString("\u0000")

        // Text that came from another app counts as unsaved, so it is kept as a draft.
        var lastDraft = if (fromShare) "" else sig()

        fun flushDraft() {
            if (id != null || saved) return
            val now = sig()
            if (now == lastDraft) return
            val t = ttl.text.toString().trim()
            val a = amt.text.toString().trim()
            val b = bod.text.toString()
            try {
                val current = draftId
                if (t.isEmpty() && a.isEmpty() && b.isBlank()) {
                    // Everything was erased: nothing is worth keeping.
                    if (current != null) NativeVault.delete(current)
                    draftId = null
                } else {
                    val text = DRAFT_HEADER + cat.text.toString().trim() + "\n" + joinAmount(a, b)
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
                amt.text.toString().trim() != split.amount.trim() ||
                bod.text.toString() != split.text

        fun leave() {
            if (!changed()) {
                showBrowse()
                return
            }
            val dialog = AlertDialog.Builder(this)
            if (id == null) {
                dialog.setMessage("You did not save this note. Keep it as a draft?")
                dialog.setPositiveButton("Keep draft") { _, _ ->
                    flushDraft()
                    showBrowse()
                }
                dialog.setNegativeButton("Discard") { _, _ ->
                    saved = true
                    draftId?.let { d -> runCatching { NativeVault.delete(d) } }
                    showBrowse()
                }
                dialog.setNeutralButton("Keep editing", null)
            } else {
                dialog.setMessage("Discard your changes?")
                dialog.setPositiveButton("Discard") { _, _ -> showBrowse() }
                dialog.setNegativeButton("Keep editing", null)
            }
            dialog.show()
        }

        fun save() {
            val c = cat.text.toString().trim()
            val t = ttl.text.toString().trim()
            val a = amt.text.toString().trim()
            val b = joinAmount(a, bod.text.toString())
            if (c.isEmpty() || t.isEmpty()) {
                toast("Category and title are required")
                return
            }
            if (c.equals(DRAFT_CATEGORY, ignoreCase = true)) {
                toast("\"$DRAFT_CATEGORY\" is reserved for unsaved drafts. Choose another category.")
                return
            }
            if (isMoneyCategory(c) && a.isNotEmpty() && parseAmount(a) == null) {
                toast("The amount must be a number, for example 125000")
                return
            }
            saved = true
            inBackground(
                work = { if (id == null) NativeVault.add(c, t, b) else NativeVault.edit(id, c, t, b) },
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
            id != null -> "Edit note"
            draft != null -> "Draft"
            else -> "New note"
        }

        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val header = ui.row()
        header.addView(ui.pill("Back", filled = false) { leave() }, ui.lp(width = WRAP))
        header.addView(View(this), ui.lp(width = 0, height = 1, weight = 1f))
        header.addView(ui.pill("Save", filled = true) { save() }, ui.lp(width = WRAP))
        col.addView(header, ui.lp(bottom = 16))
        col.addView(ui.label(heading, 28f, bold = true), ui.lp(bottom = 16))

        col.addView(ui.label("Category", 13f, p.muted), ui.lp(bottom = 4))
        col.addView(cat, ui.lp())

        val suggestions = (listOf("cards", "expenses", "receipts", "rent", "todo") + notes.map { it.category })
            .filter { it.isNotEmpty() && it != DRAFT_CATEGORY }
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
        col.addView(amtBox, ui.lp())
        col.addView(ui.label("Note", 13f, p.muted), ui.lp(bottom = 4))
        col.addView(bod, ui.lp())

        if (id != null) {
            col.addView(
                ui.outlineButton("Export this note (PDF / text)") {
                    // Exports what is on the screen now, including edits not saved yet.
                    val item = ExportItem(
                        cat.text.toString().trim(),
                        ttl.text.toString().trim(),
                        amt.text.toString().trim(),
                        bod.text.toString(),
                        null,
                    )
                    val lines = buildNoteLines(item)
                    askExport(safeName(item.title)) { lines }
                },
                ui.lp(top = 24),
            )
            col.addView(ui.dangerButton("Delete note") { confirmDelete(id) }, ui.lp(top = 12))
        }
        if (draft != null) {
            col.addView(
                ui.dangerButton("Delete draft") {
                    AlertDialog.Builder(this)
                        .setMessage("Delete this draft?")
                        .setPositiveButton("Delete") { _, _ ->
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
                        .setNegativeButton("Cancel", null)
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
            .setMessage("Delete this note? Your other devices delete it too after they sync.")
            .setPositiveButton("Delete") { _, _ ->
                inBackground(work = { NativeVault.delete(id) }, done = { openList("") })
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --------------------------------------------------------------- conflict

    private fun showConflict(id: String, versions: List<Version>) {
        onBack = { showBrowse() }
        val col = ui.column().apply { setPadding(dp(16), dp(20), dp(16), dp(32)) }
        val header = ui.row()
        header.addView(ui.pill("Back", filled = false) { showBrowse() }, ui.lp(width = WRAP))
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
