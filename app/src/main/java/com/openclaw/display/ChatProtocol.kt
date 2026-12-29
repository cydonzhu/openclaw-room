package com.openclaw.display

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import java.util.UUID

enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM,
    TOOL,
    UNKNOWN;

    companion object {
        fun fromWire(value: String?): ChatRole = when (value?.trim()?.lowercase(Locale.US)) {
            "user" -> USER
            "assistant" -> ASSISTANT
            "system" -> SYSTEM
            "tool", "toolresult", "tool_result" -> TOOL
            else -> UNKNOWN
        }
    }
}

data class ChatMessageItem(
    val id: String,
    val role: ChatRole,
    val text: String,
    val timestampMs: Long? = null,
    val runId: String? = null,
    val idempotencyKey: String? = null,
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val isInterrupted: Boolean = false,
    val errorDetail: String? = null,
)

data class SessionSummary(
    val key: String,
    val title: String,
    val updatedAtMs: Long? = null,
    val hasActiveRun: Boolean = false,
    val unread: Boolean = false,
    val model: String? = null,
    val category: String? = null,
)

data class ChatSendAck(
    val runId: String?,
    val status: String?,
) {
    val normalizedStatus: String
        get() = status?.trim()?.lowercase(Locale.US).orEmpty()

    val isTerminalFailure: Boolean
        get() = normalizedStatus == "timeout" || normalizedStatus == "error"
}

data class ChatInFlightRun(
    val runId: String,
    val text: String,
)

data class ParsedChatHistory(
    val sessionKey: String,
    val sessionId: String?,
    val messages: List<ChatMessageItem>,
    val inFlightRun: ChatInFlightRun? = null,
)

sealed interface ParsedChatEvent {
    val runId: String?
    val sessionKey: String?

    data class Delta(
        override val runId: String?,
        override val sessionKey: String?,
        val text: String,
        val timestampMs: Long? = null,
    ) : ParsedChatEvent

    data class Final(
        override val runId: String?,
        override val sessionKey: String?,
        val message: ChatMessageItem?,
    ) : ParsedChatEvent

    data class Aborted(
        override val runId: String?,
        override val sessionKey: String?,
        val message: ChatMessageItem?,
    ) : ParsedChatEvent

    data class Error(
        override val runId: String?,
        override val sessionKey: String?,
        val errorMessage: String,
        val errorDetail: String? = null,
    ) : ParsedChatEvent

    data class NeedsHistoryResync(
        override val runId: String?,
        override val sessionKey: String?,
    ) : ParsedChatEvent

    data object Ignored : ParsedChatEvent {
        override val runId: String? = null
        override val sessionKey: String? = null
    }
}

/**
 * Reconstructs wire `chat` delta frames matching OpenClaw GatewayLiveTextProjection:
 * - First frame carries a complete `message` snapshot (never double-append `deltaText`).
 * - Subsequent frames carry `deltaText` (+ optional `replace = true`).
 * - If a non-replace append arrives with no prior baseline, returns null to signal resync.
 */
internal class GatewayLiveTextProjection {
    private data class RunKey(
        val runId: String,
        val sessionKey: String?,
        val agentId: String?,
    )

    private val chatMessages = mutableMapOf<RunKey, JsonObject>()

    @Synchronized
    fun reset() {
        chatMessages.clear()
    }

    @Synchronized
    fun seedBaseline(runId: String, sessionKey: String?, text: String, agentId: String? = null) {
        val key = RunKey(runId, sessionKey, agentId)
        chatMessages[key] = JsonObject(
            mapOf(
                "role" to JsonPrimitive("assistant"),
                "content" to JsonArray(listOf(textBlock(text))),
            )
        )
    }

