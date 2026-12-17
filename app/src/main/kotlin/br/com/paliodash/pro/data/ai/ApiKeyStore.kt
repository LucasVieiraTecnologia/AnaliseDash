package br.com.paliodash.pro.data.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ApiKeyStore(context: Context) {
    private val prefs = context.getSharedPreferences("personal_api", Context.MODE_PRIVATE)
    private val alias = "paliodash.anthropic"
    private val transformation = "AES/GCM/NoPadding"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun generateKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        generateKey()
    }

    @Synchronized fun save(token: String?) {
        if (token.isNullOrBlank()) {
            prefs.edit().remove("ciphertext").remove("iv").commit()
            runCatching { store().deleteEntry(alias) }
            return
        }
        val cleaned = token.trim()
        require(cleaned.length in 20..256 && cleaned.startsWith("sk-ant-") && cleaned.none { it.isWhitespace() })
        val keyStore = store()
        val existing = keyStore.getKey(alias, null) as? SecretKey
        val secret = existing ?: generateKey()
        val cipher = Cipher.getInstance(transformation)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, secret)
        } catch (error: InvalidKeyException) {
            if (existing == null) throw error
            runCatching { keyStore.deleteEntry(alias) }
            cipher.init(Cipher.ENCRYPT_MODE, generateKey())
        }
        val encrypted = cipher.doFinal(cleaned.toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).commit())
    }

    @Synchronized fun read(): String? = runCatching {
        val payload = prefs.getString("ciphertext", null) ?: return null
        val iv = prefs.getString("iv", null) ?: return null
        val secret = store().getKey(alias, null) as? SecretKey ?: return null
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        cipher.doFinal(Base64.decode(payload, Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }.getOrNull()
}
