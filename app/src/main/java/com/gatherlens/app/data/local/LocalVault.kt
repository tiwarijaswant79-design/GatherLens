package com.gatherlens.app.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted, app-private temporary store for captured photos waiting to be uploaded.
 * Files are AES-256-GCM encrypted with a key held in the Android Keystore, so a stolen
 * phone does not expose pending shots in plain form.
 */
class LocalVault(context: Context) {
    private val appContext = context.applicationContext
    private val vaultDir: File = File(appContext.filesDir, "vault").apply { mkdirs() }

    fun newFullPath(photoId: String): String = File(vaultDir, "$photoId.full.enc").absolutePath
    fun newThumbPath(photoId: String): String = File(vaultDir, "$photoId.thumb.enc").absolutePath

    fun writeEncrypted(path: String, plain: ByteArray) {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        val out = File(path)
        out.parentFile?.mkdirs()
        out.outputStream().use { stream ->
            stream.write(iv)
            stream.write(ciphertext)
        }
    }

    fun readEncrypted(path: String): ByteArray {
        val file = File(path)
        if (!file.exists()) throw java.io.FileNotFoundException("Vault file missing: $path")
        val data = file.readBytes()
        if (data.size <= IV_LENGTH) throw IllegalStateException("Vault file is corrupt")
        val iv = data.copyOfRange(0, IV_LENGTH)
        val ciphertext = data.copyOfRange(IV_LENGTH, data.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    fun decryptToFile(path: String, dest: File): File {
        val plain = readEncrypted(path)
        dest.parentFile?.mkdirs()
        dest.writeBytes(plain)
        return dest
    }

    fun delete(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { File(path).delete() }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "blink_vault_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
    }
}
