package com.openclaw.display.media

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Reads active MediaSessions (for the now-playing card) and phone notifications
 * (for standby notification overlays). Compatible with Android 10 (API 29) and newer.
 */
class RoomNotificationListener : NotificationListenerService() {
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            bindController(controllers.orEmpty())
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishNowPlaying(activeController)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishNowPlaying(activeController)
        }

        override fun onSessionDestroyed() {
            activeController = null
            RoomMediaBus.transportControls = null
            RoomMediaBus.updateNowPlaying(null)
            refreshSessions()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        RoomMediaBus.setListenerConnected(true)
        mediaSessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        runCatching {
            mediaSessionManager?.addOnActiveSessionsChangedListener(
                sessionsChangedListener,
                ComponentName(this, RoomNotificationListener::class.java),
            )
        }
        refreshSessions()
        publishNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        RoomMediaBus.setListenerConnected(false)
        detachController()
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        publishNotifications()
        refreshSessions()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        publishNotifications()
    }

    override fun onDestroy() {
        detachController()
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        RoomMediaBus.setListenerConnected(false)
        super.onDestroy()
    }

    private fun refreshSessions() {
        val manager = mediaSessionManager ?: return
        val controllers = runCatching {
            manager.getActiveSessions(ComponentName(this, RoomNotificationListener::class.java))
        }.getOrDefault(emptyList())
        bindController(controllers)
    }

    private fun bindController(controllers: List<MediaController>) {
        // Prefer an actively playing session; otherwise keep the first session with metadata.
        val picked = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull {
            it.metadata != null
        } ?: controllers.firstOrNull()

        if (picked?.sessionToken != activeController?.sessionToken) {
            detachController()
            activeController = picked
            picked?.registerCallback(controllerCallback)
        }

        val controller = activeController
        RoomMediaBus.transportControls = controller?.let { ctrl ->
            object : MediaControlDelegate {
                override fun playPause() {
                    val state = ctrl.playbackState?.state
                    if (state == PlaybackState.STATE_PLAYING) {
                        ctrl.transportControls.pause()
                    } else {
                        ctrl.transportControls.play()
                    }
                }

                override fun skipNext() {
                    ctrl.transportControls.skipToNext()
                }

                override fun skipPrevious() {
                    ctrl.transportControls.skipToPrevious()
                }
            }
        }
        publishNowPlaying(controller)
    }

    private fun detachController() {
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        activeController = null
    }

    private fun publishNowPlaying(controller: MediaController?) {
        if (controller == null) {
            RoomMediaBus.updateNowPlaying(null)
            return
        }
        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        if (title.isBlank()) {
            RoomMediaBus.updateNowPlaying(null)
            return
        }
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        RoomMediaBus.updateNowPlaying(
            NowPlayingState(
                title = title.trim(),
                artist = artist.trim(),
                album = album.trim(),
                packageName = controller.packageName.orEmpty(),
                isPlaying = playing,
                artBitmap = art,
            )
        )
    }

    private fun publishNotifications() {
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        val selfPkg = packageName
        val pm = packageManager
        val items = active
            .asSequence()
            .filter { sbn ->
                sbn.packageName != selfPkg &&
                    !sbn.isOngoing &&
                    sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
            }
            .sortedByDescending { it.postTime }
            .take(6)
            .mapNotNull { sbn ->
                val extras = sbn.notification.extras ?: return@mapNotNull null
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                if (title.isEmpty() && text.isEmpty()) return@mapNotNull null
                val appLabel = runCatching {
                    val info = pm.getApplicationInfo(sbn.packageName, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrDefault(sbn.packageName)
                RoomNotificationItem(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appLabel = appLabel,
                    title = title,
                    text = text,
                    postTimeMs = sbn.postTime,
                )
            }
            .toList()
        RoomMediaBus.updateNotifications(items)
    }

    companion object {
        fun isNotificationAccessGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val expected = ComponentName(context, RoomNotificationListener::class.java).flattenToString()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }

        fun openNotificationAccessSettings(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
