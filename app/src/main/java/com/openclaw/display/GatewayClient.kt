package com.openclaw.display

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class GatewayHelloSummary(
    val serverHost: String?,
    val serverVersion: String?,
    val connId: String?,
    val mainSessionKey: String?,
    val authRole: String,
    val authScopes: List<String>,
    val tickIntervalMs: Long,
    val capabilities: Set<String>,
    val methods: Set<String>,
    val usingStoredDeviceToken: Boolean,
)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val host: String) : ConnectionState
    data class WaitingChallenge(val host: String) : ConnectionState
    data class Authenticating(val host: String, val authSource: GatewayConnectAuthSource) : ConnectionState
    data class PairingRequired(
        val host: String,
        val requestId: String?,
        val deviceId: String,
        val waitingLive: Boolean,
        val message: String,
    ) : ConnectionState
    data class Connected(val host: String, val hello: GatewayHelloSummary) : ConnectionState
    data class Reconnecting(val host: String, val attempt: Int, val delayMs: Long, val reason: String) : ConnectionState
    data class AuthFailed(val host: String, val error: GatewayErrorShape, val tokenCleared: Boolean = false) : ConnectionState
}

sealed interface GatewayEvent {
    data class Chat(val event: ParsedChatEvent) : GatewayEvent
    data object SessionsChanged : GatewayEvent
    data class PairingResolved(val decision: String) : GatewayEvent
    data class SeqGap(val expected: Long, val received: Long) : GatewayEvent
    data class Shutdown(val reason: String?) : GatewayEvent
}

