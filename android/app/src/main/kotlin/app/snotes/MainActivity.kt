package app.snotes

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * The whole UI. It only shows what the Rust library returns and sends the user's
 * input back. Passphrases are never stored; the app locks itself whenever it
 * leaves the screen.
 */
class MainActivity : Activity() {

    private var busy = false
    private var onBack: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots, and no preview in the recent-apps list.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        showUnlock(null)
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun scroll(content: View): ScrollView = ScrollView(this).apply { addView(content) }

    private fun text(value: String, size: Float = 16f): TextView = TextView(this).apply {
        text = value
        textSize = size
        // Pick the direction from the first strong character, so Persian lines
        // run right to left and English lines left to right.
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun input(initial: String, hintText: String): EditText = EditText(this).apply {
        setText(initial)
        hint = hintText
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    /** Runs slow work (key derivation takes a second or two) off the UI thread. */
    private fun <T> inBackground(work: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        toast("Working...")
        Thread {
            val result = runCatching { work() }
            runOnUiThread {
                busy = false
                result.fold(
                    onSuccess = done,
                    onFailure = { toast(it.message ?: "Something went wrong") },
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
        showUnlock(null)
    }

    private fun needsAllFilesAccess(dir: String): Boolean {
        val own = listOfNotNull(filesDir.absolutePath, getExternalFilesDir(null)?.absolutePath)
        val inside = own.any { dir == it || dir.startsWith("$it/") }
        return !inside && !Environment.isExternalStorageManager()
    }

    // ----------------------------------------------------------------- screens

    private fun showUnlock(message: String?) {
        onBack = null
        val prefs = getSharedPreferences("snotes", Context.MODE_PRIVATE)
        val folder = input(
            prefs.getString("dir", null) ?: File(filesDir, "vault").absolutePath,
            "Vault folder",
        )
        val device = input(prefs.getString("device", null) ?: "phone", "Device name")
        val pass = input("", "Passphrase")
        pass.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

        fun go(create: Boolean) {
            val dir = folder.text.toString().trim()
            val dev = device.text.toString().trim()
            val pw = pass.text.toString()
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
            inBackground(
                work = {
                    if (create) NativeVault.create(dir, dev, pw) else NativeVault.unlock(dir, dev, pw)
                },
                done = { warnings ->
                    pass.text.clear()
                    showList(warnings)
                },
            )
        }

        val col = column()
        col.addView(text("Secure Notes", 24f))
        col.addView(text("Pre-release software: use fake data only."))
        if (message != null) col.addView(text(message))
        col.addView(text("Vault folder"))
        col.addView(folder)
        col.addView(text("Device name (different on every device)"))
        col.addView(device)
        col.addView(text("Passphrase"))
        col.addView(pass)
        col.addView(button("Unlock") { go(false) })
        col.addView(button("Create new vault") { go(true) })
        setContentView(scroll(col))
    }

    private fun showList(warnings: String) {
        val notes = try {
            NativeVault.list()
        } catch (e: VaultException) {
            showUnlock(e.message)
            return
        }
        onBack = null

        val col = column()
        col.addView(text("Notes", 24f))
        if (warnings.isNotEmpty()) col.addView(text("Warnings:\n$warnings"))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(button("Add note") { showEditor(null, "", "", "") })
        bar.addView(button("Lock") { lockNow() })
        col.addView(bar)

        if (notes.isEmpty()) {
            col.addView(text("No notes yet."))
        } else {
            val labels = notes.map {
                val mark = if (it.conflict) "[CONFLICT] " else ""
                "$mark${it.category} · ${it.title}"
            }
            val list = ListView(this)
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
            list.setOnItemClickListener { _, _, position, _ -> showNote(notes[position].id) }
            col.addView(
                list,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
            )
        }
        setContentView(col)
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

    private fun showEditor(id: String?, category: String, title: String, body: String) {
        onBack = { showList("") }
        val cat = input(category, "Category (for example cards, rent, todo)")
        val ttl = input(title, "Title")
        val bod = input(body, "Note")
        bod.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        bod.minLines = 8
        bod.gravity = Gravity.TOP

        val col = column()
        col.addView(text(if (id == null) "New note" else "Edit note", 24f))
        col.addView(cat)
        col.addView(ttl)
        col.addView(bod)
        col.addView(
            button("Save") {
                val c = cat.text.toString().trim()
                val t = ttl.text.toString().trim()
                val b = bod.text.toString()
                if (c.isEmpty() || t.isEmpty()) {
                    toast("Category and title are required")
                    return@button
                }
                inBackground(
                    work = { if (id == null) NativeVault.add(c, t, b) else NativeVault.edit(id, c, t, b) },
                    done = { showList("") },
                )
            },
        )
        if (id != null) col.addView(button("Delete") { confirmDelete(id) })
        col.addView(button("Back") { showList("") })
        setContentView(scroll(col))
    }

    private fun confirmDelete(id: String) {
        AlertDialog.Builder(this)
            .setMessage("Delete this note? Your other devices delete it too after they sync.")
            .setPositiveButton("Delete") { _, _ ->
                inBackground(work = { NativeVault.delete(id) }, done = { showList("") })
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showConflict(id: String, versions: List<Version>) {
        onBack = { showList("") }
        val col = column()
        col.addView(text("Conflict", 24f))
        col.addView(
            text(
                "This note was changed on two devices from the same version. " +
                    "Choose the version to keep. The others are replaced, " +
                    "but stay in the history files.",
            ),
        )
        for (v in versions) {
            col.addView(text("Version ${v.id.take(8)} (edit #${v.counter})", 18f))
            col.addView(
                text(if (v.deleted) "(deleted)" else "${v.category} · ${v.title}\n\n${v.body}"),
            )
            col.addView(
                button("Keep this version") {
                    inBackground(work = { NativeVault.resolve(id, v.id) }, done = { showList("") })
                },
            )
        }
        col.addView(button("Back") { showList("") })
        setContentView(scroll(col))
    }
}
