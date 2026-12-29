package com.openclaw.display

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun chatDeltaSnapshotThenAppendThenReplaceAndFinal() {
        val projection = GatewayLiveTextProjection()

        val firstFrame = json.parseToJsonElement(
            """
            {
              "runId": "r1",
              "sessionKey": "main",
              "state": "delta",
              "deltaText": "你好",
              "message": {
                "role": "assistant",
                "content": [{ "type": "text", "text": "你好" }]
              }
            }
            """.trimIndent()
        ).jsonObject
        val ev1 = parseChatEvent(firstFrame, projection) as ParsedChatEvent.Delta
        assertEquals("你好", ev1.text)

        val secondFrame = json.parseToJsonElement(
            """
            {
              "runId": "r1",
              "sessionKey": "main",
              "state": "delta",
              "deltaText": "，世界！"
            }
            """.trimIndent()
        ).jsonObject
        val ev2 = parseChatEvent(secondFrame, projection) as ParsedChatEvent.Delta
        assertEquals("你好，世界！", ev2.text)

        val replaceFrame = json.parseToJsonElement(
            """
            {
              "runId": "r1",
              "sessionKey": "main",
              "state": "delta",
              "deltaText": "重新生成的内容",
              "replace": true
            }
            """.trimIndent()
        ).jsonObject
        val ev3 = parseChatEvent(replaceFrame, projection) as ParsedChatEvent.Delta
        assertEquals("重新生成的内容", ev3.text)

        val finalFrame = json.parseToJsonElement(
            """
            {
              "runId": "r1",
              "sessionKey": "main",
              "state": "final",
              "message": {
                "role": "assistant",
                "content": "最终答案",
                "openclawDisplayContent": "展示版最终答案"
              }
            }
            """.trimIndent()
        ).jsonObject
        val ev4 = parseChatEvent(finalFrame, projection) as ParsedChatEvent.Final
        assertEquals("展示版最终答案", ev4.message?.text)
    }

    @Test
    fun deltaWithoutBaselineRequestsHistoryResync() {
        val projection = GatewayLiveTextProjection()
        val orphanDelta = json.parseToJsonElement(
            """
            {
              "runId": "r2",
              "sessionKey": "main",
              "state": "delta",
              "deltaText": "halfway suffix"
            }
            """.trimIndent()
        ).jsonObject
        val parsed = parseChatEvent(orphanDelta, projection)
        assertTrue(parsed is ParsedChatEvent.NeedsHistoryResync)
    }

    @Test
    fun errorEventFormatsErrorDetail() {
        val projection = GatewayLiveTextProjection()
        val frame = json.parseToJsonElement(
            """
            {
              "runId": "r3",
              "sessionKey": "main",
              "state": "error",
              "errorKind": "rate_limit",
              "errorMessage": "请求过于频繁",
              "errorDetail": {
                "provider": "openai",
                "httpStatus": 429
              }
            }
            """.trimIndent()
        ).jsonObject
        val parsed = parseChatEvent(frame, projection) as ParsedChatEvent.Error
        assertEquals("请求过于频繁", parsed.errorMessage)
        assertEquals("rate_limit · openai · HTTP 429", parsed.errorDetail)
    }

    @Test
    fun parseChatHistoryAndInFlightRun() {
        val payload = json.parseToJsonElement(
            """
            {
              "sessionKey": "main",
              "sessionId": "sid-1",
              "messages": [
                { "role": "user", "content": "hi", "timestamp": 100 },
                { "role": "assistant", "content": [{ "type": "text", "text": "hello" }], "timestamp": 200 }
              ],
              "inFlightRun": {
                "runId": "run-live",
                "text": "typing..."
              }
            }
            """.trimIndent()
        ).jsonObject
        val history = parseChatHistory(payload, "fallback")
        assertEquals("main", history.sessionKey)
        assertEquals("sid-1", history.sessionId)
        assertEquals(2, history.messages.size)
        assertEquals(ChatRole.USER, history.messages[0].role)
        assertEquals("hello", history.messages[1].text)
        assertEquals("run-live", history.inFlightRun?.runId)
        assertEquals("typing...", history.inFlightRun?.text)
    }

    @Test
    fun parseSessionsListExpandsSharedFacts() {
        val payload = json.parseToJsonElement(
            """
            {
              "sharedFacts": [
                { "model": "claude-sonnet", "category": "home" }
              ],
              "sessions": [
                { "key": "s1", "displayName": "客厅", "sharedFacts": [0], "hasActiveRun": true },
                { "key": "s2", "label": "书房", "status": "done" }
              ]
            }
            """.trimIndent()
        ).jsonObject
        val list = parseSessionsList(payload)
        assertEquals(2, list.size)
        assertEquals("客厅", list[0].title)
        assertEquals("claude-sonnet", list[0].model)
        assertEquals("home", list[0].category)
        assertTrue(list[0].hasActiveRun)
        assertEquals("书房", list[1].title)
        assertNull(list[1].model)
    }
}
