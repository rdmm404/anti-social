package org.voltr.antisocial.playback

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.json.Json
import org.voltr.antisocial.core.LoginStore
import org.voltr.antisocial.core.YouTubeLogin
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the YouTube login on the device, encrypted with a key that never leaves the Android
 * Keystore. A copy restored onto another device can't be decrypted there, which reads as signed
 * out and shows the sign-in screen. Nothing here is logged.
 */
class KeystoreLoginStore(context: Context) : LoginStore {
    private val prefs = context.getSharedPreferences("youtube_login", Context.MODE_PRIVATE)

    override fun load(): YouTubeLogin? {
        val stored = prefs.getString(LOGIN, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            val plain = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
            Json.decodeFromString(YouTubeLogin.serializer(), String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            // A lost key or a restored copy: sign in again.
            prefs.edit().remove(LOGIN).apply()
            null
        }
    }

    override fun save(login: YouTubeLogin) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(Json.encodeToString(YouTubeLogin.serializer(), login).toByteArray(Charsets.UTF_8))
        prefs.edit().putString(LOGIN, Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).apply()
    }

    override fun clear() {
        prefs.edit().remove(LOGIN).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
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
        const val ALIAS = "youtube_login"
        const val LOGIN = "login"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
