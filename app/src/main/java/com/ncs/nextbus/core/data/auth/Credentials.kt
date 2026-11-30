package com.ncs.nextbus.core.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.ncs.nextbus.core.common.IoDispatcher
import com.ncs.nextbus.core.model.UserRole
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/** PBKDF2 hashing for staff PINs. Only the salted hash is stored; comparisons are constant time. */
object PinHasher {
    private const val ITERATIONS = 20_000
    private const val KEY_BITS = 256
    private val random = SecureRandom()

    fun newSalt(): String = ByteArray(16).also(random::nextBytes).toHex()

    fun hash(pin: String, saltHex: String): String {
        val spec = PBEKeySpec(pin.toCharArray(), saltHex.hexToBytes(), ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded.toHex()
        } finally {
            spec.clearPassword()
        }
    }

    fun verify(pin: String, saltHex: String, expectedHashHex: String): Boolean =
        MessageDigest.isEqual(hash(pin, saltHex).toByteArray(), expectedHashHex.toByteArray())

    fun newToken(): String = ByteArray(32).also(random::nextBytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

/** A signed-in staff session. The token identifies the session; it is not a credential to anything remote. */
@Serializable
data class Session(
    val accountId: String,
    val role: UserRole,
    val displayName: String,
    val token: String,
    val issuedAtMillis: Long,
    val expiresAtMillis: Long,
) {
    fun isExpired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis
}

interface SessionStore {
    suspend fun read(): Session?
    suspend fun write(session: Session)
    suspend fun clear()
}

/**
 * Keeps the session encrypted with an AES-256-GCM key that lives in the Android Keystore and never
 * leaves it. The backing file is excluded from backups (see `res/xml/backup_rules.xml`), so a session
 * can't be restored onto another device.
 */
@Singleton
class KeystoreSessionStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : SessionStore {
    private val prefs by lazy { context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE) }
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(): Session? = withContext(ioDispatcher) {
        val blob = prefs.getString(KEY_SESSION, null) ?: return@withContext null
        runCatching { json.decodeFromString<Session>(decrypt(blob)) }
            .onFailure {
                Timber.w(it, "Discarding unreadable session")
                prefs.edit { remove(KEY_SESSION) }
            }
            .getOrNull()
    }

    override suspend fun write(session: Session) = withContext(ioDispatcher) {
        prefs.edit { putString(KEY_SESSION, encrypt(json.encodeToString(session))) }
    }

    override suspend fun clear() = withContext(ioDispatcher) {
        prefs.edit { remove(KEY_SESSION) }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val sealed = Base64.decode(blob, Base64.NO_WRAP)
        val iv = sealed.copyOfRange(0, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        }
        return String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), Charsets.UTF_8)
    }

    companion object {
        const val FILE_NAME = "secure_session"
        private const val KEY_SESSION = "session"
        private const val KEY_ALIAS = "smarttransit_session_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
