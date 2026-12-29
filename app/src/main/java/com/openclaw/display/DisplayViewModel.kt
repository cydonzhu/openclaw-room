package com.openclaw.display

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openclaw.display.kiosk.KioskManager
import com.openclaw.display.kiosk.PinStore
import com.openclaw.display.kiosk.RoomAdminCommand
import com.openclaw.display.kiosk.RoomCommandBus
import com.openclaw.display.media.NowPlayingState
import com.openclaw.display.media.RoomMediaBus
import com.openclaw.display.media.RoomNotificationItem
import com.openclaw.display.media.RoomNotificationListener
import com.openclaw.display.voice.SpeechToTextController
import com.openclaw.display.voice.SttState
import com.openclaw.display.voice.TextToSpeechController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class RoomUiState(
    val settings: RoomSettings = RoomSettings(),
    val displayMode: DisplayMode = DisplayMode.CONVERSATION,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val deviceId: String = "",
    val hasStoredDeviceToken: Boolean = false,
    val sessions: List<SessionSummary> = emptyList(),
    val activeSessionKey: String = "main",
    val messages: List<ChatMessageItem> = emptyList(),
    val activeRunId: String? = null,
    val isLoadingHistory: Boolean = false,
    val bannerMessage: String? = null,
    val showSettings: Boolean = false,
    val showPinPrompt: Boolean = false,
    val pinError: String? = null,
    val isPinSet: Boolean = false,
    val isDeviceOwner: Boolean = false,
    val notificationAccessGranted: Boolean = false,
    val nowPlaying: NowPlayingState? = null,
    val notifications: List<RoomNotificationItem> = emptyList(),
    val sttState: SttState = SttState.Idle,
    val sttAvailable: Boolean = false,
    val ttsAvailable: Boolean = false,
    val ttsSpeaking: Boolean = false,
    val ttsNote: String? = null,
    val draftInput: String = "",
    val quickActions: List<QuickAction> = DEFAULT_QUICK_ACTIONS,
    val previewMode: String? = null,
) {
    val isConnected: Boolean get() = connectionState is ConnectionState.Connected

    val lastAssistantReply: ChatMessageItem?
        get() = messages.lastOrNull { it.role == ChatRole.ASSISTANT && !it.isError }

    val activeSessionTitle: String
        get() = sessions.firstOrNull { it.key == activeSessionKey }?.title ?: activeSessionKey
}

class DisplayViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = RoomSettingsStore(application)
    private val identityStore = DeviceIdentityStore(application)
    private val pinStore = PinStore(application)
    private val kioskManager = KioskManager(application)
    private val client = GatewayClient(identityStore)
    private val stt = SpeechToTextController(application)
    private val tts = TextToSpeechController(application)

    private val _uiState = MutableStateFlow(createInitialState())
    val uiState: StateFlow<RoomUiState> = _uiState.asStateFlow()

    private var idleJob: Job? = null
    private var explicitTokenInMemory: String = ""
    private var lastSyncedConnId: String? = null
    private var subscribedCanonicalSessionKey: String? = null

    init {
        stt.onFinalResult = { text ->
            _uiState.update { it.copy(draftInput = text) }
            sendMessage(text)
        }
        observeFlows()
        resetIdleTimer()

        val initialSettings = _uiState.value.settings
        if (initialSettings.gatewayUrl.isNotBlank() && _uiState.value.hasStoredDeviceToken) {
            connect(initialSettings.gatewayUrl, null)
        }
    }

    private fun createInitialState(): RoomUiState {
        val loaded = settingsStore.load()
        val hasToken = client.hasStoredDeviceToken(loaded.gatewayUrl)
        val startMode = if (loaded.gatewayUrl.isNotBlank() && hasToken) {
            DisplayMode.STANDBY
        } else {
            DisplayMode.CONVERSATION
        }
        return RoomUiState(
            settings = loaded,
            displayMode = startMode,
            deviceId = identityStore.loadOrCreate().deviceId,
            hasStoredDeviceToken = hasToken,
            activeSessionKey = loaded.sessionKey,
            isPinSet = pinStore.isPinSet(),
            isDeviceOwner = kioskManager.isDeviceOwner(),
            notificationAccessGranted = RoomNotificationListener.isNotificationAccessGranted(getApplication()),
            sttAvailable = stt.isAvailable(),
        )
    }

    private fun observeFlows() {
        viewModelScope.launch {
            client.state.collect { connState ->
                val url = _uiState.value.settings.gatewayUrl
                _uiState.update {
                    it.copy(
                        connectionState = connState,
                        hasStoredDeviceToken = client.hasStoredDeviceToken(url),
                    )
                }
                if (connState is ConnectionState.Connected) {
                    val connId = connState.hello.connId
                    if (connId != lastSyncedConnId) {
                        lastSyncedConnId = connId
                        onGatewayConnected(connState.hello)
                    }
                } else if (connState is ConnectionState.Disconnected || connState is ConnectionState.AuthFailed) {
                    lastSyncedConnId = null
                    _uiState.update { it.copy(activeRunId = null) }
                }
            }
        }

        viewModelScope.launch {
            client.events.collect { event ->
                when (event) {
                    is GatewayEvent.Chat -> handleChatEvent(event.event)
                    is GatewayEvent.SessionsChanged -> refreshSessions()
                    is GatewayEvent.SeqGap -> {
                        client.resetStreamingProjection()
                        refreshHistory()
                    }
                    is GatewayEvent.Shutdown -> {
                        _uiState.update { it.copy(bannerMessage = "Gateway 正在重启或关闭") }
                    }
                    is GatewayEvent.PairingResolved -> Unit
                }
            }
        }

        viewModelScope.launch {
            RoomMediaBus.nowPlaying.collect { np ->
                _uiState.update { it.copy(nowPlaying = np) }
            }
        }

        viewModelScope.launch {
            RoomMediaBus.notifications.collect { items ->
                _uiState.update { it.copy(notifications = items) }
            }
        }

        viewModelScope.launch {
            stt.state.collect { st ->
                _uiState.update { it.copy(sttState = st, sttAvailable = stt.isAvailable()) }
            }
        }

        viewModelScope.launch {
            tts.available.collect { avail ->
                _uiState.update { it.copy(ttsAvailable = avail) }
            }
        }

        viewModelScope.launch {
            tts.speaking.collect { sp ->
                _uiState.update { it.copy(ttsSpeaking = sp) }
            }
        }

        viewModelScope.launch {
            tts.statusNote.collect { note ->
                _uiState.update { it.copy(ttsNote = note) }
            }
        }

        viewModelScope.launch {
            RoomCommandBus.commands.collect(::handleAdminCommand)
        }
    }

    private fun onGatewayConnected(hello: GatewayHelloSummary) {
        val currentKey = _uiState.value.activeSessionKey
        val targetKey = if (currentKey == "main" && !hello.mainSessionKey.isNullOrBlank()) {
            hello.mainSessionKey
        } else {
            currentKey
        }
        if (targetKey != currentKey) {
            _uiState.update { it.copy(activeSessionKey = targetKey) }
            persistSettings(_uiState.value.settings.copy(sessionKey = targetKey))
        }
        viewModelScope.launch {
            val subRes = client.subscribeSessions(limit = 60)
            if (subRes.ok) {
                val listObj = subRes.payload?.get("list").asObjectSafe() ?: subRes.payload
                val parsed = parseSessionsList(listObj)
                if (parsed.isNotEmpty()) {
                    _uiState.update { it.copy(sessions = parsed) }
                } else {
                    refreshSessions()
                }
            } else {
                refreshSessions()
            }
            val msgSub = client.subscribeSessionMessages(targetKey)
            subscribedCanonicalSessionKey = msgSub.payload?.get("key").asNonBlankStringOrNull() ?: targetKey
            refreshHistory(targetKey)
        }
    }

    fun refreshSystemStatus() {
        stt.refreshAvailability()
        _uiState.update {
            it.copy(
                notificationAccessGranted = RoomNotificationListener.isNotificationAccessGranted(getApplication()),
                isDeviceOwner = kioskManager.isDeviceOwner(),
                isPinSet = pinStore.isPinSet(),
                sttAvailable = stt.isAvailable(),
                hasStoredDeviceToken = client.hasStoredDeviceToken(it.settings.gatewayUrl),
            )
        }
    }

    fun setDisplayMode(mode: DisplayMode) {
        _uiState.update { it.copy(displayMode = mode, previewMode = null) }
        resetIdleTimer()
    }

    fun onUserInteraction() {
        resetIdleTimer()
    }

    private fun resetIdleTimer() {
        idleJob?.cancel()
        val minutes = _uiState.value.settings.idleStandbyMinutes
        if (minutes <= 0) return
        if (_uiState.value.displayMode == DisplayMode.STANDBY) return
        if (_uiState.value.showSettings || _uiState.value.showPinPrompt) return
        idleJob = viewModelScope.launch {
            delay(minutes * 60_000L)
            val snapshot = _uiState.value
            val busy = snapshot.activeRunId != null ||
                snapshot.sttState is SttState.Listening ||
                snapshot.showSettings ||
                snapshot.connectionState is ConnectionState.PairingRequired
            if (!busy && snapshot.displayMode == DisplayMode.CONVERSATION) {
                _uiState.update { it.copy(displayMode = DisplayMode.STANDBY) }
            }
        }
    }

    fun connect(url: String, token: String?) {
        val cleanUrl = url.trim()
        val cleanToken = token?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanToken != null) {
            explicitTokenInMemory = cleanToken
        }
        val effectiveToken = cleanToken ?: explicitTokenInMemory.takeIf { it.isNotEmpty() }
        val updated = _uiState.value.settings.copy(gatewayUrl = cleanUrl)
        persistSettings(updated)
        val result = client.connect(cleanUrl, effectiveToken)
        result.onSuccess { normalized ->
            _uiState.update {
                it.copy(
                    settings = it.settings.copy(gatewayUrl = normalized.url),
                    hasStoredDeviceToken = client.hasStoredDeviceToken(normalized.url),
                    bannerMessage = null,
                )
            }
            persistSettings(_uiState.value.settings)
        }.onFailure { err ->
            _uiState.update { it.copy(bannerMessage = err.message ?: "连接参数无效") }
        }
    }

    fun disconnect() {
        client.disconnect()
        tts.stop()
        stt.stopListening()
        _uiState.update { it.copy(activeRunId = null) }
    }

    fun clearStoredDeviceToken() {
        val url = _uiState.value.settings.gatewayUrl
        client.clearStoredDeviceToken(url)
        client.disconnect()
        _uiState.update {
            it.copy(
                hasStoredDeviceToken = false,
                bannerMessage = "已清除已保存的 Device Token，下次连接需要重新输入 Gateway Token",
            )
        }
    }

    fun updateDraft(text: String) {
        _uiState.update { it.copy(draftInput = text) }
        resetIdleTimer()
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun toggleNightDim() {
        val next = !_uiState.value.settings.nightDim
        persistSettings(_uiState.value.settings.copy(nightDim = next))
    }

    fun toggleKeepScreenOn() {
        val next = !_uiState.value.settings.keepScreenOn
        persistSettings(_uiState.value.settings.copy(keepScreenOn = next))
    }

    fun toggleTtsAutoSpeak() {
        val next = !_uiState.value.settings.ttsAutoSpeak
        if (!next) tts.stop()
        persistSettings(_uiState.value.settings.copy(ttsAutoSpeak = next))
    }

    fun updateSettings(transform: (RoomSettings) -> RoomSettings) {
        val next = transform(_uiState.value.settings)
        tts.setSpeechRate(next.ttsSpeechRate)
        persistSettings(next)
        resetIdleTimer()
    }

    private fun persistSettings(next: RoomSettings) {
        settingsStore.save(next)
        _uiState.update {
            it.copy(
                settings = next,
                hasStoredDeviceToken = client.hasStoredDeviceToken(next.gatewayUrl),
            )
        }
    }

    fun importBackground(uri: Uri, type: BackgroundType) {
        viewModelScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                settingsStore.importBackgroundMedia(uri, type)
            }
            if (savedPath != null) {
                persistSettings(
                    _uiState.value.settings.copy(
                        backgroundType = type,
                        backgroundPath = savedPath,
                    )
                )
            } else {
                _uiState.update { it.copy(bannerMessage = "导入背景文件失败，请重试") }
            }
        }
    }

    fun resetBackgroundToDefault() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { settingsStore.clearBackgroundMedia() }
            persistSettings(
                _uiState.value.settings.copy(
                    backgroundType = BackgroundType.DEFAULT,
                    backgroundPath = null,
                )
            )
        }
    }

    fun requestOpenSettings() {
        if (pinStore.isPinSet()) {
            _uiState.update { it.copy(showPinPrompt = true, pinError = null) }
        } else {
            refreshSystemStatus()
            _uiState.update { it.copy(showSettings = true) }
        }
    }

    fun submitPin(pin: String) {
        if (pinStore.verify(pin)) {
            refreshSystemStatus()
            _uiState.update { it.copy(showPinPrompt = false, pinError = null, showSettings = true) }
        } else {
            _uiState.update { it.copy(pinError = "PIN 不正确") }
        }
    }

    fun dismissPinPrompt() {
        _uiState.update { it.copy(showPinPrompt = false, pinError = null) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettings = false) }
        resetIdleTimer()
    }

    fun savePin(pin: String): Boolean {
        val ok = pinStore.setPin(pin)
        if (ok) {
            _uiState.update { it.copy(isPinSet = true) }
        }
        return ok
    }

    fun clearPin() {
        pinStore.clearPin()
        _uiState.update { it.copy(isPinSet = false) }
    }

    fun selectSession(sessionKey: String) {
        val clean = sessionKey.trim()
        if (clean.isEmpty()) return
        _uiState.update {
            it.copy(
                activeSessionKey = clean,
                messages = emptyList(),
                activeRunId = null,
                displayMode = DisplayMode.CONVERSATION,
            )
        }
        persistSettings(_uiState.value.settings.copy(sessionKey = clean))
        client.resetStreamingProjection()
        subscribedCanonicalSessionKey = null
        viewModelScope.launch {
            if (_uiState.value.isConnected) {
                val msgSub = client.subscribeSessionMessages(clean)
                subscribedCanonicalSessionKey = msgSub.payload?.get("key").asNonBlankStringOrNull() ?: clean
                refreshHistory(clean)
            }
        }
    }

    fun createNewSession() {
        val key = "room-${UUID.randomUUID().toString().take(8)}"
        selectSession(key)
    }

    fun refreshSessions() {
        if (!_uiState.value.isConnected) return
        viewModelScope.launch {
            val res = client.listSessions(limit = 60)
            if (res.ok) {
                val parsed = parseSessionsList(res.payload)
                _uiState.update { it.copy(sessions = parsed) }
            }
        }
    }

    fun refreshHistory(sessionKey: String = _uiState.value.activeSessionKey) {
        if (!_uiState.value.isConnected) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingHistory = true) }
            val res = client.fetchHistory(sessionKey, limit = 100)
            _uiState.update { it.copy(isLoadingHistory = false) }
            if (res.ok && res.payload != null) {
                val history = parseChatHistory(res.payload, sessionKey)
                val merged = buildList {
                    addAll(history.messages)
                    history.inFlightRun?.let { run ->
                        if (run.text.isNotEmpty()) {
                            client.seedStreamingBaseline(run.runId, sessionKey, run.text)
                            add(
                                ChatMessageItem(
                                    id = "stream:${run.runId}",
                                    role = ChatRole.ASSISTANT,
                                    text = run.text,
                                    runId = run.runId,
                                    isStreaming = true,
                                )
                            )
                        }
                    }
                }
                _uiState.update { state ->
                    if (state.activeSessionKey != sessionKey) state
                    else state.copy(
                        messages = merged,
                        activeRunId = history.inFlightRun?.runId,
                    )
                }
            }
        }
    }

    fun sendMessage(rawText: String = _uiState.value.draftInput) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        if (!_uiState.value.isConnected) {
            _uiState.update { it.copy(bannerMessage = "Gateway 尚未连接，请先连接或检查设置") }
            return
        }
        val sessionKey = _uiState.value.activeSessionKey
        val idempotencyKey = UUID.randomUUID().toString()
        val optimistic = ChatMessageItem(
            id = "user:$idempotencyKey",
            role = ChatRole.USER,
            text = text,
            timestampMs = System.currentTimeMillis(),
            idempotencyKey = idempotencyKey,
        )
        _uiState.update {
            it.copy(
                draftInput = "",
                messages = it.messages + optimistic,
                bannerMessage = null,
                displayMode = DisplayMode.CONVERSATION,
            )
        }
        resetIdleTimer()
        viewModelScope.launch {
            val res = client.sendChat(sessionKey, text, idempotencyKey)
            if (res.ok) {
                val ack = parseChatSendAck(res.payload)
                if (ack.isTerminalFailure) {
                    _uiState.update { it.copy(bannerMessage = "消息处理失败（${ack.status}）") }
                } else if (!ack.runId.isNullOrBlank()) {
                    _uiState.update { it.copy(activeRunId = ack.runId) }
                }
            } else {
                _uiState.update {
                    it.copy(
                        bannerMessage = res.error?.friendlyMessage() ?: "发送失败",
                        messages = it.messages + ChatMessageItem(
                            id = "err:${UUID.randomUUID()}",
                            role = ChatRole.SYSTEM,
                            text = "发送失败：${res.error?.friendlyMessage() ?: "unknown"}",
                            timestampMs = System.currentTimeMillis(),
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    fun abortActiveRun() {
        val runId = _uiState.value.activeRunId
        val sessionKey = _uiState.value.activeSessionKey
        tts.stop()
        viewModelScope.launch {
            client.abortChat(sessionKey, runId)
        }
    }

    fun toggleVoiceInput() {
        if (!stt.isAvailable()) {
            _uiState.update {
                it.copy(
                    sttAvailable = false,
                    bannerMessage = getApplication<Application>().getString(R.string.voice_stt_unavailable),
                )
            }
            return
        }
        if (_uiState.value.sttState is SttState.Listening || _uiState.value.sttState is SttState.Partial) {
            stt.stopListening()
        } else {
            tts.stop()
            stt.startListening()
        }
        resetIdleTimer()
    }

    fun speakText(text: String) {
        tts.speak(text, flush = true)
    }

    fun stopSpeaking() {
        tts.stop()
    }

    fun mediaPlayPause() = RoomMediaBus.playPause()
    fun mediaNext() = RoomMediaBus.skipNext()
    fun mediaPrev() = RoomMediaBus.skipPrevious()

    private fun handleChatEvent(event: ParsedChatEvent) {
        val activeKey = _uiState.value.activeSessionKey
        val activeRunId = _uiState.value.activeRunId
        val matchesRun = !event.runId.isNullOrBlank() && event.runId == activeRunId
        val matchesSession = event.sessionKey.isNullOrBlank() ||
            event.sessionKey == activeKey ||
            event.sessionKey == subscribedCanonicalSessionKey ||
            event.sessionKey!!.endsWith(":$activeKey")
        if (!matchesRun && !matchesSession) return

        when (event) {
            is ParsedChatEvent.Delta -> {
                val streamId = event.runId?.let { "stream:$it" } ?: "stream:active"
                _uiState.update { state ->
                    val list = state.messages.toMutableList()
                    val existingIdx = list.indexOfFirst { it.id == streamId || (event.runId != null && it.isStreaming && it.runId == event.runId) }
                    val item = ChatMessageItem(
                        id = streamId,
                        role = ChatRole.ASSISTANT,
                        text = event.text,
                        timestampMs = event.timestampMs ?: System.currentTimeMillis(),
                        runId = event.runId,
                        isStreaming = true,
                    )
                    if (existingIdx >= 0) {
                        list[existingIdx] = item
                    } else {
                        list.add(item)
                    }
                    state.copy(messages = list, activeRunId = event.runId ?: state.activeRunId)
                }
            }
            is ParsedChatEvent.Final -> {
                var spokenText: String? = null
                _uiState.update { state ->
                    val list = state.messages.toMutableList()
                    val streamIdx = list.indexOfFirst {
                        it.isStreaming && (event.runId == null || it.runId == event.runId)
                    }
                    val finalMsg = event.message
                    if (finalMsg != null) {
                        spokenText = finalMsg.text
                        if (streamIdx >= 0) {
                            list[streamIdx] = finalMsg.copy(isStreaming = false)
                        } else if (list.none { it.id == finalMsg.id }) {
                            list.add(finalMsg.copy(isStreaming = false))
                        }
                    } else if (streamIdx >= 0) {
                        val finalized = list[streamIdx].copy(isStreaming = false)
                        list[streamIdx] = finalized
                        spokenText = finalized.text
                    }
                    state.copy(messages = list, activeRunId = null)
                }
                if (_uiState.value.settings.ttsAutoSpeak && !spokenText.isNullOrBlank()) {
                    tts.speak(spokenText!!, flush = true)
                }
                if (spokenText.isNullOrBlank()) {
                    refreshHistory(activeKey)
                }
                refreshSessions()
            }
            is ParsedChatEvent.Aborted -> {
                _uiState.update { state ->
                    val list = state.messages.toMutableList()
                    val streamIdx = list.indexOfFirst {
                        it.isStreaming && (event.runId == null || it.runId == event.runId)
                    }
                    if (event.message != null && streamIdx >= 0) {
                        list[streamIdx] = event.message.copy(isStreaming = false, isInterrupted = true)
                    } else if (streamIdx >= 0) {
                        list[streamIdx] = list[streamIdx].copy(isStreaming = false, isInterrupted = true)
                    }
                    state.copy(messages = list, activeRunId = null)
                }
            }
            is ParsedChatEvent.Error -> {
                _uiState.update { state ->
                    val list = state.messages.toMutableList()
                    val streamIdx = list.indexOfFirst {
                        it.isStreaming && (event.runId == null || it.runId == event.runId)
                    }
                    val errItem = ChatMessageItem(
                        id = event.runId?.let { "err:$it" } ?: "err:${UUID.randomUUID()}",
                        role = ChatRole.SYSTEM,
                        text = event.errorMessage,
                        timestampMs = System.currentTimeMillis(),
                        runId = event.runId,
                        isError = true,
                        errorDetail = event.errorDetail,
                    )
                    if (streamIdx >= 0) list[streamIdx] = errItem else list.add(errItem)
                    state.copy(messages = list, activeRunId = null, bannerMessage = event.errorMessage)
                }
            }
            is ParsedChatEvent.NeedsHistoryResync -> {
                refreshHistory(activeKey)
            }
            ParsedChatEvent.Ignored -> Unit
        }
    }

    private fun handleAdminCommand(command: RoomAdminCommand) {
        when (command) {
            RoomAdminCommand.KioskOn,
            RoomAdminCommand.KioskOff,
            RoomAdminCommand.KioskRemoveOwner -> Unit // Handled with Activity reference in MainActivity
            RoomAdminCommand.ResetPin -> refreshSystemStatus()
            is RoomAdminCommand.SetMode -> {
                when (command.mode.lowercase()) {
                    "standby", "clock", "home" -> setDisplayMode(DisplayMode.STANDBY)
                    "chat", "conversation" -> setDisplayMode(DisplayMode.CONVERSATION)
                }
            }
            is RoomAdminCommand.Connect -> {
                val url = command.url ?: _uiState.value.settings.gatewayUrl
                if (url.isNotBlank()) connect(url, command.token)
            }
            RoomAdminCommand.Disconnect -> disconnect()
            is RoomAdminCommand.SendChat -> sendMessage(command.text)
            is RoomAdminCommand.Speak -> speakText(command.text)
            is RoomAdminCommand.PreviewUi -> applyPreviewUi(command.mode)
        }
    }

    private fun applyPreviewUi(mode: String) {
        when (mode.lowercase()) {
            "reset" -> _uiState.update { it.copy(previewMode = null) }
            "standby" -> _uiState.update { it.copy(displayMode = DisplayMode.STANDBY, previewMode = "standby") }
            "conversation", "chat" -> _uiState.update {
                it.copy(
                    displayMode = DisplayMode.CONVERSATION,
                    previewMode = "conversation",
                    messages = listOf(
                        ChatMessageItem("p1", ChatRole.USER, "今天天气怎么样？"),
                        ChatMessageItem("p2", ChatRole.ASSISTANT, "今天晴间多云，22℃ 左右，很适合出门散步。"),
                    ),
                )
            }
        }
    }

    override fun onCleared() {
        idleJob?.cancel()
        stt.release()
        tts.release()
        client.shutdown()
        super.onCleared()
    }
}
