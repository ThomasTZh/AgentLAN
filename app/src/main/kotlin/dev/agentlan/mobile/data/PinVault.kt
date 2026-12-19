package dev.agentlan.mobile.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Tiny key-value surface for sealed blobs; SharedPreferences on device, a map in tests. */
interface BlobStore {
    fun get(key: String): String?
    fun put(key: String, value: String): Boolean
    fun remove(key: String)
    fun clear()
}

/** Seals a PIN for at-rest storage; returns an opaque string or null on failure. */
interface PinSealer {
    fun seal(plaintext: String): String?
    fun open(blob: String): String?
}

/**
 * Stores each connection's PIN sealed by a Keystore-backed key. The vault
 * itself never sees plaintext on disk: [PinSealer.seal] output is all that is
 * written to the [BlobStore]. A missing, corrupted or non-decryptable blob
 * reads as `null` so the user is asked for the PIN again instead of crashing.
 */
class PinVault(
    private val blobs: BlobStore,
    private val sealer: PinSealer,
) {
    fun put(connectionId: String, pin: String): Boolean {
        if (connectionId.isBlank() || pin.isEmpty()) return false
        val sealed = runCatching { sealer.seal(pin) }.getOrNull() ?: return false
        if (sealed.isEmpty()) return false
        return runCatching { blobs.put(keyFor(connectionId), sealed) }.getOrDefault(false)
    }

    fun get(connectionId: String): String? {
        if (connectionId.isBlank()) return null
        val blob = runCatching { blobs.get(keyFor(connectionId)) }.getOrNull() ?: return null
        return runCatching { sealer.open(blob) }.getOrNull()
    }

    fun has(connectionId: String): Boolean =
        connectionId.isNotBlank() && runCatching { blobs.get(keyFor(connectionId)) != null }.getOrDefault(false)

    fun remove(connectionId: String) {
        if (connectionId.isNotBlank()) runCatching { blobs.remove(keyFor(connectionId)) }
    }

    fun clear() {
        runCatching { blobs.clear() }
    }

    private fun keyFor(connectionId: String): String = "pin_$connectionId"
}

/** AES-GCM ciphertext under an Android Keystore key that never leaves the device. */
class KeystorePinSealer : PinSealer {
    private fun key(): SecretKey? = runCatching {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generator.generateKey()
    }.getOrNull()

    override fun seal(plaintext: String): String? = runCatching {
        val secretKey = key() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(iv.size + ciphertext.size)
        iv.copyInto(payload, 0)
        ciphertext.copyInto(payload, iv.size)
        Base64.encodeToString(payload, Base64.NO_WRAP)
    }.getOrNull()

    override fun open(blob: String): String? = runCatching {
        val payload = Base64.decode(blob, Base64.NO_WRAP)
        if (payload.size <= IV_SIZE) return null
        val iv = payload.copyOfRange(0, IV_SIZE)
        val ciphertext = payload.copyOfRange(IV_SIZE, payload.size)
        val secretKey = key() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "agentlan_pin_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}

class SharedPreferencesBlobStore(
    private val prefs: SharedPreferences,
) : BlobStore {
    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(key: String, value: String): Boolean =
        prefs.edit().putString(key, value).commit()

    override fun remove(key: String) {
        prefs.edit().remove(key).commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }
}

/** Production vault: Keystore-sealed PINs in the app-private secrets preferences. */
object PinVaults {
    const val PREFS_NAME = "agentlan_secrets"

    fun forContext(context: Context): PinVault = PinVault(
        blobs = SharedPreferencesBlobStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        ),
        sealer = KeystorePinSealer(),
    )
}
