package com.openclaw.display

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.util.Locale
import kotlin.math.min

internal object GatewayProtocolConstants {
    const val PROTOCOL_VERSION = 4
    const val MIN_PROTOCOL_VERSION = 4
    const val CLIENT_ID = "openclaw-android"
    const val CLIENT_MODE = "ui"
    const val CLIENT_PLATFORM = "android"
    const val CLIENT_DEVICE_FAMILY = "Android"
    const val CLIENT_DISPLAY_NAME = "OpenClaw Display"
    const val ROLE_OPERATOR = "operator"

    val DEFAULT_SCOPES = listOf("operator.read", "operator.write")
    val DEFAULT_CAPS = listOf("chat-only-assistant-text")

    const val REQUEST_TIMEOUT_MS = 30_000L
    const val CONNECT_TIMEOUT_MS = 30_000L
    const val DEFAULT_TICK_INTERVAL_MS = 30_000L
    const val SILENCE_CLOSE_CODE = 4000
    const val DEVICE_TOKEN_RETRY_DELAY_MS = 250L
    const val INITIAL_RECONNECT_DELAY_MS = 1_000L
    const val MAX_RECONNECT_DELAY_MS = 30_000L
}

data class GatewayErrorDetails(
    val code: String? = null,
    val canRetryWithDeviceToken: Boolean = false,
    val recommendedNextStep: String? = null,
    val pauseReconnect: Boolean? = null,
    val waitForResolution: Boolean = false,
    val reason: String? = null,
    val method: String? = null,
    val requestId: String? = null,
    val deviceId: String? = null,
    val retryable: Boolean = false,
    val retryAfterMs: Int? = null,
    val missingScope: String? = null,
    val requiredScopes: List<String> = emptyList(),
)

data class GatewayErrorShape(
    val code: String,
    val message: String,
    val details: GatewayErrorDetails? = null,
    val retryable: Boolean = false,
    val retryAfterMs: Int? = details?.retryAfterMs,
) {
    val isPairingRequired: Boolean
        get() = (code == "NOT_PAIRED" && details?.code == "PAIRING_REQUIRED") ||
            code.contains("NOT_PAIRED") ||
            details?.code == "PAIRING_REQUIRED"

    val isDeviceTokenRejected: Boolean
        get() = details?.code in setOf(
            "AUTH_DEVICE_TOKEN_MISMATCH",
            "AUTH_DEVICE_TOKEN_STALE",
            "AUTH_DEVICE_TOKEN_LEGACY",
        )

    fun friendlyMessage(): String = when (details?.code) {
        "PAIRING_REQUIRED" -> "此设备等待 Gateway 管理员批准配对。"
        "AUTH_TOKEN_MISMATCH" -> "Gateway Token 不匹配，请检查后重试。"
        "AUTH_TOKEN_MISSING" -> "首次连接需要填写 Gateway Token。"
        "AUTH_DEVICE_TOKEN_MISMATCH", "AUTH_DEVICE_TOKEN_STALE", "AUTH_DEVICE_TOKEN_LEGACY" ->
            "已保存的设备凭证已失效，请填写 Gateway Token 重新配对。"
        "AUTH_SCOPE_MISMATCH" -> "Gateway 拒绝了请求的角色或权限范围（scopes）。"
        "AUTH_RATE_LIMITED" -> "认证尝试过于频繁，请稍后再试。"
        "AUTH_PASSWORD_MISSING", "AUTH_PASSWORD_MISMATCH", "AUTH_PASSWORD_NOT_CONFIGURED" ->
            "Gateway 密码认证失败，请检查认证配置。"
        "MISSING_SCOPE" -> {
            val missing = details?.missingScope?.takeIf { it.isNotBlank() }
            if (missing != null) "缺少权限 scope：$missing" else message
        }
        else -> when {
            code == "UNAVAILABLE" && details?.reason == "startup-sidecars" ->
                "Gateway 正在启动中，稍后自动重试…"
            message.isNotBlank() -> "$code：$message"
            else -> code
        }
    }
}

data class RpcResult(
    val ok: Boolean,
    val payload: JsonObject? = null,
    val error: GatewayErrorShape? = null,
) {
    companion object {
        fun ok(payload: JsonObject?) = RpcResult(ok = true, payload = payload, error = null)
        fun fail(code: String, message: String, retryable: Boolean = false) = RpcResult(
            ok = false,
            payload = null,
            error = GatewayErrorShape(code = code, message = message, retryable = retryable),
        )
    }
}

enum class GatewayConnectAuthSource {
    DEVICE_TOKEN,
    SHARED_TOKEN,
    NONE,
}

