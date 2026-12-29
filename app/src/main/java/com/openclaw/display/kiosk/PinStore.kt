package com.openclaw.display.kiosk

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Stores an optional 4-6 digit settings passcode as salted SHA-256 hash.
 */
class PinStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "openclaw_room_pin",
        Context.MODE_PRIVATE,
    )

    fun isPinSet(): Boolean =
        !prefs.getString(KEY_HASH, null).isNullOrBlank() &&
            !prefs.getString(KEY_SALT, null).isNullOrBlank()

    fun setPin(pin: String): Boolean {
        if (!isValidPinFormat(pin)) return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()
        val hash = hashPin(pin, salt)
        return prefs.edit()
            .putString(KEY_SALT, salt)
            .putString(KEY_HASH, hash)
            .commit()
    }

    fun verify(pin: String): Boolean {
        val salt = prefs.getString(KEY_SALT, null) ?: return false
        val expected = prefs.getString(KEY_HASH, null) ?: return false
        return MessageDigest.isEqual(
            hashPin(pin, salt).toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8),
        )
    }

    fun clearPin() {
        prefs.edit().remove(KEY_SALT).remove(KEY_HASH).commit()
    }

    companion object {
        private const val KEY_SALT = "pin_salt"
        private const val KEY_HASH = "pin_hash"

        internal fun isValidPinFormat(pin: String): Boolean =
            pin.length in 4..6 && pin.all { it in '0'..'9' }

        internal fun hashPin(pin: String, salt: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest("$salt:$pin".toByteArray(Charsets.UTF_8))
            return bytes.toHex()
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
