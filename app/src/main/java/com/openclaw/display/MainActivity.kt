package com.openclaw.display

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.openclaw.display.kiosk.ImmersiveHelper
import com.openclaw.display.kiosk.KioskManager
import com.openclaw.display.kiosk.RoomAdminCommand
import com.openclaw.display.kiosk.RoomCommandBus
import com.openclaw.display.media.RoomNotificationListener
import com.openclaw.display.ui.ConversationScreen
import com.openclaw.display.ui.OpenClawRoomTheme
import com.openclaw.display.ui.PinPromptDialog
import com.openclaw.display.ui.RoomBackground
import com.openclaw.display.ui.SettingsScreen
import com.openclaw.display.ui.StandbyScreen
import com.openclaw.display.ui.roomAccentColor
import com.openclaw.display.voice.SttState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: DisplayViewModel by viewModels()
    private lateinit var kioskManager: KioskManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kioskManager = KioskManager(this)

        // Bind Activity-scoped LockTask transitions for Device Owner ADB commands.
        lifecycleScope.launch {
            RoomCommandBus.commands.collect { cmd ->
                when (cmd) {
                    RoomAdminCommand.KioskOn -> {
                        kioskManager.enableKiosk(this@MainActivity)
                        viewModel.refreshSystemStatus()
                    }
                    RoomAdminCommand.KioskOff -> {
                        kioskManager.disableKiosk(this@MainActivity)
                        viewModel.refreshSystemStatus()
                    }
                    RoomAdminCommand.KioskRemoveOwner -> {
                        kioskManager.removeDeviceOwner(this@MainActivity)
                        viewModel.refreshSystemStatus()
                    }
                    else -> Unit
                }
            }
        }

        setContent {
            OpenClawRoomTheme {
                val state by viewModel.uiState.collectAsState()
                val context = LocalContext.current

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    if (granted) {
                        viewModel.toggleVoiceInput()
                    } else {
                        Toast.makeText(context, getString(R.string.voice_permission_needed), Toast.LENGTH_SHORT).show()
                    }
                }

                val imagePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) viewModel.importBackground(uri, BackgroundType.IMAGE)
                }

                val videoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) viewModel.importBackground(uri, BackgroundType.VIDEO)
                }

                val startVoiceSafely: () -> Unit = {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        viewModel.toggleVoiceInput()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }

                LaunchedEffect(state.settings.immersiveKiosk) {
                    ImmersiveHelper.applyImmersive(window, state.settings.immersiveKiosk)
                }
                LaunchedEffect(state.settings.keepScreenOn) {
                    ImmersiveHelper.applyKeepScreenOn(window, state.settings.keepScreenOn)
                }
                LaunchedEffect(state.settings.nightDim) {
                    ImmersiveHelper.applyNightDim(window, state.settings.nightDim)
                }

                val accent = roomAccentColor(
                    connectionState = state.connectionState,
                    sttState = state.sttState,
                    isStreaming = state.activeRunId != null,
                    isSpeaking = state.ttsSpeaking,
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures { viewModel.onUserInteraction() }
                        }
                ) {
                    RoomBackground(
                        backgroundType = state.settings.backgroundType,
                        backgroundPath = state.settings.backgroundPath,
                        accentTint = accent,
                        nightDim = state.settings.nightDim,
                    )

                    Crossfade(targetState = state.displayMode, label = "display_mode") { mode ->
                        when (mode) {
                            DisplayMode.STANDBY -> StandbyScreen(
                                state = state,
                                onOpenConversation = { viewModel.setDisplayMode(DisplayMode.CONVERSATION) },
                                onVoiceTalk = {
                                    viewModel.setDisplayMode(DisplayMode.CONVERSATION)
                                    startVoiceSafely()
                                },
                                onQuickAction = { prompt -> viewModel.sendMessage(prompt) },
                                onOpenSettings = viewModel::requestOpenSettings,
                                onToggleNightDim = viewModel::toggleNightDim,
                                onMediaPrev = viewModel::mediaPrev,
                                onMediaPlayPause = viewModel::mediaPlayPause,
                                onMediaNext = viewModel::mediaNext,
                            )
                            DisplayMode.CONVERSATION -> ConversationScreen(
                                state = state,
                                onBackToStandby = { viewModel.setDisplayMode(DisplayMode.STANDBY) },
                                onOpenSettings = viewModel::requestOpenSettings,
                                onConnectClick = { viewModel.connect(state.settings.gatewayUrl, null) },
                                onDisconnectClick = viewModel::disconnect,
                                onSelectSession = viewModel::selectSession,
                                onNewSession = viewModel::createNewSession,
                                onRefreshHistory = { viewModel.refreshHistory() },
                                onDraftChange = viewModel::updateDraft,
                                onSend = { viewModel.sendMessage() },
                                onAbort = viewModel::abortActiveRun,
                                onToggleVoice = startVoiceSafely,
                                onToggleTts = viewModel::toggleTtsAutoSpeak,
                                onSpeakMessage = viewModel::speakText,
                                onDismissBanner = viewModel::dismissBanner,
                                onMediaPrev = viewModel::mediaPrev,
                                onMediaPlayPause = viewModel::mediaPlayPause,
                                onMediaNext = viewModel::mediaNext,
                            )
                        }
                    }

                    if (state.showPinPrompt) {
                        PinPromptDialog(
                            errorText = state.pinError,
                            onSubmit = viewModel::submitPin,
                            onDismiss = viewModel::dismissPinPrompt,
                        )
                    }

                    if (state.showSettings) {
                        SettingsScreen(
                            state = state,
                            onDismiss = viewModel::closeSettings,
                            onConnect = viewModel::connect,
                            onClearDeviceToken = viewModel::clearStoredDeviceToken,
                            onUpdateSettings = viewModel::updateSettings,
                            onPickImageBg = { imagePicker.launch(arrayOf("image/*")) },
                            onPickVideoBg = { videoPicker.launch(arrayOf("video/*")) },
                            onResetBg = viewModel::resetBackgroundToDefault,
                            onOpenNotificationSettings = {
                                RoomNotificationListener.openNotificationAccessSettings(context)
                            },
                            onOpenAndroidSettings = {
                                runCatching {
                                    startActivity(Intent(Settings.ACTION_SETTINGS))
                                }
                            },
                            onSavePin = viewModel::savePin,
                            onClearPin = viewModel::clearPin,
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val settings = viewModel.uiState.value.settings
        ImmersiveHelper.applyImmersive(window, settings.immersiveKiosk)
        ImmersiveHelper.applyKeepScreenOn(window, settings.keepScreenOn)
        ImmersiveHelper.applyNightDim(window, settings.nightDim)
        viewModel.refreshSystemStatus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            ImmersiveHelper.applyImmersive(window, viewModel.uiState.value.settings.immersiveKiosk)
        }
    }
}
