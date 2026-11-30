package dev.nativeclients.harbor.core.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.CredentialStore
import dev.nativeclients.harbor.core.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class EncryptedCredentialStore(context: Context) : CredentialStore {
    private val file by lazy {
        AtomicFile(File(context.applicationContext.noBackupFilesDir, "harbor_session.enc"))
    }
    private val access = Mutex()

    override suspend fun load(): AuthSession? = withContext(Dispatchers.IO) {
        access.withLock {
            try {
                val bytes = file.readFully()
                require(bytes.size > 1 + IV_BYTES + TAG_BITS / 8 && bytes[0] == FORMAT_VERSION)
                val key = keyStore().getKey(KEY_ALIAS, null) as? SecretKey ?: error("Missing credential key")
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 1, IV_BYTES))
                val payload = cipher.doFinal(bytes, 1 + IV_BYTES, bytes.size - 1 - IV_BYTES)
                JSONObject(payload.toString(Charsets.UTF_8)).toSession()
            } catch (_: FileNotFoundException) {
                null
            } catch (_: Exception) {
                discardInvalidCredentials()
                null
            }
        }
    }

    override suspend fun save(session: AuthSession) = withContext(Dispatchers.IO) {
        access.withLock {
            val encrypted = try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
                require(cipher.iv.size == IV_BYTES)
                byteArrayOf(FORMAT_VERSION) + cipher.iv +
                    cipher.doFinal(session.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (error: Exception) {
                discardInvalidCredentials()
                throw error
            }
            val output = file.startWrite()
            try {
                output.write(encrypted)
                file.finishWrite(output)
            } catch (error: Exception) {
                file.failWrite(output)
                throw error
            }
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        access.withLock {
            file.delete()
            // Invalidating the key also prevents recovery if deleting the ciphertext failed.
            keyStore().deleteEntry(KEY_ALIAS)
        }
    }

    private fun discardInvalidCredentials() {
        runCatching { file.delete() }
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
    }

    private fun keyStore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        val existing = keyStore().getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private fun AuthSession.toJson() = JSONObject()
        .put("userId", userId)
        .put("accessToken", accessToken)
        .put("refreshToken", refreshToken)
        .put("expiresAt", expiresAt)
        .put("refreshExpiresAt", refreshExpiresAt)
        .put("email", user.email)
        .put("name", user.name)

    private fun JSONObject.toSession(): AuthSession {
        val userId = getString("userId")
        return AuthSession(
            userId, getString("accessToken"), getString("refreshToken"),
            getLong("expiresAt"), getLong("refreshExpiresAt"),
            UserProfile(userId, getString("email"), getString("name")),
        )
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "harbor_credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 1
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