    @Synchronized
    fun projectChat(payload: JsonObject): JsonObject? {
        val runId = payload["runId"].asNonBlankStringOrNull() ?: return payload
        val key = RunKey(
            runId = runId,
            sessionKey = payload["sessionKey"].asNonBlankStringOrNull(),
            agentId = payload["agentId"].asNonBlankStringOrNull(),
        )
        return when (payload["state"].asNonBlankStringOrNull()) {
            "delta" -> {
                val snapshot = payload["message"].asObjectSafe()
                val message = snapshot ?: run {
                    val delta = payload["deltaText"].asStringRawOrNull() ?: return payload
                    val previous = chatMessages[key]
                    val replace = payload["replace"].asBooleanSafe() == true
                    if (previous == null && !replace) return null
                    mergeMessage(previous, delta, replace)
                }
                chatMessages[key] = message
                JsonObject(payload + ("message" to message))
            }
            "final", "aborted", "error" -> {
                chatMessages.keys.removeAll { it.runId == runId }
                payload
            }
            else -> payload
        }
    }

    private fun mergeMessage(
        previous: JsonObject?,
        delta: String,
        replace: Boolean,
    ): JsonObject {
        val message = previous ?: JsonObject(mapOf("role" to JsonPrimitive("assistant")))
        val content = message["content"]
        if (content is JsonPrimitive && content.isString) {
            val next = if (replace) delta else content.content + delta
            return JsonObject(message + ("content" to JsonPrimitive(next)))
        }
        val blocks = (content as? JsonArray)?.toMutableList() ?: mutableListOf()
        val textIndex = blocks.indexOfLast {
            (it as? JsonObject)?.get("type").asNonBlankStringOrNull() == "text"
        }
        if (replace) {
            blocks.removeAll { (it as? JsonObject)?.get("type").asNonBlankStringOrNull() == "text" }
        }
        if (replace || textIndex < 0) {
            blocks.add(0, textBlock(delta))
        } else {
            val block = blocks[textIndex] as JsonObject
            val existing = block["text"].asStringRawOrNull().orEmpty()
            blocks[textIndex] = JsonObject(block + ("text" to JsonPrimitive(existing + delta)))
        }
        return JsonObject(message + ("content" to JsonArray(blocks)))
    }

    private fun textBlock(text: String): JsonObject = JsonObject(
        mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(text))
    )
}

internal fun parseChatEvent(
    payload: JsonObject,
    projection: GatewayLiveTextProjection,
): ParsedChatEvent {
    val state = payload["state"].asNonBlankStringOrNull() ?: return ParsedChatEvent.Ignored
    val runId = payload["runId"].asNonBlankStringOrNull()
    val sessionKey = payload["sessionKey"].asNonBlankStringOrNull()

    val projected = projection.projectChat(payload)
        ?: return ParsedChatEvent.NeedsHistoryResync(runId = runId, sessionKey = sessionKey)

    return when (state) {
        "delta" -> {
            val msgObj = projected["message"].asObjectSafe() ?: return ParsedChatEvent.Ignored
            val role = ChatRole.fromWire(msgObj["role"].asNonBlankStringOrNull())
            if (role != ChatRole.ASSISTANT && role != ChatRole.UNKNOWN) {
                return ParsedChatEvent.Ignored
            }
            val text = extractDisplayText(msgObj) ?: return ParsedChatEvent.Ignored
            ParsedChatEvent.Delta(
                runId = runId,
                sessionKey = sessionKey,
                text = text,
                timestampMs = msgObj["timestamp"].asLongSafe() ?: projected["ts"].asLongSafe(),
            )
        }
        "final" -> {
            val msgObj = projected["message"].asObjectSafe()
            val message = msgObj?.let { parseChatMessageItem(it, fallbackRunId = runId) }
            ParsedChatEvent.Final(
                runId = runId,
                sessionKey = sessionKey,
                message = message,
            )
        }
        "aborted" -> {
            val msgObj = projected["message"].asObjectSafe()
            val message = msgObj?.let {
                parseChatMessageItem(it, fallbackRunId = runId)?.copy(isInterrupted = true)
            }
            ParsedChatEvent.Aborted(
                runId = runId,
                sessionKey = sessionKey,
                message = message,
            )
        }
        "error" -> {
            val message = projected["errorMessage"].asNonBlankStringOrNull()
                ?: projected["message"].asObjectSafe()?.let(::extractDisplayText)
                ?: projected["errorKind"].asNonBlankStringOrNull()
                ?: "生成失败"
            val detail = formatChatErrorDetail(projected["errorDetail"].asObjectSafe(), projected["errorKind"].asNonBlankStringOrNull())
            ParsedChatEvent.Error(
                runId = runId,
                sessionKey = sessionKey,
                errorMessage = message,
                errorDetail = detail,
            )
        }
        else -> ParsedChatEvent.Ignored
    }
}

