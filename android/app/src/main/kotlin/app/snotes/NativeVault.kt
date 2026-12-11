package app.snotes

import android.content.Context

class VaultException(message: String) : Exception(message)

/**
 * The fixed English texts that cross the bridge from Rust, shown in the app language.
 * Any other message is shown as it is.
 */
fun friendlyMessage(context: Context, message: String): String {
    val ioPrefix = "i/o error: "
    val versionPrefix = "unsupported vault format version "
    return when {
        message.equals("vault is locked", ignoreCase = true) ->
            context.getString(R.string.err_vault_locked)
        message.equals("wrong passphrase", ignoreCase = true) ->
            context.getString(R.string.err_wrong_passphrase)
        message.equals(
            "text must not contain the control characters U+001E or U+001F",
            ignoreCase = true,
        ) -> context.getString(R.string.err_control_chars)
        message.startsWith("this device's vault file is damaged", ignoreCase = true) ->
            context.getString(R.string.err_damaged_own_file)
        message.startsWith(ioPrefix, ignoreCase = true) ->
            context.getString(R.string.err_io, Lang.isolate(message.substring(ioPrefix.length)))
        message.startsWith(versionPrefix, ignoreCase = true) ->
            context.getString(R.string.err_unsupported_version, Lang.isolate(message.substring(versionPrefix.length)))
        else -> message
    }
}

data class NoteRow(
    val id: String,
    val category: String,
    val title: String,
    val conflict: Boolean,
)

data class Version(
    val id: String,
    val counter: Long,
    val deleted: Boolean,
    val category: String,
    val title: String,
    val body: String,
)

/**
 * Thin wrapper around the Rust library (notes-android). It holds no rules and no
 * secrets: every call goes straight to Rust, which keeps the unlocked vault.
 *
 * Each native function returns "O<payload>" on success and "E<message>" on failure.
 */
object NativeVault {
    private const val FIELD = '\u001f'
    private const val ROW = '\u001e'

    init {
        System.loadLibrary("notes_android")
    }

    external fun nativeCreate(dir: String, device: String, passphrase: String): String?
    external fun nativeOpen(dir: String, device: String, passphrase: String): String?
    external fun nativeLock(): String?
    external fun nativeList(): String?
    external fun nativeShow(noteId: String): String?
    external fun nativeAdd(category: String, title: String, body: String): String?
    external fun nativeEdit(noteId: String, category: String, title: String, body: String): String?
    external fun nativeDelete(noteId: String): String?
    external fun nativeResolve(noteId: String, versionId: String): String?

    private fun unwrap(reply: String?): String {
        if (reply == null || reply.isEmpty()) {
            throw VaultException("The native library returned no answer")
        }
        val payload = reply.substring(1)
        return when (reply[0]) {
            'O' -> payload
            'E' -> throw VaultException(payload)
            else -> throw VaultException("Unexpected answer from the native library")
        }
    }

    /** Creates a new vault in [dir]. Returns an empty string. */
    fun create(dir: String, device: String, passphrase: String): String =
        unwrap(nativeCreate(dir, device, passphrase))

    /** Unlocks an existing vault. Returns warnings about damaged files, one per line. */
    fun unlock(dir: String, device: String, passphrase: String): String =
        unwrap(nativeOpen(dir, device, passphrase))

    fun lock() {
        unwrap(nativeLock())
    }

    fun list(): List<NoteRow> {
        val raw = unwrap(nativeList())
        if (raw.isEmpty()) return emptyList()
        return raw.split(ROW).map {
            val f = it.split(FIELD)
            NoteRow(f[0], f[1], f[2], f[3] == "1")
        }
    }

    /** One entry per current version of the note; more than one means a conflict. */
    fun show(noteId: String): List<Version> {
        val raw = unwrap(nativeShow(noteId))
        if (raw.isEmpty()) return emptyList()
        return raw.split(ROW).map {
            val f = it.split(FIELD, limit = 6)
            Version(f[0], f[1].toLong(), f[2] == "1", f[3], f[4], f[5])
        }
    }

    /** Returns the id of the new note. */
    fun add(category: String, title: String, body: String): String =
        unwrap(nativeAdd(category, title, body))

    fun edit(noteId: String, category: String, title: String, body: String): String =
        unwrap(nativeEdit(noteId, category, title, body))

    fun delete(noteId: String): String = unwrap(nativeDelete(noteId))

    fun resolve(noteId: String, versionId: String): String =
        unwrap(nativeResolve(noteId, versionId))
}
