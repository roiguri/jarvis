package com.jarvis.app.data.session

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.tokenDataStore by preferencesDataStore(name = "secure_token")

/**
 * The device token, encrypted with an AES-GCM key held in the Android Keystore;
 * the ciphertext + IV live in DataStore. Deliberately NOT EncryptedSharedPreferences
 * (deprecated) and NOT androidx.security-crypto — the raw platform APIs are
 * enough and avoid pulling in the library whose flagship feature we're avoiding.
 *
 * A decrypt failure (e.g. the Keystore key was wiped on a factory reset, which
 * restores app data but not Keystore keys) resolves to "no token → sign in
 * again", never a crash.
 */
/** Behind an interface for the same reason as ConnectionStore: testable ordering. */
interface SecureTokenStore {
    suspend fun read(): String?
    suspend fun save(token: String)
    suspend fun clear()
}

class KeystoreTokenStore(context: Context) : SecureTokenStore {
    private val dataStore = context.applicationContext.tokenDataStore

    override suspend fun save(token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        }
        val ciphertext = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        dataStore.edit { prefs ->
            prefs[IV] = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            prefs[CIPHERTEXT] = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        }
    }

    // Keystore access is a disk read (StrictMode DiskReadViolation if it lands on Main) —
    // resolveStartup() calls this from the cold-start launch, before the mark flight, so
    // an on-thread read stalls the animation. See docs/design/onboarding.md.
    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        val prefs = dataStore.data.first()
        val iv = prefs[IV]?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return@withContext null
        val ciphertext =
            prefs[CIPHERTEXT]?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return@withContext null
        runCatching {
            val key = existingKey() ?: return@withContext null
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? =
        (keyStore().getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun getOrCreateKey(): SecretKey {
        existingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // No biometric/PIN gate: app lock is deferred.
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "jarvis_device_token_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        val IV = stringPreferencesKey("iv")
        val CIPHERTEXT = stringPreferencesKey("ciphertext")
    }
}
