package io.github.parthkinkar.openink.ai.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The user's cloud AI keys, encrypted with a key that lives in the Android Keystore (it can't be
 * read out of the tablet, not even by Openink). The encrypted keys are in the no-backup folder, so
 * they're never in Android's backup and never synced to Drive.
 */
class ApiKeyStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "cloud_keys.json")

    fun get(provider: CloudProvider): String? = getSecret(provider.name)

    fun set(provider: CloudProvider, key: String) = setSecret(provider.name, key)

    fun remove(provider: CloudProvider) = removeSecret(provider.name)

    /** Any other secret by name (e.g. the Todoist token), kept the same way as the AI keys. */
    @Synchronized
    fun getSecret(name: String): String? = runCatching {
        val stored = read().optString(name).takeIf { it.isNotEmpty() } ?: return null
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }.getOrNull()

    @Synchronized
    fun setSecret(name: String, key: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val sealed = cipher.iv + cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        write(read().put(name, Base64.encodeToString(sealed, Base64.NO_WRAP)))
    }

    @Synchronized
    fun removeSecret(name: String) {
        write(read().apply { remove(name) })
    }

    @Synchronized
    fun providers(): Set<CloudProvider> = CloudProvider.entries.filter { read().has(it.name) }.toSet()

    private fun read(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }

    private fun write(json: JSONObject) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "openink_cloud_ai_keys"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