data class SelectedConnectAuth(
    val authToken: String?,
    val authDeviceToken: String?,
    val storedToken: String?,
    val storedScopes: List<String>,
    val authSource: GatewayConnectAuthSource,
)

/**
 * Selects connect auth matching OpenClaw GatewaySession.kt precedence:
 * - When an explicit shared token is supplied, authenticate with it first.
 * - On a single trusted retry after AUTH_TOKEN_MISMATCH (canRetryWithDeviceToken=true),
 *   send both token and deviceToken while signing with authToken.
 * - When no explicit shared token is supplied, reuse the stored device token and sign with it.
 */
internal fun selectConnectAuth(
    explicitGatewayToken: String?,
    storedEntry: DeviceAuthEntry?,
    pendingDeviceTokenRetry: Boolean,
    trustedEndpoint: Boolean,
): SelectedConnectAuth {
    val cleanExplicit = explicitGatewayToken?.trim()?.takeIf { it.isNotEmpty() }
    val storedToken = storedEntry?.token?.trim()?.takeIf { it.isNotEmpty() }
    val storedScopes = storedEntry?.scopes.orEmpty()
    val useDeviceRetry = pendingDeviceTokenRetry && cleanExplicit != null && storedToken != null && trustedEndpoint
    val authToken = cleanExplicit ?: storedToken
    val authDeviceToken = if (useDeviceRetry) storedToken else null
    val source = when {
        authDeviceToken != null || (cleanExplicit == null && authToken != null) -> GatewayConnectAuthSource.DEVICE_TOKEN
        authToken != null -> GatewayConnectAuthSource.SHARED_TOKEN
        else -> GatewayConnectAuthSource.NONE
    }
    return SelectedConnectAuth(
        authToken = authToken,
        authDeviceToken = authDeviceToken,
        storedToken = storedToken,
        storedScopes = storedScopes,
        authSource = source,
    )
}

internal fun resolveConnectScopes(
    selectedAuth: SelectedConnectAuth,
    defaultScopes: List<String> = GatewayProtocolConstants.DEFAULT_SCOPES,
): List<String> {
    if (selectedAuth.authSource == GatewayConnectAuthSource.DEVICE_TOKEN && selectedAuth.storedScopes.isNotEmpty()) {
        return selectedAuth.storedScopes
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .sorted()
    }
    return defaultScopes
}

internal fun shouldPauseReconnectAfterAuthFailure(
    error: GatewayErrorShape,
    pendingDeviceTokenRetry: Boolean,
): Boolean {
    val detailCode = error.details?.code
    if (detailCode == "PAIRING_REQUIRED") {
        if (error.details.pauseReconnect == false || error.details.recommendedNextStep == "wait_then_retry") {
            return false
        }
        return true
    }
    if (detailCode == "AUTH_RATE_LIMITED") return true
    when (error.details?.recommendedNextStep) {
        "wait_then_retry" -> return false
        "retry_with_device_token" -> return !pendingDeviceTokenRetry
        "update_auth_configuration", "update_auth_credentials", "review_auth_configuration" -> return true
    }
    if (error.details?.pauseReconnect == true) return true
    return detailCode in setOf(
        "AUTH_TOKEN_MISSING",
        "AUTH_TOKEN_MISMATCH",
        "AUTH_TOKEN_NOT_CONFIGURED",
        "AUTH_DEVICE_TOKEN_MISMATCH",
        "AUTH_DEVICE_TOKEN_STALE",
        "AUTH_DEVICE_TOKEN_LEGACY",
        "AUTH_PASSWORD_MISSING",
        "AUTH_PASSWORD_MISMATCH",
        "AUTH_PASSWORD_NOT_CONFIGURED",
        "AUTH_SCOPE_MISMATCH",
        "AUTH_VERIFIED_USER_REQUIRED",
        "CONTROL_UI_DEVICE_IDENTITY_REQUIRED",
        "DEVICE_IDENTITY_REQUIRED",
        "DEVICE_AUTH_DEVICE_ID_MISMATCH",
        "DEVICE_AUTH_PUBLIC_KEY_INVALID",
    )
}

internal fun computeReconnectDelayMs(
    attempt: Int,
    pendingDeviceTokenRetry: Boolean,
    retryAfterMs: Int? = null,
): Long {
    if (pendingDeviceTokenRetry) {
        return GatewayProtocolConstants.DEVICE_TOKEN_RETRY_DELAY_MS
    }
    if (retryAfterMs != null && retryAfterMs > 0) {
        return retryAfterMs.toLong().coerceIn(250L, GatewayProtocolConstants.MAX_RECONNECT_DELAY_MS)
    }
    val clampedAttempt = attempt.coerceIn(0, 6)
    val exponential = GatewayProtocolConstants.INITIAL_RECONNECT_DELAY_MS shl clampedAttempt
    return min(exponential, GatewayProtocolConstants.MAX_RECONNECT_DELAY_MS)
}