class GatewayClient(
    private val identityStore: DeviceIdentityStore,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    constructor(context: Context) : this(DeviceIdentityStore(context))

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val liveTextProjection = GatewayLiveTextProjection()

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<GatewayEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<GatewayEvent> = _events.asSharedFlow()

    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<RpcResult>>()
    private val socketGeneration = AtomicInteger(0)
    private val lastActivityAtMs = AtomicLong(0L)
    private val lastEventSeq = AtomicLong(-1L)
    private val closedByUser = AtomicBoolean(true)

    @Volatile
    private var currentSocket: WebSocket? = null

    @Volatile
    private var currentTarget: DesiredConnection? = null

    @Volatile
    private var tickIntervalMs: Long = GatewayProtocolConstants.DEFAULT_TICK_INTERVAL_MS

    @Volatile
    private var reconnectAttempt: Int = 0

    @Volatile
    private var reconnectJob: Job? = null

    @Volatile
    private var watchdogJob: Job? = null

    @Volatile
    private var awaitingPairingDecision: Boolean = false

    private data class DesiredConnection(
        val normalized: NormalizedGatewayUrl,
        val explicitGatewayToken: String?,
        @Volatile var pendingDeviceTokenRetry: Boolean = false,
        @Volatile var deviceTokenRetryBudgetUsed: Boolean = false,
    )

    val deviceIdentity: DeviceIdentity
        get() = identityStore.loadOrCreate()

    fun hasStoredDeviceToken(rawUrl: String): Boolean {
        val normalized = GatewayUrlUtils.normalizeAndValidate(rawUrl).getOrNull() ?: return false
        val id = identityStore.loadOrCreate().deviceId
        return identityStore.loadEntry(normalized.gatewayId, id, GatewayProtocolConstants.ROLE_OPERATOR) != null
    }

    fun storedDeviceTokenScopes(rawUrl: String): List<String> {
        val normalized = GatewayUrlUtils.normalizeAndValidate(rawUrl).getOrNull() ?: return emptyList()
        val id = identityStore.loadOrCreate().deviceId
        return identityStore.loadEntry(normalized.gatewayId, id, GatewayProtocolConstants.ROLE_OPERATOR)?.scopes.orEmpty()
    }

    fun clearStoredDeviceToken(rawUrl: String) {
        val normalized = GatewayUrlUtils.normalizeAndValidate(rawUrl).getOrNull() ?: return
        val id = identityStore.loadOrCreate().deviceId
        identityStore.clearToken(normalized.gatewayId, id, GatewayProtocolConstants.ROLE_OPERATOR)
    }

    fun connect(rawUrl: String, explicitGatewayToken: String?): Result<NormalizedGatewayUrl> {
        val normalized = GatewayUrlUtils.normalizeAndValidate(rawUrl).getOrElse {
            return Result.failure(it)
        }
        val cleanToken = explicitGatewayToken?.trim()?.takeIf { it.isNotEmpty() }
        val device = identityStore.loadOrCreate()
        val storedEntry = identityStore.loadEntry(
            normalized.gatewayId,
            device.deviceId,
            GatewayProtocolConstants.ROLE_OPERATOR,
        )
        if (cleanToken == null && storedEntry == null) {
            return Result.failure(IllegalArgumentException("首次连接或重新配对需要填写 Gateway Token"))
        }

        cancelBackgroundJobs()
        closedByUser.set(false)
        awaitingPairingDecision = false
        reconnectAttempt = 0
        currentTarget = DesiredConnection(
            normalized = normalized,
            explicitGatewayToken = cleanToken,
        )
        openSocket(currentTarget!!)
        return Result.success(normalized)
    }

    fun disconnect() {
        closedByUser.set(true)
        awaitingPairingDecision = false
        currentTarget = null
        cancelBackgroundJobs()
        failAllPending("DISCONNECTED", "连接已断开")
        liveTextProjection.reset()
        closeCurrentSocket(1000, "user disconnect")
        _state.value = ConnectionState.Disconnected
    }

    fun seedStreamingBaseline(runId: String, sessionKey: String?, text: String) {
        liveTextProjection.seedBaseline(runId, sessionKey, text)
    }

    fun resetStreamingProjection() {
        liveTextProjection.reset()
    }

    fun shutdown() {
        disconnect()
        scope.cancel()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    suspend fun request(
        method: String,
        params: JsonObject = buildJsonObject {},
        timeoutMs: Long = GatewayProtocolConstants.REQUEST_TIMEOUT_MS,
    ): RpcResult {
        val ws = currentSocket ?: return RpcResult.fail("DISCONNECTED", "Gateway 尚未连接", retryable = true)
        if (_state.value !is ConnectionState.Connected && method != "connect") {
            return RpcResult.fail("DISCONNECTED", "Gateway 尚未完成认证连接", retryable = true)
        }
        return sendRequest(ws, method, params, timeoutMs)
    }

    suspend fun sendChat(
        sessionKey: String,
        message: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): RpcResult {
        val params = buildJsonObject {
            put("sessionKey", sessionKey)
            put("message", message)
            put("idempotencyKey", idempotencyKey)
        }
        return request("chat.send", params)
    }

    suspend fun abortChat(sessionKey: String, runId: String? = null): RpcResult {
        val params = buildJsonObject {
            put("sessionKey", sessionKey)
            runId?.takeIf { it.isNotBlank() }?.let { put("runId", it) }
        }
        return request("chat.abort", params)
    }

    suspend fun fetchHistory(sessionKey: String, limit: Int = 100): RpcResult {
        val params = buildJsonObject {
            put("sessionKey", sessionKey)
            put("limit", limit)
        }
        return request("chat.history", params)
    }

    suspend fun listSessions(limit: Int = 60): RpcResult {
        val params = buildJsonObject {
            put("limit", limit)
            put("rowMode", "compact")
        }
        return request("sessions.list", params)
    }

    suspend fun subscribeSessions(limit: Int = 60): RpcResult {
        val params = buildJsonObject {
            put("limit", limit)
            put("rowMode", "compact")
        }
        return request("sessions.subscribe", params)
    }

    suspend fun subscribeSessionMessages(sessionKey: String): RpcResult {
        val params = buildJsonObject {
            put("key", sessionKey)
        }
        return request("sessions.messages.subscribe", params)
    }

    private fun openSocket(target: DesiredConnection) {
        val generation = socketGeneration.incrementAndGet()
        closeCurrentSocket(1000, "reconnect")
        failAllPending("DISCONNECTED", "连接正在重置")
        liveTextProjection.reset()
        lastEventSeq.set(-1L)
        tickIntervalMs = GatewayProtocolConstants.DEFAULT_TICK_INTERVAL_MS
        lastActivityAtMs.set(System.currentTimeMillis())

        _state.value = ConnectionState.Connecting(target.normalized.displayHost)
        val req = Request.Builder().url(target.normalized.url).build()
        val socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrent(generation)) return
                lastActivityAtMs.set(System.currentTimeMillis())
                _state.value = ConnectionState.WaitingChallenge(target.normalized.displayHost)
                startWatchdog(generation, target)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!isCurrent(generation)) return
                lastActivityAtMs.set(System.currentTimeMillis())
                val frame = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
                handleFrame(generation, webSocket, target, frame)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!isCurrent(generation)) return
                handleSocketClosed(generation, target, t.message ?: "连接中断")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!isCurrent(generation)) return
                val detail = reason.takeIf { it.isNotBlank() } ?: "连接关闭 ($code)"
                handleSocketClosed(generation, target, detail)
            }
        })
        currentSocket = socket
    }

    private fun handleFrame(
        generation: Int,
        ws: WebSocket,
        target: DesiredConnection,
        frame: JsonObject,
    ) {
        when (frame["type"].asNonBlankStringOrNull()) {
            "event" -> handleEventFrame(generation, ws, target, frame)
            "res" -> {
                val id = frame["id"].asNonBlankStringOrNull() ?: return
                val deferred = pendingRequests.remove(id) ?: return
                val ok = frame["ok"].asBooleanSafe() == true
                if (ok) {
                    deferred.complete(RpcResult.ok(frame["payload"].asObjectSafe()))
                } else {
                    deferred.complete(
                        RpcResult(
                            ok = false,
                            payload = null,
                            error = parseGatewayErrorShape(frame["error"].asObjectSafe()),
                        )
                    )
                }
            }
        }
    }

    private fun handleEventFrame(
        generation: Int,
        ws: WebSocket,
        target: DesiredConnection,
        frame: JsonObject,
    ) {
        val eventName = frame["event"].asNonBlankStringOrNull() ?: return
        val payload = frame["payload"].asObjectSafe() ?: buildJsonObject {}

        val seq = frame["seq"].asLongSafe()
        val shouldCheckGap = seq != null && eventName != "connect.challenge"
        var seqGap: Pair<Long, Long>? = null
        if (shouldCheckGap && seq != null) {
            val prev = lastEventSeq.getAndSet(seq)
            if (prev >= 0 && seq > prev + 1) {
                seqGap = (prev + 1) to seq
            }
        }

        when (eventName) {
            "connect.challenge" -> {
                val nonce = payload["nonce"].asNonBlankStringOrNull()
                val signedAt = payload["ts"].asLongSafe()
                if (nonce == null || signedAt == null || signedAt < 0L) {
                    handleAuthFailure(
                        target = target,
                        error = GatewayErrorShape(
                            code = "PROTOCOL_ERROR",
                            message = "Gateway challenge 缺少有效的 nonce 或时间戳",
                        ),
                        selectedAuth = null,
                        deviceId = identityStore.loadOrCreate().deviceId,
                    )
                    return
                }
                scope.launch {
                    if (!isCurrent(generation)) return@launch
                    performConnectHandshake(generation, ws, target, nonce, signedAt)
                }
            }
            "tick" -> {
                // Watchdog already tracks lastActivityAtMs.
            }
            "chat" -> {
                Log.d(
                    TAG,
                    "event=chat state=${payload["state"].asNonBlankStringOrNull()} runId=${payload["runId"].asNonBlankStringOrNull()} sessionKey=${payload["sessionKey"].asNonBlankStringOrNull()}",
                )
                val parsed = parseChatEvent(payload, liveTextProjection)
                if (parsed !is ParsedChatEvent.Ignored) {
                    _events.tryEmit(GatewayEvent.Chat(parsed))
                }
            }
            "sessions.changed" -> {
                _events.tryEmit(GatewayEvent.SessionsChanged)
            }
            "device.pair.resolved" -> {
                val decision = payload["decision"].asNonBlankStringOrNull()?.lowercase(Locale.US).orEmpty()
                awaitingPairingDecision = false
                _events.tryEmit(GatewayEvent.PairingResolved(decision))
                if (decision == "approved") {
                    reconnectAttempt = 0
                    scheduleReconnect(target, delayOverrideMs = 200L, reason = "配对已批准，正在重连…")
                } else {
                    val msg = when (decision) {
                        "rejected" -> "配对请求已被管理员拒绝"
                        "expired" -> "配对请求已过期，请重新发起连接"
                        else -> "配对已结束（$decision）"
                    }
                    _state.value = ConnectionState.PairingRequired(
                        host = target.normalized.displayHost,
                        requestId = null,
                        deviceId = identityStore.loadOrCreate().deviceId,
                        waitingLive = false,
                        message = msg,
                    )
                }
            }
            "shutdown" -> {
                _events.tryEmit(GatewayEvent.Shutdown(payload["reason"].asNonBlankStringOrNull()))
            }
        }

        // Process terminal chat frame before signaling seq gap (per Gateway transport spec).
        if (seqGap != null) {
            _events.tryEmit(GatewayEvent.SeqGap(expected = seqGap.first, received = seqGap.second))
        }
    }

    private suspend fun performConnectHandshake(
        generation: Int,
        ws: WebSocket,
        target: DesiredConnection,
        nonce: String,
        signedAt: Long,
    ) {
        val device = identityStore.loadOrCreate()
        val storedEntry = identityStore.loadEntry(
            target.normalized.gatewayId,
            device.deviceId,
            GatewayProtocolConstants.ROLE_OPERATOR,
        )
        val selectedAuth = selectConnectAuth(
            explicitGatewayToken = target.explicitGatewayToken,
            storedEntry = storedEntry,
            pendingDeviceTokenRetry = target.pendingDeviceTokenRetry,
            trustedEndpoint = target.normalized.isTrustedTls,
        )
        if (selectedAuth.authToken == null) {
            handleAuthFailure(
                target = target,
                error = GatewayErrorShape(
                    code = "AUTH_REQUIRED",
                    message = "首次连接需要填写 Gateway Token",
                    details = GatewayErrorDetails(code = "AUTH_TOKEN_MISSING"),
                ),
                selectedAuth = selectedAuth,
                deviceId = device.deviceId,
            )
            return
        }

        val scopes = resolveConnectScopes(selectedAuth)
        val signedPayload = DeviceAuthPayload.buildV3(
            deviceId = device.deviceId,
            clientId = GatewayProtocolConstants.CLIENT_ID,
            clientMode = GatewayProtocolConstants.CLIENT_MODE,
            role = GatewayProtocolConstants.ROLE_OPERATOR,
            scopes = scopes,
            signedAtMs = signedAt,
            token = selectedAuth.authToken,
            nonce = nonce,
            platform = GatewayProtocolConstants.CLIENT_PLATFORM,
            deviceFamily = GatewayProtocolConstants.CLIENT_DEVICE_FAMILY,
        )
        val signature = identityStore.sign(signedPayload)
        val params = buildJsonObject {
            put("minProtocol", GatewayProtocolConstants.MIN_PROTOCOL_VERSION)
            put("maxProtocol", GatewayProtocolConstants.PROTOCOL_VERSION)
            put("client", buildJsonObject {
                put("id", GatewayProtocolConstants.CLIENT_ID)
                put("version", BuildConfig.VERSION_NAME)
                put("platform", GatewayProtocolConstants.CLIENT_PLATFORM)
                put("mode", GatewayProtocolConstants.CLIENT_MODE)
                put("displayName", GatewayProtocolConstants.CLIENT_DISPLAY_NAME)
                put("deviceFamily", GatewayProtocolConstants.CLIENT_DEVICE_FAMILY)
            })
            put("role", GatewayProtocolConstants.ROLE_OPERATOR)
            put("scopes", JsonArray(scopes.map(::JsonPrimitive)))
            put("caps", JsonArray(GatewayProtocolConstants.DEFAULT_CAPS.map(::JsonPrimitive)))
            put("commands", JsonArray(emptyList()))
            put("permissions", buildJsonObject {})
            put("auth", buildJsonObject {
                put("token", selectedAuth.authToken)
                selectedAuth.authDeviceToken?.let { put("deviceToken", it) }
            })
            put("locale", Locale.getDefault().toLanguageTag())
            put("userAgent", "openclaw-display/${BuildConfig.VERSION_NAME}")
            put("device", buildJsonObject {
                put("id", device.deviceId)
                put("publicKey", device.publicKeyBase64Url)
                put("signature", signature)
                put("signedAt", signedAt)
                put("nonce", nonce)
            })
        }

        _state.value = ConnectionState.Authenticating(target.normalized.displayHost, selectedAuth.authSource)
        val res = sendRequest(ws, "connect", params, GatewayProtocolConstants.CONNECT_TIMEOUT_MS)
        if (!isCurrent(generation)) return

        if (res.ok) {
            val payload = res.payload ?: buildJsonObject {}
            target.pendingDeviceTokenRetry = false
            target.deviceTokenRetryBudgetUsed = false
            awaitingPairingDecision = false
            reconnectAttempt = 0
            val hello = handleHelloOk(target, device.deviceId, selectedAuth, payload)
            tickIntervalMs = hello.tickIntervalMs
            lastActivityAtMs.set(System.currentTimeMillis())
            _state.value = ConnectionState.Connected(target.normalized.displayHost, hello)
        } else {
            val error = res.error ?: GatewayErrorShape("UNAVAILABLE", "connect failed")
            handleAuthFailure(target, error, selectedAuth, device.deviceId)
        }
    }

    private fun handleHelloOk(
        target: DesiredConnection,
        deviceId: String,
        selectedAuth: SelectedConnectAuth,
        payload: JsonObject,
    ): GatewayHelloSummary {
        val server = payload["server"].asObjectSafe()
        val auth = payload["auth"].asObjectSafe()
        val features = payload["features"].asObjectSafe()
        val policy = payload["policy"].asObjectSafe()
        val snapshot = payload["snapshot"].asObjectSafe()
        val sessionDefaults = snapshot?.get("sessionDefaults").asObjectSafe()

        val authRole = auth?.get("role").asNonBlankStringOrNull() ?: GatewayProtocolConstants.ROLE_OPERATOR
        val authScopes = auth?.get("scopes").asArraySafe()
            ?.mapNotNull { it.asNonBlankStringOrNull() }
            .orEmpty()
        val issuedDeviceToken = auth?.get("deviceToken").asNonBlankStringOrNull()

        if (issuedDeviceToken != null) {
            val sameStoredToken = issuedDeviceToken == selectedAuth.storedToken &&
                authRole.equals(GatewayProtocolConstants.ROLE_OPERATOR, ignoreCase = true)
            val scopesToPersist = when {
                sameStoredToken && selectedAuth.authSource == GatewayConnectAuthSource.DEVICE_TOKEN ->
                    selectedAuth.storedScopes.ifEmpty { authScopes }
                sameStoredToken ->
                    (selectedAuth.storedScopes + authScopes).distinct().sorted()
                else -> authScopes
            }
            val replacesToken = if (selectedAuth.storedToken != null && selectedAuth.storedToken != issuedDeviceToken) {
                selectedAuth.storedToken
            } else {
                null
            }
            identityStore.saveToken(
                gatewayId = target.normalized.gatewayId,
                deviceId = deviceId,
                role = authRole,
                token = issuedDeviceToken,
                scopes = scopesToPersist,
                replacesStoredToken = replacesToken,
            )
        }

        val capabilities = features?.get("capabilities").asArraySafe()
            ?.mapNotNull { it.asNonBlankStringOrNull() }
            ?.toSet()
            .orEmpty()
        val methods = features?.get("methods").asArraySafe()
            ?.mapNotNull { it.asNonBlankStringOrNull() }
            ?.toSet()
            .orEmpty()
        val serverTick = policy?.get("tickIntervalMs").asLongSafe()
            ?.coerceIn(5_000L, 120_000L)
            ?: GatewayProtocolConstants.DEFAULT_TICK_INTERVAL_MS

        return GatewayHelloSummary(
            serverHost = server?.get("host").asNonBlankStringOrNull(),
            serverVersion = server?.get("version").asNonBlankStringOrNull(),
            connId = server?.get("connId").asNonBlankStringOrNull(),
            mainSessionKey = sessionDefaults?.get("mainSessionKey").asNonBlankStringOrNull(),
            authRole = authRole,
            authScopes = authScopes,
            tickIntervalMs = serverTick,
            capabilities = capabilities,
            methods = methods,
            usingStoredDeviceToken = selectedAuth.authSource == GatewayConnectAuthSource.DEVICE_TOKEN,
        )
    }

    private fun handleAuthFailure(
        target: DesiredConnection,
        error: GatewayErrorShape,
        selectedAuth: SelectedConnectAuth?,
        deviceId: String,
    ) {
        if (error.isPairingRequired) {
            val waitLive = error.details?.waitForResolution == true
            awaitingPairingDecision = waitLive
            _state.value = ConnectionState.PairingRequired(
                host = target.normalized.displayHost,
                requestId = error.details?.requestId,
                deviceId = error.details?.deviceId ?: deviceId,
                waitingLive = waitLive,
                message = error.friendlyMessage(),
            )
            if (!waitLive) {
                val shouldRetry = !shouldPauseReconnectAfterAuthFailure(error, target.pendingDeviceTokenRetry)
                if (shouldRetry) {
                    scheduleReconnect(target, reason = "等待设备配对批准，稍后自动重试…")
                } else {
                    stopWatchdog()
                    closeCurrentSocket(1000, "pairing required")
                }
            }
            return
        }

        val canRetryDeviceToken = selectedAuth != null &&
            !target.deviceTokenRetryBudgetUsed &&
            selectedAuth.authDeviceToken == null &&
            !target.explicitGatewayToken.isNullOrBlank() &&
            !selectedAuth.storedToken.isNullOrBlank() &&
            target.normalized.isTrustedTls &&
            error.details?.canRetryWithDeviceToken == true

        if (canRetryDeviceToken) {
            target.pendingDeviceTokenRetry = true
            target.deviceTokenRetryBudgetUsed = true
            scheduleReconnect(
                target = target,
                delayOverrideMs = GatewayProtocolConstants.DEVICE_TOKEN_RETRY_DELAY_MS,
                reason = "正在尝试使用已保存的设备凭证重连…",
            )
            return
        }

        var tokenCleared = false
        if (selectedAuth?.authSource == GatewayConnectAuthSource.DEVICE_TOKEN && error.isDeviceTokenRejected) {
            identityStore.clearToken(
                gatewayId = target.normalized.gatewayId,
                deviceId = deviceId,
                role = GatewayProtocolConstants.ROLE_OPERATOR,
                onlyIfToken = selectedAuth.storedToken,
            )
            tokenCleared = true
        }

        val pause = tokenCleared || shouldPauseReconnectAfterAuthFailure(error, target.pendingDeviceTokenRetry)
        if (pause) {
            stopWatchdog()
            closeCurrentSocket(1000, "auth paused")
            _state.value = ConnectionState.AuthFailed(
                host = target.normalized.displayHost,
                error = error,
                tokenCleared = tokenCleared,
            )
        } else {
            scheduleReconnect(
                target = target,
                delayOverrideMs = error.retryAfterMs?.toLong(),
                reason = error.friendlyMessage(),
            )
        }
    }

    private fun handleSocketClosed(generation: Int, target: DesiredConnection, reason: String) {
        if (!isCurrent(generation)) return
        stopWatchdog()
        failAllPending("DISCONNECTED", reason)
        currentSocket = null

        if (closedByUser.get()) {
            _state.value = ConnectionState.Disconnected
            return
        }
        val currentState = _state.value
        if (currentState is ConnectionState.AuthFailed) return
        if (currentState is ConnectionState.PairingRequired && !awaitingPairingDecision) return

        if (awaitingPairingDecision) {
            awaitingPairingDecision = false
            scheduleReconnect(target, delayOverrideMs = 1_000L, reason = "配对连接已关闭，正在重新检查…")
            return
        }
        scheduleReconnect(target, reason = reason)
    }

    private fun scheduleReconnect(
        target: DesiredConnection,
        delayOverrideMs: Long? = null,
        reason: String,
    ) {
        if (closedByUser.get()) return
        reconnectJob?.cancel()
        val attempt = reconnectAttempt
        val delayMs = delayOverrideMs
            ?.coerceIn(200L, GatewayProtocolConstants.MAX_RECONNECT_DELAY_MS)
            ?: computeReconnectDelayMs(attempt, target.pendingDeviceTokenRetry)
        reconnectAttempt = attempt + 1
        _state.value = ConnectionState.Reconnecting(
            host = target.normalized.displayHost,
            attempt = attempt + 1,
            delayMs = delayMs,
            reason = reason,
        )
        reconnectJob = scope.launch {
            delay(delayMs)
            if (!isActive || closedByUser.get()) return@launch
            if (currentTarget !== target) return@launch
            openSocket(target)
        }
    }

    private fun startWatchdog(generation: Int, target: DesiredConnection) {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive && isCurrent(generation) && !closedByUser.get()) {
                val interval = tickIntervalMs.coerceIn(5_000L, 120_000L)
                delay(interval / 2)
                if (!isCurrent(generation) || closedByUser.get()) break
                val elapsed = System.currentTimeMillis() - lastActivityAtMs.get()
                if (elapsed > interval * 2) {
                    closeCurrentSocket(GatewayProtocolConstants.SILENCE_CLOSE_CODE, "tick timeout")
                    handleSocketClosed(generation, target, "连接心跳超时，正在重连…")
                    break
                }
            }
        }
    }

    private suspend fun sendRequest(
        ws: WebSocket,
        method: String,
        params: JsonObject,
        timeoutMs: Long,
    ): RpcResult {
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<RpcResult>()
        pendingRequests[id] = deferred
        val frame = buildJsonObject {
            put("type", "req")
            put("id", id)
            put("method", method)
            put("params", params)
        }.toString()
        val sent = runCatching { ws.send(frame) }.getOrDefault(false)
        if (!sent) {
            pendingRequests.remove(id)
            return RpcResult.fail("SEND_FAILED", "WebSocket 发送失败", retryable = true)
        }
        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (result == null) {
            pendingRequests.remove(id)
            Log.w(TAG, "rpc=$method TIMEOUT (${timeoutMs}ms)")
            return RpcResult.fail("TIMEOUT", "请求 $method 超时（${timeoutMs}ms）", retryable = true)
        }
        if (method != "connect") {
            Log.d(TAG, "rpc=$method ok=${result.ok} error=${result.error?.code}")
        }
        return result
    }

    private fun failAllPending(code: String, message: String) {
        val iter = pendingRequests.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            iter.remove()
            entry.value.complete(RpcResult.fail(code, message, retryable = true))
        }
    }

    private fun cancelBackgroundJobs() {
        reconnectJob?.cancel()
        reconnectJob = null
        stopWatchdog()
    }

    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun closeCurrentSocket(code: Int, reason: String) {
        val ws = currentSocket
        currentSocket = null
        runCatching { ws?.close(code, reason) }
    }

    private fun isCurrent(generation: Int): Boolean = socketGeneration.get() == generation

    companion object {
        private const val TAG = "OpenClawGateway"

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}
