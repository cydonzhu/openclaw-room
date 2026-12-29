package com.openclaw.display

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceAuthPayloadTest {
    @Test
    fun buildV3MatchesCanonicalFormatAndNormalizesAsciiOnly() {
        val payload = DeviceAuthPayload.buildV3(
            deviceId = "abc123",
            clientId = "openclaw-android",
            clientMode = "ui",
            role = "operator",
            scopes = listOf("operator.read", "operator.write"),
            signedAtMs = 1737264000000L,
            token = "tok_xyz",
            nonce = "nonce-1",
            platform = "  Android  ",
            deviceFamily = "Huawei-P20",
        )
        assertEquals(
            "v3|abc123|openclaw-android|ui|operator|operator.read,operator.write|1737264000000|tok_xyz|nonce-1|android|huawei-p20",
            payload,
        )
    }

    @Test
    fun buildV3HandlesNullOptionalFields() {
        val payload = DeviceAuthPayload.buildV3(
            deviceId = "id",
            clientId = "openclaw-android",
            clientMode = "ui",
            role = "operator",
            scopes = emptyList(),
            signedAtMs = 0L,
            token = null,
            nonce = "n",
            platform = null,
            deviceFamily = "  设备A ",
        )
        assertEquals("v3|id|openclaw-android|ui|operator||0||n||设备a", payload)
    }
}
