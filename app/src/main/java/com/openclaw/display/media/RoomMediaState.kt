package com.openclaw.display.media

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NowPlayingState(
    val title: String,
    val artist: String,
    val album: String,
    val packageName: String,
    val isPlaying: Boolean,
    val artBitmap: Bitmap? = null,
)

data class RoomNotificationItem(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTimeMs: Long,
)

/**
 * In-process bridge fed by [RoomNotificationListener] so Compose UI stays decoupled from the service.
 */
object RoomMediaBus {
    private val _nowPlaying = MutableStateFlow<NowPlayingState?>(null)
    val nowPlaying: StateFlow<NowPlayingState?> = _nowPlaying.asStateFlow()

    private val _notifications = MutableStateFlow<List<RoomNotificationItem>>(emptyList())
    val notifications: StateFlow<List<RoomNotificationItem>> = _notifications.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected: StateFlow<Boolean> = _listenerConnected.asStateFlow()

    @Volatile
    internal var transportControls: MediaControlDelegate? = null

    fun updateNowPlaying(state: NowPlayingState?) {
        _nowPlaying.value = state
    }

    fun updateNotifications(items: List<RoomNotificationItem>) {
        _notifications.value = items
    }

    fun setListenerConnected(connected: Boolean) {
        _listenerConnected.value = connected
        if (!connected) {
            transportControls = null
        }
    }

    fun playPause() {
        transportControls?.playPause()
    }

    fun skipNext() {
        transportControls?.skipNext()
    }

    fun skipPrevious() {
        transportControls?.skipPrevious()
    }
}

interface MediaControlDelegate {
    fun playPause()
    fun skipNext()
    fun skipPrevious()
}