private fun formatChatErrorDetail(detailObj: JsonObject?, errorKind: String?): String? {
    val parts = buildList {
        errorKind?.let { add(it) }
        detailObj?.get("provider").asNonBlankStringOrNull()?.let { add(it) }
        detailObj?.get("model").asNonBlankStringOrNull()?.let { add(it) }
        detailObj?.get("httpStatus").asIntSafe()?.let { add("HTTP $it") }
        detailObj?.get("providerErrorCode").asNonBlankStringOrNull()?.let { add(it) }
        detailObj?.get("failoverReason").asNonBlankStringOrNull()?.let { add(it) }
        detailObj?.get("providerErrorMessagePreview").asNonBlankStringOrNull()?.let { add(it) }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal fun parseChatHistory(payload: JsonObject, fallbackSessionKey: String): ParsedChatHistory {
    val sessionKey = payload["sessionKey"].asNonBlankStringOrNull() ?: fallbackSessionKey
    val sessionId = payload["sessionId"].asNonBlankStringOrNull()
    val rawMessages = payload["messages"].asArraySafe().orEmpty()
    val messages = rawMessages.mapNotNull { element ->
        val obj = element.asObjectSafe() ?: return@mapNotNull null
        parseChatMessageItem(obj)
    }
    val inFlightObj = payload["inFlightRun"].asObjectSafe()
    val inFlight = inFlightObj?.let { obj ->
        val id = obj["runId"].asNonBlankStringOrNull() ?: return@let null
        ChatInFlightRun(
            runId = id,
            text = obj["text"].asStringRawOrNull().orEmpty(),
        )
    }
    return ParsedChatHistory(
        sessionKey = sessionKey,
        sessionId = sessionId,
        messages = messages,
        inFlightRun = inFlight,
    )
}

internal fun parseChatMessageItem(
    obj: JsonObject,
    fallbackRunId: String? = null,
): ChatMessageItem? {
    val role = ChatRole.fromWire(obj["role"].asNonBlankStringOrNull())
    if (role == ChatRole.UNKNOWN || role == ChatRole.TOOL) return null
    val meta = obj["__openclaw"].asObjectSafe()
    val text = extractDisplayText(obj)?.trimEnd().orEmpty()
    if (text.isEmpty() && role != ChatRole.ASSISTANT) return null
    if (text.isEmpty()) return null
    val runId = meta?.get("runId").asNonBlankStringOrNull()
        ?: obj["runId"].asNonBlankStringOrNull()
        ?: fallbackRunId
    val idempotencyKey = meta?.get("idempotencyKey").asNonBlankStringOrNull()
        ?: obj["idempotencyKey"].asNonBlankStringOrNull()
    val id = meta?.get("id").asNonBlankStringOrNull()
        ?: obj["id"].asNonBlankStringOrNull()
        ?: runId?.let { "${role.name.lowercase(Locale.US)}:$it" }
        ?: UUID.randomUUID().toString()
    val isError = obj["isError"].asBooleanSafe() == true || obj["is_error"].asBooleanSafe() == true
    val isInterrupted = obj["interrupted"].asBooleanSafe() == true
    return ChatMessageItem(
        id = id,
        role = role,
        text = text,
        timestampMs = obj["timestamp"].asLongSafe(),
        runId = runId,
        idempotencyKey = idempotencyKey,
        isError = isError,
        isInterrupted = isInterrupted,
    )
}

/**
 * Extracts displayable text from a chat message JSON object.
 * Prefers `openclawDisplayContent` when present (per Gateway transport spec),
 * falling back to `content` (string or array of content blocks).
 */
internal fun extractDisplayText(messageObj: JsonObject): String? {
    val displayField = messageObj["openclawDisplayContent"]
    if (displayField != null) {
        extractTextFromContentElement(displayField)?.let { return it }
    }
    messageObj["content"]?.let { content ->
        extractTextFromContentElement(content)?.let { return it }
    }
    return messageObj["text"].asStringRawOrNull()
}

private fun extractTextFromContentElement(element: kotlinx.serialization.json.JsonElement): String? {
    if (element is JsonPrimitive && element.isString) {
        return element.content
    }
    val arr = element as? JsonArray ?: return null
    val parts = arr.mapNotNull { item ->
        val obj = item.asObjectSafe() ?: return@mapNotNull null
        when (obj["type"].asNonBlankStringOrNull()?.lowercase(Locale.US)) {
            "text" -> obj["text"].asStringRawOrNull()
            "image", "image_url" -> "[图片]"
            "audio" -> "[语音]"
            "file", "attachment" -> obj["fileName"].asNonBlankStringOrNull()?.let { "[文件: $it]" } ?: "[文件]"
            else -> null
        }
    }
    return if (parts.isNotEmpty()) parts.joinToString("\n") else null
}

internal fun parseChatSendAck(payload: JsonObject?): ChatSendAck {
    if (payload == null) return ChatSendAck(runId = null, status = null)
    return ChatSendAck(
        runId = payload["runId"].asNonBlankStringOrNull(),
        status = payload["status"].asNonBlankStringOrNull(),
    )
}

internal fun parseSessionsList(payload: JsonObject?): List<SessionSummary> {
    if (payload == null) return emptyList()
    val sharedFacts = payload["sharedFacts"].asArraySafe()
    val rawSessions = payload["sessions"].asArraySafe() ?: return emptyList()
    return rawSessions.mapNotNull { item ->
        val rawObj = item.asObjectSafe() ?: return@mapNotNull null
        val obj = expandSharedFacts(rawObj, sharedFacts)
        val key = obj["key"].asNonBlankStringOrNull() ?: return@mapNotNull null
        val title = obj["label"].asNonBlankStringOrNull()
            ?: obj["displayName"].asNonBlankStringOrNull()
            ?: obj["derivedTitle"].asNonBlankStringOrNull()
            ?: obj["autoLabel"].asNonBlankStringOrNull()
            ?: key
        val status = obj["status"].asNonBlankStringOrNull()?.lowercase(Locale.US)
        val hasActiveFlag = obj["hasActiveRun"].asBooleanSafe()
        val hasActiveRun = when {
            status in setOf("queued", "running") -> hasActiveFlag ?: true
            !status.isNullOrEmpty() -> false
            else -> hasActiveFlag == true
        }
        SessionSummary(
            key = key,
            title = title,
            updatedAtMs = obj["lastActivityAt"].asLongSafe() ?: obj["updatedAt"].asLongSafe(),
            hasActiveRun = hasActiveRun,
            unread = obj["unread"].asBooleanSafe() == true,
            model = obj["modelDisplayName"].asNonBlankStringOrNull() ?: obj["model"].asNonBlankStringOrNull(),
            category = obj["category"].asNonBlankStringOrNull(),
        )
    }
}

private fun expandSharedFacts(row: JsonObject, sharedFacts: JsonArray?): JsonObject {
    val refs = row["sharedFacts"].asArraySafe() ?: return row
    if (sharedFacts == null || refs.isEmpty()) return row
    val merged = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
    for (ref in refs) {
        val index = ref.asIntSafe() ?: continue
        val fact = sharedFacts.getOrNull(index).asObjectSafe() ?: continue
        merged.putAll(fact)
    }
    merged.putAll(row)
    return JsonObject(merged)
}
