package com.openclaw.display.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.Brightness7
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openclaw.display.R
import com.openclaw.display.RoomUiState
import com.openclaw.display.voice.SttState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StandbyScreen(
    state: RoomUiState,
    onOpenConversation: () -> Unit,
    onVoiceTalk: () -> Unit,
    onQuickAction: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onToggleNightDim: () -> Unit,
    onMediaPrev: () -> Unit,
    onMediaPlayPause: () -> Unit,
    onMediaNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(1_000L)
        }
    }
    val timeText = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(now) }
    val dateText = remember(now) { SimpleDateFormat("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE).format(now) }
    val accent = roomAccentColor(
        connectionState = state.connectionState,
        sttState = state.sttState,
        isStreaming = state.activeRunId != null,
        isSpeaking = state.ttsSpeaking,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onOpenConversation,
            )
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Clock, Date, Status Orb & quick top-level controls
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatusPill(state = state.connectionState, onClick = onOpenSettings)
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.labelMedium,
                        color = RoomColors.TextMuted,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AmbientStatusOrb(
                            color = accent,
                            isActive = state.sttState is SttState.Listening || state.activeRunId != null || state.ttsSpeaking,
                            size = 48.dp,
                        )
                        Text(
                            text = timeText,
                            fontSize = 68.sp,
                            lineHeight = 72.sp,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-2).sp,
                            color = RoomColors.TextPrimary,
                        )
                    }
                    Text(
                        text = dateText,
                        style = MaterialTheme.typography.titleMedium,
                        color = RoomColors.TextSecondary,
                        modifier = Modifier.padding(start = 60.dp),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlassCard(onClick = onOpenConversation) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = RoomColors.Accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.standby_tap_to_talk),
                                style = MaterialTheme.typography.labelMedium,
                                color = RoomColors.TextPrimary,
                            )
                        }
                    }
                    IconButton(onClick = onVoiceTalk) {
                        Icon(
                            Icons.Rounded.Mic,
                            contentDescription = "语音对话",
                            tint = if (state.sttState is SttState.Listening) RoomColors.Listening else RoomColors.TextPrimary,
                        )
                    }
                    IconButton(onClick = onToggleNightDim) {
                        Icon(
                            imageVector = if (state.settings.nightDim) Icons.Rounded.Brightness7 else Icons.Rounded.Brightness4,
                            contentDescription = stringResource(
                                if (state.settings.nightDim) R.string.standby_dim_off else R.string.standby_dim_on
                            ),
                            tint = RoomColors.TextSecondary,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.mode_settings),
                            tint = RoomColors.TextSecondary,
                        )
                    }
                }
            }

            // Right: Contextual Smart Display Cards (reply preview, music, notifications, widget, quick actions)
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                GlassCard(onClick = onOpenConversation, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.standby_last_reply),
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.Accent,
                        )
                        Text(
                            text = state.lastAssistantReply?.text
                                ?: stringResource(R.string.standby_no_reply),
                            style = MaterialTheme.typography.bodyLarge,
                            color = RoomColors.TextPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (state.settings.showMediaCard && state.nowPlaying != null) {
                    NowPlayingCard(
                        state = state.nowPlaying,
                        onPrev = onMediaPrev,
                        onPlayPause = onMediaPlayPause,
                        onNext = onMediaNext,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (state.settings.showNotifications && state.notifications.isNotEmpty()) {
                    NotificationsCard(
                        items = state.notifications,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (state.settings.customWidgetSource.isNotBlank()) {
                    CustomWidgetCard(
                        rawSource = state.settings.customWidgetSource,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (state.settings.showQuickActions && state.quickActions.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.quickActions.forEach { action ->
                            AssistChip(
                                onClick = { onQuickAction(action.prompt) },
                                label = {
                                    Text(
                                        text = action.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = RoomColors.TextPrimary,
                                    )
                                },
                                shape = RoundedCornerShape(50),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = RoomColors.SurfaceGlass,
                                ),
                                border = AssistChipDefaults.assistChipBorder(
                                    enabled = true,
                                    borderColor = RoomColors.SurfaceOutline,
                                ),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
            }
        }
    }
}
