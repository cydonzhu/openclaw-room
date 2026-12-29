package com.openclaw.display

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun normalizeAndValidateAcceptsWssAndBuildsStableId() {
        val result = GatewayUrlUtils.normalizeAndValidate("  wss://MyHost.Example.com:8443/gw/  ")
        assertTrue(result.isSuccess)
        val normalized = result.getOrThrow()
        assertEquals("wss://MyHost.Example.com:8443/gw", normalized.url)
        assertEquals("wss|myhost.example.com|8443|/gw", normalized.gatewayId)
        assertEquals("myhost.example.com:8443/gw", normalized.displayHost)
    }

    @Test
    fun normalizeAndValidateRejectsCleartextWs() {
        val result = GatewayUrlUtils.normalizeAndValidate("ws://192.168.1.10:18789")
        assertTrue(result.isFailure)
    }

    @Test
    fun selectConnectAuthPrefersExplicitThenStoredAndRetriesOnceWithDeviceToken() {
        val stored = DeviceAuthEntry(
            token = "dev-tok",
            role = "operator",
            scopes = listOf("operator.write", "operator.read"),
            updatedAtMs = 1L,
        )

        val initialShared = selectConnectAuth(
            explicitGatewayToken = "shared-tok",
            storedEntry = stored,
            pendingDeviceTokenRetry = false,
            trustedEndpoint = true,
        )
        assertEquals(GatewayConnectAuthSource.SHARED_TOKEN, initialShared.authSource)
        assertEquals("shared-tok", initialShared.authToken)
        assertNull(initialShared.authDeviceToken)

        val retryWithDevice = selectConnectAuth(
            explicitGatewayToken = "shared-tok",
            storedEntry = stored,
            pendingDeviceTokenRetry = true,
            trustedEndpoint = true,
        )
        assertEquals(GatewayConnectAuthSource.DEVICE_TOKEN, retryWithDevice.authSource)
        assertEquals("shared-tok", retryWithDevice.authToken)
        assertEquals("dev-tok", retryWithDevice.authDeviceToken)

        val reconnectStored = selectConnectAuth(
            explicitGatewayToken = null,
            storedEntry = stored,
            pendingDeviceTokenRetry = false,
            trustedEndpoint = true,
        )
        assertEquals(GatewayConnectAuthSource.DEVICE_TOKEN, reconnectStored.authSource)
        assertEquals("dev-tok", reconnectStored.authToken)
        assertNull(reconnectStored.authDeviceToken)
        assertEquals(listOf("operator.read", "operator.write"), resolveConnectScopes(reconnectStored))
    }

    @Test
    fun parseGatewayErrorShapeExtractsPairingAndRetryMetadata() {
        val obj = json.parseToJsonElement(
            """
            {
              "code": "NOT_PAIRED",
              "message": "pairing required",
              "details": {
                "code": "PAIRING_REQUIRED",
                "requestId": "req-123",
                "deviceId": "dev-456",
                "waitForResolution": true
              }
            }
            """.trimIndent()
        ).jsonObject
        val err = parseGatewayErrorShape(obj)
        assertTrue(err.isPairingRequired)
        assertEquals("req-123", err.details?.requestId)
        assertEquals("dev-456", err.details?.deviceId)
        assertTrue(err.details?.waitForResolution == true)
        assertTrue(shouldPauseReconnectAfterAuthFailure(err, pendingDeviceTokenRetry = false))
    }

    @Test
    fun authMismatchPauseAndBackoffRules() {
        val mismatch = GatewayErrorShape(
            code = "UNAUTHORIZED",
            message = "token mismatch",
            details = GatewayErrorDetails(
                code = "AUTH_TOKEN_MISMATCH",
                canRetryWithDeviceToken = true,
                recommendedNextStep = "retry_with_device_token",
            ),
        )
        assertFalse(shouldPauseReconnectAfterAuthFailure(mismatch, pendingDeviceTokenRetry = true))
        assertTrue(shouldPauseReconnectAfterAuthFailure(mismatch, pendingDeviceTokenRetry = false))
        assertEquals(250L, computeReconnectDelayMs(attempt = 3, pendingDeviceTokenRetry = true))
        assertEquals(1_000L, computeReconnectDelayMs(attempt = 0, pendingDeviceTokenRetry = false))
        assertEquals(4_000L, computeReconnectDelayMs(attempt = 2, pendingDeviceTokenRetry = false))
        assertEquals(30_000L, computeReconnectDelayMs(attempt = 10, pendingDeviceTokenRetry = false))
    }
}
