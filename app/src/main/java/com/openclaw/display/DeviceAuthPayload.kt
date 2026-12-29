package com.openclaw.display

/**
 * Canonical device-auth payload builder aligned with OpenClaw Gateway verification rules.
 */
internal object DeviceAuthPayload {
    /** Builds the canonical v3 auth string signed by device registration and reconnect flows. */
    fun buildV3(
        deviceId: String,
        clientId: String,
        clientMode: String,
        role: String,
        scopes: List<String>,
        signedAtMs: Long,
        token: String?,
        nonce: String,
        platform: String?,
        deviceFamily: String?,
    ): String = listOf(
        "v3",
        deviceId,
        clientId,
        clientMode,
        role,
        scopes.joinToString(","),
        signedAtMs.toString(),
        token.orEmpty(),
        nonce,
        normalizeMetadataField(platform),
        normalizeMetadataField(deviceFamily),
    ).joinToString("|")

    /** Lowercases ASCII A-Z deterministically without locale-sensitive conversions. */
    internal fun normalizeMetadataField(value: String?): String {
        val trimmed = value?.trim().orEmpty()
        val out = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            out.append(if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch)
        }
        return out.toString()
    }
}
