package com.openclaw.display

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import java.io.File
import java.net.URI
import java.util.Locale

enum class DisplayMode {
    STANDBY,
    CONVERSATION,
}

enum class BackgroundType {
    DEFAULT,
    IMAGE,
    VIDEO,
}

data class QuickAction(
    val label: String,
    val prompt: String,
)

val DEFAULT_QUICK_ACTIONS = listOf(
    QuickAction("今日摘要", "给我一个简短的今日待办与重点摘要"),
    QuickAction("天气提醒", "今天天气怎么样，出门需要注意什么？"),
    QuickAction("晚安模式", "晚安，帮我总结今天完成的事项"),
)

enum class CustomWidgetKind {
    NONE,
    HTTPS_URL,
    INLINE_HTML,
}

data class CustomWidgetSpec(
    val kind: CustomWidgetKind,
    val value: String,
)

/** Classifies user-entered custom widget source safely: only HTTPS URLs or inline HTML are accepted. */
internal fun parseCustomWidgetSpec(raw: String): CustomWidgetSpec {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return CustomWidgetSpec(CustomWidgetKind.NONE, "")
    val looksLikeUrl = trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)
    if (looksLikeUrl) {
        val uri = runCatching { URI(trimmed) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.US)
        return if (scheme == "https" && !uri.host.isNullOrBlank()) {
            CustomWidgetSpec(CustomWidgetKind.HTTPS_URL, trimmed)
        } else {
            CustomWidgetSpec(CustomWidgetKind.NONE, "")
        }
    }
    return CustomWidgetSpec(CustomWidgetKind.INLINE_HTML, trimmed)
}

data class RoomSettings(
    val gatewayUrl: String = "",
    val sessionKey: String = "main",
    val keepScreenOn: Boolean = true,
    val immersiveKiosk: Boolean = true,
    val idleStandbyMinutes: Int = 5,
    val nightDim: Boolean = false,
    val backgroundType: BackgroundType = BackgroundType.DEFAULT,
    val backgroundPath: String? = null,
    val ttsAutoSpeak: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val showMediaCard: Boolean = true,
    val showNotifications: Boolean = true,
    val showQuickActions: Boolean = true,
    val customWidgetSource: String = "",
)

class RoomSettingsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(
        "openclaw_display_settings",
        Context.MODE_PRIVATE,
    )

    fun load(): RoomSettings {
        val bgTypeName = prefs.getString("bg_type", BackgroundType.DEFAULT.name)
        val bgType = runCatching { BackgroundType.valueOf(bgTypeName.orEmpty()) }
            .getOrDefault(BackgroundType.DEFAULT)
        val bgPath = prefs.getString("bg_path", null)?.takeIf { File(it).exists() }
        val effectiveType = if (bgPath == null) BackgroundType.DEFAULT else bgType
        return RoomSettings(
            gatewayUrl = prefs.getString("gateway_url", "").orEmpty(),
            sessionKey = prefs.getString("session_key", "main")?.takeIf { it.isNotBlank() } ?: "main",
            keepScreenOn = prefs.getBoolean("keep_screen_on", true),
            immersiveKiosk = prefs.getBoolean("immersive_kiosk", true),
            idleStandbyMinutes = prefs.getInt("idle_standby_minutes", 5),
            nightDim = prefs.getBoolean("night_dim", false),
            backgroundType = effectiveType,
            backgroundPath = bgPath,
            ttsAutoSpeak = prefs.getBoolean("tts_auto_speak", true),
            ttsSpeechRate = prefs.getFloat("tts_speech_rate", 1.0f).coerceIn(0.6f, 1.8f),
            showMediaCard = prefs.getBoolean("show_media_card", true),
            showNotifications = prefs.getBoolean("show_notifications", true),
            showQuickActions = prefs.getBoolean("show_quick_actions", true),
            customWidgetSource = prefs.getString("custom_widget_source", "").orEmpty(),
        )
    }

    fun save(settings: RoomSettings) {
        prefs.edit()
            .putString("gateway_url", settings.gatewayUrl.trim())
            .putString("session_key", settings.sessionKey.trim().ifEmpty { "main" })
            .putBoolean("keep_screen_on", settings.keepScreenOn)
            .putBoolean("immersive_kiosk", settings.immersiveKiosk)
            .putInt("idle_standby_minutes", settings.idleStandbyMinutes)
            .putBoolean("night_dim", settings.nightDim)
            .putString("bg_type", settings.backgroundType.name)
            .putString("bg_path", settings.backgroundPath)
            .putBoolean("tts_auto_speak", settings.ttsAutoSpeak)
            .putFloat("tts_speech_rate", settings.ttsSpeechRate.coerceIn(0.6f, 1.8f))
            .putBoolean("show_media_card", settings.showMediaCard)
            .putBoolean("show_notifications", settings.showNotifications)
            .putBoolean("show_quick_actions", settings.showQuickActions)
            .putString("custom_widget_source", settings.customWidgetSource.trim())
            .apply()
    }

    /**
     * Copies a user-picked image/video into app-private storage so Android 10 scoped storage
     * never breaks background playback after restarts.
     */
    fun importBackgroundMedia(uri: Uri, type: BackgroundType): String? {
        if (type == BackgroundType.DEFAULT) return null
        val dir = File(appContext.filesDir, "room_bg").apply { mkdirs() }
        // Remove previous background files to avoid unbounded disk usage.
        dir.listFiles()?.forEach { runCatching { it.delete() } }

        val mime = appContext.contentResolver.getType(uri)
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?: if (type == BackgroundType.VIDEO) "mp4" else "jpg"
        val dest = File(dir, "background.$ext")
        return runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            dest.absolutePath
        }.getOrNull()
    }

    fun clearBackgroundMedia() {
        val dir = File(appContext.filesDir, "room_bg")
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }
}
