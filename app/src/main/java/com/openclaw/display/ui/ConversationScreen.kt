package com.openclaw.display.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openclaw.display.ChatMessageItem
import com.openclaw.display.ChatRole
import com.openclaw.display.ConnectionState
import com.openclaw.display.R
import com.openclaw.display.RoomUiState
import com.openclaw.display.voice.SttState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConversationScreen(
    state: RoomUiState,
    onBackToStandby: () -> Unit,
    onOpenSettings: () -> Unit,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onRefreshHistory: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onAbort: () -> Unit,
    onToggleVoice: () -> Unit,
    onToggleTts: () -> Unit,
    onSpeakMessage: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onMediaPrev: () -> Unit,
    onMediaPlayPause: () -> Unit,
    onMediaNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val accent = roomAccentColor(
        connectionState = state.connectionState,
        sttState = state.sttState,
        isStreaming = state.activeRunId != null,
        isSpeaking = state.ttsSpeaking,
    )

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Left sidebar (compact for Huawei P20 18.7:9 landscape height ~360dp)
        GlassCard(
            modifier = Modifier
                .width(196.dp)
                .fillMaxHeight(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AmbientStatusOrb(
                        color = accent,
                        isActive = state.activeRunId != null || state.sttState is SttState.Listening || state.ttsSpeaking,
                        size = 24.dp,
                    )
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                StatusPill(state = state.connectionState, onClick = onOpenSettings, modifier = Modifier.fillMaxWidth())

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.isConnected) {
                        OutlinedButton(
                            onClick = onDisconnectClick,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(32.dp),
                        ) {
                            Text(stringResource(R.string.action_disconnect), style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        Button(
                            onClick = {
                                if (state.settings.gatewayUrl.isBlank()) onOpenSettings() else onConnectClick()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(32.dp),
                        ) {
                            Text(stringResource(R.string.action_connect), style = MaterialTheme.typography.labelMedium, color = Color(0xFF04131E))
                        }
                    }
                    IconButton(onClick = onBackToStandby, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Schedule, contentDescription = stringResource(R.string.mode_standby), tint = RoomColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.mode_settings), tint = RoomColors.TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.chat_sessions), style = MaterialTheme.typography.labelMedium, color = RoomColors.TextMuted)
                    IconButton(onClick = onNewSession, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.chat_new_session), tint = RoomColors.Accent, modifier = Modifier.size(16.dp))
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val itemsToShow = if (state.sessions.any { it.key == state.activeSessionKey }) {
                        state.sessions
                    } else {
                        listOf(
                            com.openclaw.display.SessionSummary(
                                key = state.activeSessionKey,
                                title = state.activeSessionKey,
                            )
                        ) + state.sessions
                    }
                    items(itemsToShow, key = { it.key }) { session ->
                        val selected = session.key == state.activeSessionKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) RoomColors.AccentDeep.copy(alpha = 0.55f) else Color.Transparent)
                                .clickable { onSelectSession(session.key) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (session.hasActiveRun) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(RoomColors.Accent))
                            }
                            Text(
                                text = session.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) RoomColors.TextPrimary else RoomColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Text(
                    text = "ID: ${state.deviceId.take(10)}…",
                    style = MaterialTheme.typography.labelMedium,
                    color = RoomColors.TextMuted,
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(state.deviceId))
                    },
                )
            }
        }

        // Right main conversation pane
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Compact top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = state.activeSessionTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onToggleTts, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (state.settings.ttsAutoSpeak) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                        contentDescription = stringResource(R.string.voice_tts_auto),
                        tint = if (state.settings.ttsAutoSpeak) RoomColors.Accent else RoomColors.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onRefreshHistory, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.action_refresh),
                        tint = RoomColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (state.isLoadingHistory) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = RoomColors.Accent,
                    trackColor = Color.Transparent,
                )
            }

            // Pairing required banner
            val conn = state.connectionState
            if (conn is ConnectionState.PairingRequired) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.pairing_banner_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = RoomColors.Warning,
                            )
                            val approveCmd = conn.requestId?.let { "openclaw devices approve $it" }
                                ?: "openclaw devices list"
                            Text(
                                text = stringResource(R.string.pairing_command_hint, approveCmd),
                                style = MaterialTheme.typography.labelMedium,
                                color = RoomColors.TextPrimary,
                            )
                            if (conn.waitingLive) {
                                Text(
                                    text = stringResource(R.string.pairing_banner_waiting),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = RoomColors.TextSecondary,
                                )
                            }
                        }
                        TextButton(onClick = {
                            val cmd = conn.requestId?.let { "openclaw devices approve $it" } ?: "openclaw devices list"
                            clipboard.setText(AnnotatedString(cmd))
                        }) { Text(stringResource(R.string.action_copy)) }
                        TextButton(onClick = onConnectClick) { Text(stringResource(R.string.action_retry)) }
                    }
                }
            }

            // Auth failure / general error banner
            val alertText = state.bannerMessage
                ?: (conn as? ConnectionState.AuthFailed)?.error?.friendlyMessage()
                ?: (state.sttState as? SttState.Error)?.message
            if (!alertText.isNullOrBlank()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = alertText,
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.Error,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (conn is ConnectionState.AuthFailed) {
                            TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.mode_settings)) }
                        } else {
                            IconButton(onClick = onDismissBanner, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = RoomColors.TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // Optional mini music bar beside conversation (inspired by MuseRooms)
            if (state.settings.showMediaCard && state.nowPlaying?.isPlaying == true) {
                NowPlayingCard(
                    state = state.nowPlaying,
                    onPrev = onMediaPrev,
                    onPlayPause = onMediaPlayPause,
                    onNext = onMediaNext,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Messages area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (state.messages.isEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(stringResource(R.string.chat_empty_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.chat_empty_subtitle), style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(state.messages, key = { it.id }) { msg ->
                            MessageBubble(
                                item = msg,
                                onCopy = { clipboard.setText(AnnotatedString(msg.text)) },
                                onSpeak = { onSpeakMessage(msg.text) },
                            )
                        }
                    }
                }
            }

            // Live partial STT caption bar
            val sttState = state.sttState
            if (sttState is SttState.Listening || sttState is SttState.Partial) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(RoomColors.Listening.copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AmbientStatusOrb(color = RoomColors.Listening, isActive = true, size = 18.dp)
                    Text(
                        text = (sttState as? SttState.Partial)?.text ?: stringResource(R.string.voice_listening),
                        style = MaterialTheme.typography.bodyMedium,
                        color = RoomColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Composer bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = onToggleVoice,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.sttState is SttState.Listening || state.sttState is SttState.Partial) {
                                RoomColors.Listening
                            } else {
                                RoomColors.SurfaceGlass
                            }
                        )
                        .border(1.dp, RoomColors.SurfaceOutline, CircleShape),
                ) {
                    Icon(
                        imageVector = if (state.sttAvailable) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = "语音输入",
                        tint = when {
                            state.sttState is SttState.Listening || state.sttState is SttState.Partial -> Color(0xFF041914)
                            state.sttAvailable -> RoomColors.Accent
                            else -> RoomColors.TextMuted
                        },
                    )
                }

                OutlinedTextField(
                    value = state.draftInput,
                    onValueChange = onDraftChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.chat_input_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = RoomColors.SurfaceGlass,
                        unfocusedContainerColor = RoomColors.SurfaceGlass,
                        focusedBorderColor = RoomColors.Accent,
                        unfocusedBorderColor = RoomColors.SurfaceOutline,
                        focusedTextColor = RoomColors.TextPrimary,
                        unfocusedTextColor = RoomColors.TextPrimary,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                )

                if (state.activeRunId != null) {
                    Button(
                        onClick = onAbort,
                        colors = ButtonDefaults.buttonColors(containerColor = RoomColors.Error),
                        shape = RoundedCornerShape(22.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_stop), color = Color.White)
                    }
                } else {
                    Button(
                        onClick = onSend,
                        enabled = state.draftInput.isNotBlank() && state.isConnected,
                        shape = RoundedCornerShape(22.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_send))
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(
    item: ChatMessageItem,
    onCopy: () -> Unit,
    onSpeak: () -> Unit,
) {
    val isUser = item.role == ChatRole.USER
    val bgColor = when {
        item.isError -> RoomColors.Error.copy(alpha = 0.22f)
        isUser -> RoomColors.UserBubble
        else -> RoomColors.AssistantBubble
    }
    val align = if (isUser) Alignment.End else Alignment.Start
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = align,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bgColor)
                .border(1.dp, RoomColors.SurfaceOutline.copy(alpha = if (isUser) 0.15f else 0.3f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (item.isError) Color(0xFFFFD1D1) else RoomColors.TextPrimary,
                )
                if (!item.errorDetail.isNullOrBlank()) {
                    Text(
                        text = item.errorDetail,
                        style = MaterialTheme.typography.labelMedium,
                        color = RoomColors.Error,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item.timestampMs?.let { ts ->
                        Text(
                            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts)),
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.TextMuted,
                        )
                    }
                    if (item.isStreaming) {
                        Text(
                            text = stringResource(R.string.chat_streaming),
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.Accent,
                        )
                    }
                    if (item.isInterrupted) {
                        Text(
                            text = stringResource(R.string.chat_interrupted),
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.Warning,
                        )
                    }
                    if (!isUser && !item.isStreaming && !item.isError) {
                        Icon(
                            imageVector = Icons.Rounded.VolumeUp,
                            contentDescription = "朗读",
                            tint = RoomColors.TextMuted,
                            modifier = Modifier.size(14.dp).clickable(onClick = onSpeak),
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        tint = RoomColors.TextMuted,
                        modifier = Modifier.size(14.dp).clickable(onClick = onCopy),
                    )
                }
            }
        }
    }
}