internal fun parseGatewayErrorShape(errorObj: JsonObject?): GatewayErrorShape {
    if (errorObj == null) {
        return GatewayErrorShape(code = "UNAVAILABLE", message = "Unknown gateway error")
    }
    val code = errorObj["code"].asNonBlankStringOrNull() ?: "UNAVAILABLE"
    val message = errorObj["message"].asNonBlankStringOrNull() ?: code
    val topRetryable = errorObj["retryable"].asBooleanSafe() == true
    val topRetryAfterMs = errorObj["retryAfterMs"].asIntSafe()
    val detailObj = errorObj["details"] as? JsonObject
    val details = detailObj?.let { obj ->
        val requiredScopes = (obj["requiredScopes"] as? JsonArray)
            ?.mapNotNull { it.asNonBlankStringOrNull() }
            .orEmpty()
        GatewayErrorDetails(
            code = obj["code"].asNonBlankStringOrNull(),
            canRetryWithDeviceToken = obj["canRetryWithDeviceToken"].asBooleanSafe() == true,
            recommendedNextStep = obj["recommendedNextStep"].asNonBlankStringOrNull(),
            pauseReconnect = obj["pauseReconnect"].asBooleanSafe(),
            waitForResolution = obj["waitForResolution"].asBooleanSafe() == true,
            reason = obj["reason"].asNonBlankStringOrNull() ?: obj["authReason"].asNonBlankStringOrNull(),
            method = obj["method"].asNonBlankStringOrNull(),
            requestId = obj["requestId"].asNonBlankStringOrNull(),
            deviceId = obj["deviceId"].asNonBlankStringOrNull(),
            retryable = obj["retryable"].asBooleanSafe() ?: topRetryable,
            retryAfterMs = obj["retryAfterMs"].asIntSafe() ?: topRetryAfterMs,
            missingScope = obj["missingScope"].asNonBlankStringOrNull(),
            requiredScopes = requiredScopes,
        )
    }
    return GatewayErrorShape(
        code = code,
        message = message,
        details = details,
        retryable = topRetryable || (details?.retryable == true),
        retryAfterMs = topRetryAfterMs ?: details?.retryAfterMs,
    )
}

data class NormalizedGatewayUrl(
    val url: String,
    val gatewayId: String,
    val displayHost: String,
    val isTrustedTls: Boolean,
)

internal object GatewayUrlUtils {
    fun normalizeAndValidate(rawUrl: String): Result<NormalizedGatewayUrl> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("请输入 Gateway WSS URL"))
        }
        val uri = runCatching { URI(trimmed) }.getOrElse {
            return Result.failure(IllegalArgumentException("URL 格式无效：${it.message}"))
        }
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "wss") {
            return Result.failure(IllegalArgumentException("请使用受信任的 wss:// 地址"))
        }
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalArgumentException("URL 缺少有效主机名"))
        val port = if (uri.port > 0) uri.port else 443
        val rawPath = uri.rawPath.orEmpty()
        val normalizedPath = if (rawPath == "/") "" else rawPath.trimEnd('/')
        val portSuffix = if (port == 443) "" else ":$port"
        val canonicalUrl = "wss://${formatHost(host)}$portSuffix$normalizedPath"
        val idPath = if (normalizedPath.isEmpty()) "" else "|$normalizedPath"
        val gatewayId = "wss|${host.lowercase(Locale.US)}|$port$idPath"
        return Result.success(
            NormalizedGatewayUrl(
                url = canonicalUrl,
                gatewayId = gatewayId,
                displayHost = "${host.lowercase(Locale.US)}$portSuffix$normalizedPath",
                isTrustedTls = true,
            )
        )
    }

    private fun formatHost(host: String): String =
        if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
}

internal fun JsonElement?.asNonBlankStringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonElement?.asStringRawOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

internal fun JsonElement?.asBooleanSafe(): Boolean? =
    (this as? JsonPrimitive)?.booleanOrNull

internal fun JsonElement?.asLongSafe(): Long? =
    (this as? JsonPrimitive)?.longOrNull

internal fun JsonElement?.asIntSafe(): Int? =
    (this as? JsonPrimitive)?.intOrNull

internal fun JsonElement?.asObjectSafe(): JsonObject? = this as? JsonObject

internal fun JsonElement?.asArraySafe(): JsonArray? = this as? JsonArray
