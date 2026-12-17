package app.carlens

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the user's Claude API key encrypted at rest with an AES-GCM key that lives in the
 * Android Keystore. The key is never logged and never shown back in full.
 */
class SecureStore(context: Context) {
    private val sp = context.getSharedPreferences("carlens_secure", Context.MODE_PRIVATE)

    fun hasKey(): Boolean = sp.contains(PREF_KEY)

    /** Saves [plain]; blank removes the stored key. Returns false if encryption failed. */
    fun saveKey(plain: String): Boolean {
        val clean = plain.trim()
        if (clean.isEmpty()) {
            sp.edit().remove(PREF_KEY).apply()
            return true
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val ct = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
            val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(ct, Base64.NO_WRAP)
            sp.edit().putString(PREF_KEY, packed).apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    fun loadKey(): String? {
        val packed = sp.getString(PREF_KEY, null) ?: return null
        val parts = packed.split(":")
        if (parts.size != 2) return null
        return try {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** Last four characters, for the "saved" label. */
    fun hint(): String? = loadKey()?.takeIf { it.length >= 8 }?.let { "\u2026" + it.takeLast(4) }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE)
        ks.load(null)
        val existing = ks.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "carlens_api_key"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val PREF_KEY = "api_key"
    }
}
