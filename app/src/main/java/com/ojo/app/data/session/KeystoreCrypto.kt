package com.ojo.app.data.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.ojo.app.diagnostics.OjoAppLogger
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore backed AES-256-GCM crypto helper for encrypting sensitive Weibo session credentials.
 * Uses platform KeyStore directly without deprecated Jetpack Security wrappers.
 */
object KeystoreCrypto {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "ojo_session_aes_gcm_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128

    fun encrypt(plainText: String): String =
        encryptWithAlias(KEY_ALIAS, plainText)

    fun decrypt(encodedPayload: String): String? =
        decryptWithAlias(KEY_ALIAS, encodedPayload) { throwable ->
            OjoAppLogger.e("Keystore", "会话凭证解密失败，将回退至未登录态", throwable)
        }

    fun encryptSecret(plainText: String, keyAlias: String = BACKUP_SECRET_KEY_ALIAS): String =
        encryptWithAlias(keyAlias, plainText)

    fun decryptSecret(encodedPayload: String, keyAlias: String = BACKUP_SECRET_KEY_ALIAS): String? =
        decryptWithAlias(keyAlias, encodedPayload) { throwable ->
            OjoAppLogger.w("Backup", "本地密钥库秘密字段解密失败: ${throwable.javaClass.simpleName}")
        }

    private fun encryptWithAlias(alias: String, plainText: String): String {
        val secretKey = getOrCreateSecretKey(alias)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptWithAlias(
        alias: String,
        encodedPayload: String,
        onError: (Throwable) -> Unit,
    ): String? {
        return runCatching {
            val combined = Base64.decode(encodedPayload.trim(), Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH_BYTES) return null

            val iv = combined.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val cipherBytes = combined.copyOfRange(GCM_IV_LENGTH_BYTES, combined.size)
            val secretKey = getExistingSecretKey(alias) ?: return null

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.onFailure(onError).getOrNull()
    }

    private fun getExistingSecretKey(alias: String): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun getOrCreateSecretKey(alias: String): SecretKey {
        getExistingSecretKey(alias)?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private const val BACKUP_SECRET_KEY_ALIAS = "ojo_backup_secrets_aes_gcm_key"
}
