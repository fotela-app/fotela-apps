package app.fotela.android.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts with a key that never leaves Android's keystore. It does not ask for the phone to be
 * unlocked: photos are sent while it is locked too.
 */
class Keys(private val name: String) {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey = store.getKey(name, null) as SecretKey?
        ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }

    fun encrypt(text: String): String = guarded {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(sealed: String): String = guarded {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV))
        String(cipher.doFinal(bytes, IV, bytes.size - IV))
    }

    fun remove() = guarded { store.deleteEntry(name) }

    /** The keystore of some phones also fails with exceptions of no checked kind. */
    private fun <T> guarded(work: () -> T): T = try {
        work()
    } catch (e: GeneralSecurityException) {
        throw IOException("Android's keystore: ${e.message}", e)
    } catch (e: RuntimeException) {
        throw IOException("Android's keystore: ${e.message}", e)
    }

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
