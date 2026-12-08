package app.trace.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Trace's master key: AES-256-GCM, generated inside Android Keystore, never
 * exportable. StrongBox (the dedicated security chip) is used when the phone has
 * one, otherwise the TEE. Encryption uses a fresh random 96-bit IV chosen by the
 * Keystore for every call (NIST SP 800-38D), stored in front of the ciphertext.
 */
object KeyVault {
    private const val ALIAS = "trace_master_aes256_v1"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    enum class Level(val label: String) { STRONGBOX("StrongBox security chip"), TEE("Trusted Execution Environment"), SOFTWARE("software only"), UNKNOWN("unknown") }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized private fun key(c: Context): SecretKey {
        (keyStore().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val strongBox = Build.VERSION.SDK_INT >= 28 && c.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        fun gen(sb: Boolean): SecretKey {
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .apply { if (sb) setIsStrongBoxBacked(true) }
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(spec); generateKey() }
        }
        return if (strongBox) try { gen(true) } catch (_: StrongBoxUnavailableException) { gen(false) } else gen(false)
    }

    fun encrypt(c: Context, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(c))  // Keystore generates a unique random IV
        val iv = cipher.iv
        check(iv.size == IV_LEN) { "unexpected IV length" }
        return iv + cipher.doFinal(plain)
    }

    fun decrypt(c: Context, blob: ByteArray): ByteArray {
        require(blob.size > IV_LEN) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(c), GCMParameterSpec(TAG_BITS, blob, 0, IV_LEN))
        return cipher.doFinal(blob, IV_LEN, blob.size - IV_LEN)
    }

    /** Where the key lives (shown in Diagnostics). */
    fun securityLevel(c: Context): Level = runCatching {
        val k = key(c)
        val info = SecretKeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= 31) when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> Level.STRONGBOX
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> Level.TEE
            KeyProperties.SECURITY_LEVEL_SOFTWARE -> Level.SOFTWARE
            else -> Level.UNKNOWN
        } else @Suppress("DEPRECATION") if (info.isInsideSecureHardware) Level.TEE else Level.SOFTWARE
    }.getOrDefault(Level.UNKNOWN)

    /** Round-trip self-test: encrypt + decrypt, and two encryptions must use different IVs. */
    fun selfTest(c: Context): Boolean = runCatching {
        val msg = "trace-self-test".toByteArray()
        val a = encrypt(c, msg); val b = encrypt(c, msg)
        !a.copyOfRange(0, IV_LEN).contentEquals(b.copyOfRange(0, IV_LEN)) && decrypt(c, a).contentEquals(msg)
    }.getOrDefault(false)
}
