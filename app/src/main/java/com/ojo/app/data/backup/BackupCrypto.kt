package com.ojo.app.data.backup

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupCryptoException(
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

data class EncryptedBackupData(
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
)

/**
 * Password-based AES-256-GCM encryption helper for OJO backup envelopes.
 *
 * Key derivation: `PBKDF2WithHmacSHA256`, 100,000 iterations, 16-byte random salt -> 256-bit AES key.
 * Encryption: `AES/GCM/NoPadding`, 12-byte random IV, 128-bit authentication tag.
 */
object BackupCrypto {
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_LENGTH_BYTES = 16
    private const val IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

    private const val GENERIC_DECRYPT_ERROR = "密码错误或备份文件已损坏"

    private val secureRandom = SecureRandom()

    fun encrypt(plainJson: String, password: String): EncryptedBackupData {
        val cleanPassword = password
        if (cleanPassword.isBlank()) {
            throw BackupCryptoException("请先设置备份加密密码")
        }
        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveKey(cleanPassword, salt)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val cipherBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))

        return EncryptedBackupData(
            saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
            ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP),
            ciphertextBase64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP),
        )
    }

    fun decrypt(
        saltBase64: String?,
        ivBase64: String?,
        ciphertextBase64: String?,
        password: String,
    ): String {
        if (password.isBlank()) {
            throw BackupCryptoException(GENERIC_DECRYPT_ERROR)
        }
        if (saltBase64.isNullOrBlank() || ivBase64.isNullOrBlank() || ciphertextBase64.isNullOrBlank()) {
            throw BackupCryptoException(GENERIC_DECRYPT_ERROR)
        }

        return try {
            val salt = Base64.decode(saltBase64.trim(), Base64.NO_WRAP)
            val iv = Base64.decode(ivBase64.trim(), Base64.NO_WRAP)
            val cipherBytes = Base64.decode(ciphertextBase64.trim(), Base64.NO_WRAP)
            if (salt.size != SALT_LENGTH_BYTES || iv.size != IV_LENGTH_BYTES || cipherBytes.isEmpty()) {
                throw BackupCryptoException(GENERIC_DECRYPT_ERROR)
            }
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plainBytes = cipher.doFinal(cipherBytes)
            String(plainBytes, Charsets.UTF_8)
        } catch (e: BackupCryptoException) {
            throw e
        } catch (t: Throwable) {
            throw BackupCryptoException(GENERIC_DECRYPT_ERROR, t)
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, KDF_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
