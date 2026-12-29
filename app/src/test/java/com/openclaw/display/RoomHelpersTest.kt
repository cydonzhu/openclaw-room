package com.openclaw.display

import com.openclaw.display.kiosk.PinStore
import com.openclaw.display.voice.TextToSpeechController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomHelpersTest {
    @Test
    fun pinValidationAndSaltedHashing() {
        assertFalse(PinStore.isValidPinFormat("123"))
        assertFalse(PinStore.isValidPinFormat("1234567"))
        assertFalse(PinStore.isValidPinFormat("12ab"))
        assertTrue(PinStore.isValidPinFormat("1234"))
        assertTrue(PinStore.isValidPinFormat("123456"))

        val h1 = PinStore.hashPin("1234", "saltA")
        val h2 = PinStore.hashPin("1234", "saltB")
        assertEquals(h1, PinStore.hashPin("1234", "saltA"))
        assertNotEquals(h1, h2)
    }

    @Test
    fun customWidgetSpecAllowsHttpsAndHtmlAndRejectsHttp() {
        assertEquals(CustomWidgetKind.NONE, parseCustomWidgetSpec("   ").kind)
        assertEquals(CustomWidgetKind.NONE, parseCustomWidgetSpec("http://insecure.example/widget").kind)
        assertEquals(CustomWidgetKind.HTTPS_URL, parseCustomWidgetSpec("https://example.com/widget").kind)
        assertEquals(CustomWidgetKind.INLINE_HTML, parseCustomWidgetSpec("<div>22°C 晴</div>").kind)
    }

    @Test
    fun cleanTextForSpeechStripsMarkdown() {
        val cleaned = TextToSpeechController.cleanTextForSpeech(
            "# 标题\n这是 **加粗** 和 [链接](https://example.com) 以及 ```val x = 1``` 还有 `foo`。"
        )
        assertEquals("标题 这是 加粗 和 链接 以及 代码块已省略 还有 foo。", cleaned)
    }
}
