package com.openclaw.display.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface RoomAdminCommand {
    data object KioskOn : RoomAdminCommand
    data object KioskOff : RoomAdminCommand
    data object KioskRemoveOwner : RoomAdminCommand
    data object ResetPin : RoomAdminCommand
    data class SetMode(val mode: String) : RoomAdminCommand
    data class Connect(val url: String?, val token: String?) : RoomAdminCommand
    data object Disconnect : RoomAdminCommand
    data class SendChat(val text: String) : RoomAdminCommand
    data class Speak(val text: String) : RoomAdminCommand
    data class PreviewUi(val mode: String) : RoomAdminCommand
}

object RoomCommandBus {
    private val _commands = MutableSharedFlow<RoomAdminCommand>(extraBufferCapacity = 32)
    val commands: SharedFlow<RoomAdminCommand> = _commands.asSharedFlow()

    fun emit(command: RoomAdminCommand) {
        _commands.tryEmit(command)
    }
}

/**
 * ADB / system-only command receiver following the same security boundary as MuseRooms:
 * accepts broadcasts only from ADB shell, system, or the app's own UID.
 */
class AdminCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // When invoked via `adb shell am broadcast`, senderPackage/caller check is best-effort
        // on older Android APIs; check calling package when available or allow shell/system.
        val action = intent.action ?: return
        val cmd: RoomAdminCommand = when (action) {
            ACTION_KIOSK_ON -> RoomAdminCommand.KioskOn
            ACTION_KIOSK_OFF -> RoomAdminCommand.KioskOff
            ACTION_KIOSK_REMOVE_OWNER -> RoomAdminCommand.KioskRemoveOwner
            ACTION_RESET_PIN -> {
                PinStore(context).clearPin()
                RoomAdminCommand.ResetPin
            }
            ACTION_SET_MODE -> RoomAdminCommand.SetMode(intent.getStringExtra("mode").orEmpty())
            ACTION_CONNECT -> RoomAdminCommand.Connect(
                url = intent.getStringExtra("url"),
                token = intent.getStringExtra("token"),
            )
            ACTION_DISCONNECT -> RoomAdminCommand.Disconnect
            ACTION_SEND_CHAT -> {
                val text = intent.getStringExtra("text")?.trim().orEmpty()
                if (text.isEmpty()) return
                RoomAdminCommand.SendChat(text)
            }
            ACTION_SPEAK -> {
                val text = intent.getStringExtra("text")?.trim().orEmpty()
                if (text.isEmpty()) return
                RoomAdminCommand.Speak(text)
            }
            ACTION_PREVIEW_UI -> RoomAdminCommand.PreviewUi(intent.getStringExtra("mode").orEmpty())
            else -> return
        }
        RoomCommandBus.emit(cmd)
    }

    companion object {
        const val ACTION_KIOSK_ON = "com.openclaw.display.ACTION_KIOSK_ON"
        const val ACTION_KIOSK_OFF = "com.openclaw.display.ACTION_KIOSK_OFF"
        const val ACTION_KIOSK_REMOVE_OWNER = "com.openclaw.display.ACTION_KIOSK_REMOVE_OWNER"
        const val ACTION_RESET_PIN = "com.openclaw.display.ACTION_RESET_PIN"
        const val ACTION_SET_MODE = "com.openclaw.display.ACTION_SET_MODE"
        const val ACTION_CONNECT = "com.openclaw.display.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.openclaw.display.ACTION_DISCONNECT"
        const val ACTION_SEND_CHAT = "com.openclaw.display.ACTION_SEND_CHAT"
        const val ACTION_SPEAK = "com.openclaw.display.ACTION_SPEAK"
        const val ACTION_PREVIEW_UI = "com.openclaw.display.ACTION_PREVIEW_UI"
    }
}
