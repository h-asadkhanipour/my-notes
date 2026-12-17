package app.snotes

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Fingerprint unlock.
 *
 * The vault passphrase is encrypted with an AES key that lives in the Android
 * Keystore and can only be used right after a successful fingerprint check
 * (a new check for every single use). Only the ciphertext is stored in the app's
 * private preferences. If a fingerprint is added to the phone, Android destroys
 * the key, so this unlock turns itself off and the passphrase is needed again.
 *
 * Every callback receives a message, or null when the user simply cancelled.
 */
class Biometric(private val context: Context) {

    private val prefs = context.getSharedPreferences("snotes", Context.MODE_PRIVATE)
    private var signal: CancellationSignal? = null

    fun available(): Boolean {
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    /** True when fingerprint unlock was set up for exactly this vault folder. */
    fun enabledFor(dir: String): Boolean =
        prefs.getString(PREF_DIR, null) == dir && prefs.contains(PREF_CT) && prefs.contains(PREF_IV)

    fun cancel() {
        signal?.cancel()
        signal = null
    }

    fun disable() {
        runCatching { deleteKey() }
        prefs.edit().remove(PREF_CT).remove(PREF_IV).remove(PREF_DIR).apply()
    }

    /** Stores [passphrase] for [dir], protected by the fingerprint. Asks for one touch. */
    fun enable(passphrase: String, dir: String, onSuccess: () -> Unit, onFail: (String?) -> Unit) {
        val cipher = try {
            deleteKey()
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, createKey()) }
        } catch (e: Exception) {
            onFail(e.message ?: context.getString(R.string.bio_create_key_failed))
            return
        }
        prompt(
            title = context.getString(R.string.bio_enable_title),
            cipher = cipher,
            onResult = { c ->
                val bytes = passphrase.toByteArray(Charsets.UTF_8)
                try {
                    val ct = c.doFinal(bytes)
                    prefs.edit()
                        .putString(PREF_CT, encode(ct))
                        .putString(PREF_IV, encode(c.iv))
                        .putString(PREF_DIR, dir)
                        .apply()
                    onSuccess()
                } catch (e: Exception) {
                    deleteKeyQuietly()
                    onFail(e.message ?: context.getString(R.string.bio_store_failed))
                } finally {
                    bytes.fill(0)
                }
            },
            onFail = { message ->
                deleteKeyQuietly()
                onFail(message)
            },
        )
    }

    /** Asks for a fingerprint and hands the stored passphrase to [onSecret]. */
    fun unlock(dir: String, onSecret: (String) -> Unit, onFail: (String?) -> Unit) {
        val ct = prefs.getString(PREF_CT, null)
        val iv = prefs.getString(PREF_IV, null)
        if (ct == null || iv == null || prefs.getString(PREF_DIR, null) != dir) {
            onFail(context.getString(R.string.bio_not_set_up))
            return
        }
        val cipher = try {
            val key = loadKey() ?: throw IllegalStateException("key missing")
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, decode(iv)))
            }
        } catch (e: KeyPermanentlyInvalidatedException) {
            disable()
            onFail(context.getString(R.string.bio_fingerprints_changed))
            return
        } catch (e: Exception) {
            disable()
            onFail(context.getString(R.string.bio_stopped))
            return
        }
        prompt(
            title = context.getString(R.string.bio_unlock_title),
            cipher = cipher,
            onResult = { c ->
                val bytes = try {
                    c.doFinal(decode(ct))
                } catch (e: Exception) {
                    null
                }
                if (bytes == null) {
                    onFail(context.getString(R.string.bio_unlock_failed))
                } else {
                    try {
                        onSecret(String(bytes, Charsets.UTF_8))
                    } finally {
                        bytes.fill(0)
                    }
                }
            },
            onFail = onFail,
        )
    }

    private fun prompt(
        title: String,
        cipher: Cipher,
        onResult: (Cipher) -> Unit,
        onFail: (String?) -> Unit,
    ) {
        cancel()
        var finished = false
        val cancelSignal = CancellationSignal()
        signal = cancelSignal

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                if (finished) return
                finished = true
                val c = result?.cryptoObject?.cipher
                if (c == null) onFail(context.getString(R.string.bio_check_failed)) else onResult(c)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                if (finished) return
                finished = true
                onFail(if (errorCode in SILENT_ERRORS) null else errString?.toString())
            }
        }

        val prompt = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setSubtitle(context.getString(R.string.bio_touch_sensor))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(context.getString(R.string.bio_use_passphrase), context.mainExecutor) { _, _ ->
                if (!finished) {
                    finished = true
                    onFail(null)
                }
            }
            .build()
        prompt.authenticate(
            BiometricPrompt.CryptoObject(cipher),
            cancelSignal,
            context.mainExecutor,
            callback,
        )
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun loadKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

    private fun deleteKey() {
        val ks = keyStore()
        if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
    }

    private fun deleteKeyQuietly() {
        runCatching { deleteKey() }
    }

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                // Timeout 0: a fingerprint check is needed for every single use of the key.
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_ALIAS = "snotes_unlock_key"
        private const val PREF_CT = "bio_ct"
        private const val PREF_IV = "bio_iv"
        private const val PREF_DIR = "bio_dir"

        // 5 = canceled by the system, 10 = canceled by the user, 13 = negative button.
        private val SILENT_ERRORS = setOf(5, 10, 13)
    }
}
