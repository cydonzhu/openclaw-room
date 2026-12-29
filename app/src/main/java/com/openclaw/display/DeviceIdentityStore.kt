package com.openclaw.display

import android.content.Context
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.crypto.util.PrivateKeyInfoFactory
import java.security.MessageDigest
import java.security.SecureRandom

data class DeviceIdentity(
    val deviceId: String,
    val publicKeyBase64Url: String,
    val privateKeyPkcs8Base64: String,
)

/** Stored gateway device-token material scoped by gateway, device id, and role. */
data class DeviceAuthEntry(
    val token: String,
    val role: String,
    val scopes: List<String>,
    val updatedAtMs: Long,
)

@Serializable
private data class PersistedDeviceAuthMetadata(
    val scopes: List<String> = emptyList(),
    val updatedAtMs: Long = 0L,
)

/** Persistence interface used by GatewayClient for scoped role device tokens. */
interface DeviceAuthTokenStore {
    fun loadEntry(gatewayId: String, deviceId: String, role: String): DeviceAuthEntry?

    fun saveToken(
        gatewayId: String,
        deviceId: String,
        role: String,
        token: String,
        scopes: List<String> = emptyList(),
        replacesStoredToken: String? = null,
    ): Boolean

    fun clearToken(
        gatewayId: String,
        deviceId: String,
        role: String,
        onlyIfToken: String? = null,
    )
}

private const val PREFS_SECURE_NAME = "openclaw_display_secure"
private const val KEY_DEVICE_IDENTITY = "device_identity"
private const val DEVICE_TOKEN_KEY_PREFIX = "gateway.deviceToken."
private const val DEVICE_TOKEN_META_KEY_PREFIX = "gateway.deviceTokenMeta."

class DeviceIdentityStore(context: Context) : DeviceAuthTokenStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val prefs = EncryptedSharedPreferences.create(
        context.applicationContext,
        PREFS_SECURE_NAME,
        MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun loadOrCreate(): DeviceIdentity = synchronized(lock) {
        val saved = prefs.getString(KEY_DEVICE_IDENTITY, null)
        if (saved != null) {
            val parts = saved.split(".")
            if (parts.size == 3 && parts.all { it.isNotBlank() }) {
                return@synchronized DeviceIdentity(parts[0], parts[1], parts[2])
            }
        }
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(SecureRandom()))
        val pair = generator.generateKeyPair()
        val pub = (pair.public as Ed25519PublicKeyParameters).encoded
        val priv = pair.private as Ed25519PrivateKeyParameters
        val pkcs8 = PrivateKeyInfoFactory.createPrivateKeyInfo(priv).encoded
        val id = MessageDigest.getInstance("SHA-256").digest(pub).joinToString("") { "%02x".format(it) }
        val identity = DeviceIdentity(
            deviceId = id,
            publicKeyBase64Url = Base64.encodeToString(pub, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            privateKeyPkcs8Base64 = Base64.encodeToString(pkcs8, Base64.NO_WRAP),
        )
        prefs.edit()
            .putString(
                KEY_DEVICE_IDENTITY,
                "${identity.deviceId}.${identity.publicKeyBase64Url}.${identity.privateKeyPkcs8Base64}",
            )
            .commit()
        identity
    }

    fun sign(payload: String): String {
        val identity = loadOrCreate()
        val pkcs8 = Base64.decode(identity.privateKeyPkcs8Base64, Base64.DEFAULT)
        val rawPrivate = DEROctetString.getInstance(
            PrivateKeyInfo.getInstance(pkcs8).parsePrivateKey(),
        ).octets
        val privateKey = Ed25519PrivateKeyParameters(rawPrivate, 0)
        val signer = Ed25519Signer()
        signer.init(true, privateKey)
        val bytes = payload.toByteArray(Charsets.UTF_8)
        signer.update(bytes, 0, bytes.size)
        return Base64.encodeToString(
            signer.generateSignature(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

    override fun loadEntry(gatewayId: String, deviceId: String, role: String): DeviceAuthEntry? = synchronized(lock) {
        val token = prefs.getString(tokenKey(gatewayId, deviceId, role), null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return@synchronized null
        val metadata = prefs.getString(metadataKey(gatewayId, deviceId, role), null)
            ?.let { raw -> runCatching { json.decodeFromString<PersistedDeviceAuthMetadata>(raw) }.getOrNull() }
        DeviceAuthEntry(
            token = token,
            role = normalizeRole(role),
            scopes = metadata?.scopes ?: emptyList(),
            updatedAtMs = metadata?.updatedAtMs ?: 0L,
        )
    }

    override fun saveToken(
        gatewayId: String,
        deviceId: String,
        role: String,
        token: String,
        scopes: List<String>,
        replacesStoredToken: String?,
    ): Boolean = synchronized(lock) {
        val trimmedToken = token.trim()
        if (trimmedToken.isEmpty()) return@synchronized false
        if (replacesStoredToken != null && loadEntry(gatewayId, deviceId, role)?.token != replacesStoredToken.trim()) {
            return@synchronized false
        }
        val normalizedScopes = scopes
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .sorted()
        val metadata = PersistedDeviceAuthMetadata(
            scopes = normalizedScopes,
            updatedAtMs = System.currentTimeMillis(),
        )
        prefs.edit()
            .putString(tokenKey(gatewayId, deviceId, role), trimmedToken)
            .putString(metadataKey(gatewayId, deviceId, role), json.encodeToString(metadata))
            .commit()
    }

    override fun clearToken(
        gatewayId: String,
        deviceId: String,
        role: String,
        onlyIfToken: String?,
    ) = synchronized(lock) {
        if (onlyIfToken != null && loadEntry(gatewayId, deviceId, role)?.token != onlyIfToken.trim()) {
            return@synchronized
        }
        prefs.edit()
            .remove(tokenKey(gatewayId, deviceId, role))
            .remove(metadataKey(gatewayId, deviceId, role))
            .commit()
    }

    private fun tokenKey(gatewayId: String, deviceId: String, role: String): String =
        "$DEVICE_TOKEN_KEY_PREFIX${keySuffix(gatewayId, deviceId, role)}"

    private fun metadataKey(gatewayId: String, deviceId: String, role: String): String =
        "$DEVICE_TOKEN_META_KEY_PREFIX${keySuffix(gatewayId, deviceId, role)}"

    private fun keySuffix(gatewayId: String, deviceId: String, role: String): String {
        val gw = gatewayId.trim().also { require(it.isNotEmpty()) }
        return "$gw.${deviceId.trim().lowercase()}.${normalizeRole(role)}"
    }

    private fun normalizeRole(role: String): String = role.trim().lowercase()
}

/** Non-secret UI preferences persisted across app restarts. */
data class ConnectionSettings(
    val gatewayUrl: String = "",
    val sessionKey: String = "main",
    val keepScreenOn: Boolean = true,
)

class ConnectionSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "openclaw_display_settings",
        Context.MODE_PRIVATE,
    )

    fun load(): ConnectionSettings = ConnectionSettings(
        gatewayUrl = prefs.getString("gateway_url", "").orEmpty(),
        sessionKey = prefs.getString("session_key", "main")?.takeIf { it.isNotBlank() } ?: "main",
        keepScreenOn = prefs.getBoolean("keep_screen_on", true),
    )

    fun save(settings: ConnectionSettings) {
        prefs.edit()
            .putString("gateway_url", settings.gatewayUrl.trim())
            .putString("session_key", settings.sessionKey.trim().ifEmpty { "main" })
            .putBoolean("keep_screen_on", settings.keepScreenOn)
            .apply()
    }
}
