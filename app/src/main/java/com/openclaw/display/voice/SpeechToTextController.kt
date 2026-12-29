package com.openclaw.display.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

sealed interface SttState {
    data object Idle : SttState
    data object Unavailable : SttState
    data object Listening : SttState
    data class Partial(val text: String) : SttState
    data class Error(val message: String) : SttState
}

/**
 * Lightweight Android SpeechRecognizer wrapper with explicit availability checks
 * so non-GMS Huawei devices (e.g. P20 on EMUI 10) degrade gracefully instead of crashing.
 */
class SpeechToTextController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    private val _state = MutableStateFlow<SttState>(
        if (isAvailable()) SttState.Idle else SttState.Unavailable
    )
    val state: StateFlow<SttState> = _state.asStateFlow()

    var onFinalResult: ((String) -> Unit)? = null

    fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    }.getOrDefault(false)

    fun refreshAvailability() {
        if (_state.value !is SttState.Listening && _state.value !is SttState.Partial) {
            _state.value = if (isAvailable()) SttState.Idle else SttState.Unavailable
        }
    }

    fun startListening() {
        mainHandler.post {
            if (!isAvailable()) {
                _state.value = SttState.Unavailable
                return@post
            }
            stopInternal()
            val instance = runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
            if (instance == null) {
                _state.value = SttState.Unavailable
                return@post
            }
            instance.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = SttState.Listening
                }

                override fun onBeginningOfSpeech() {
                    _state.value = SttState.Listening
                }

                override fun onRmsChanged(rmsdB: Float) = Unit

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    val message = mapError(error)
                    _state.value = if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        SttState.Idle
                    } else {
                        SttState.Error(message)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    _state.value = SttState.Idle
                    if (text.isNotEmpty()) {
                        onFinalResult?.invoke(text)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty()) {
                        _state.value = SttState.Partial(text)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer = instance
            runCatching { instance.startListening(intent) }
                .onFailure {
                    _state.value = SttState.Error("无法启动语音识别：${it.message ?: "unknown"}")
                }
        }
    }

    fun stopListening() {
        mainHandler.post {
            stopInternal()
            _state.value = if (isAvailable()) SttState.Idle else SttState.Unavailable
        }
    }

    fun release() {
        mainHandler.post { stopInternal() }
    }

    private fun stopInternal() {
        runCatching { recognizer?.stopListening() }
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun mapError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "音频采集失败"
        SpeechRecognizer.ERROR_CLIENT -> "语音识别客户端错误"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少麦克风权限"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别网络异常"
        SpeechRecognizer.ERROR_NO_MATCH -> "未听清，请重试"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别服务忙"
        SpeechRecognizer.ERROR_SERVER -> "语音识别服务异常"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未检测到说话"
        else -> "语音识别错误 ($code)"
    }
}
