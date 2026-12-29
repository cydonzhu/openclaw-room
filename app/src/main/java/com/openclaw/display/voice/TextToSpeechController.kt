package com.openclaw.display.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Lightweight Android TextToSpeech controller with safe initialization for EMUI / Android 10.
 */
class TextToSpeechController(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var initialized = false

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _statusNote = MutableStateFlow<String?>(null)
    val statusNote: StateFlow<String?> = _statusNote.asStateFlow()

    @Volatile
    private var speechRate: Float = 1.0f

    init {
        initEngine()
    }

    private fun initEngine() {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts ?: return@TextToSpeech
                    val zhResult = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                    if (zhResult == TextToSpeech.LANG_MISSING_DATA || zhResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        val fallback = engine.setLanguage(Locale.getDefault())
                        _statusNote.value = if (fallback == TextToSpeech.LANG_MISSING_DATA || fallback == TextToSpeech.LANG_NOT_SUPPORTED) {
                            "未找到中文 TTS 语音包，请在系统设置中下载"
                        } else {
                            "未找到中文 TTS，已回退到系统默认语言"
                        }
                    } else {
                        _statusNote.value = null
                    }
                    engine.setSpeechRate(speechRate)
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _speaking.value = true
                        }

                        override fun onDone(utteranceId: String?) {
                            _speaking.value = false
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _speaking.value = false
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            _speaking.value = false
                        }
                    })
                    initialized = true
                    _available.value = true
                } else {
                    initialized = false
                    _available.value = false
                    _statusNote.value = "系统 TTS 引擎不可用"
                }
            }
        }.onFailure {
            _available.value = false
            _statusNote.value = "TTS 初始化失败：${it.message ?: "unknown"}"
        }
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.6f, 1.8f)
        speechRate = clamped
        runCatching { tts?.setSpeechRate(clamped) }
    }

    fun speak(rawText: String, flush: Boolean = true) {
        if (!initialized) return
        val text = cleanTextForSpeech(rawText)
        if (text.isEmpty()) return
        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        runCatching {
            tts?.speak(text, queueMode, null, UUID.randomUUID().toString())
        }
    }

    fun stop() {
        runCatching { tts?.stop() }
        _speaking.value = false
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        initialized = false
    }

    companion object {
        /** Strips common markdown syntax so spoken replies sound natural. */
        internal fun cleanTextForSpeech(raw: String): String = raw
            .replace(Regex("```[\\s\\S]*?```"), " 代码块已省略 ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("^#+\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(500)
    }
}
