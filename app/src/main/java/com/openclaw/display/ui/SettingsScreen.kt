package com.openclaw.display.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openclaw.display.BackgroundType
import com.openclaw.display.R
import com.openclaw.display.RoomSettings
import com.openclaw.display.RoomUiState

@Composable
fun SettingsScreen(
    state: RoomUiState,
    onDismiss: () -> Unit,
    onConnect: (url: String, token: String?) -> Unit,
    onClearDeviceToken: () -> Unit,
    onUpdateSettings: ((RoomSettings) -> RoomSettings) -> Unit,
    onPickImageBg: () -> Unit,
    onPickVideoBg: () -> Unit,
    onResetBg: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
    onSavePin: (String) -> Boolean,
    onClearPin: () -> Unit,
) {
    var url by remember(state.settings.gatewayUrl) { mutableStateOf(state.settings.gatewayUrl) }
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var sessionKey by remember(state.settings.sessionKey) { mutableStateOf(state.settings.sessionKey) }
    var customWidget by remember(state.settings.customWidgetSource) { mutableStateOf(state.settings.customWidgetSource) }
    var showClearTokenConfirm by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = RoomColors.Background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = {
                        onUpdateSettings {
                            it.copy(
                                gatewayUrl = url.trim(),
                                sessionKey = sessionKey.trim().ifEmpty { "main" },
                                customWidgetSource = customWidget.trim(),
                            )
                        }
                        if (url.isNotBlank()) {
                            onConnect(url.trim(), token.trim().ifEmpty { null })
                        }
                        onDismiss()
                    }) {
                        Text(stringResource(R.string.action_save) + " & " + stringResource(R.string.action_connect))
                    }
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_close), tint = RoomColors.TextPrimary)
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = RoomColors.SurfaceOutline)

                // Scrollable 2-column friendly settings body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SectionTitle(stringResource(R.string.settings_section_gateway))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text(stringResource(R.string.settings_gateway_url)) },
                            placeholder = { Text("wss://gateway.example.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1.2f),
                        )
                        OutlinedTextField(
                            value = sessionKey,
                            onValueChange = { sessionKey = it },
                            label = { Text(stringResource(R.string.settings_session_key)) },
                            singleLine = true,
                            modifier = Modifier.weight(0.6f),
                        )
                    }
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text(stringResource(R.string.settings_gateway_token)) },
                        supportingText = { Text(stringResource(R.string.settings_gateway_token_helper)) },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = stringResource(
                                    if (state.hasStoredDeviceToken) R.string.settings_device_token_saved
                                    else R.string.settings_device_token_missing
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (state.hasStoredDeviceToken) RoomColors.Online else RoomColors.TextSecondary,
                            )
                            Text(
                                text = "${stringResource(R.string.settings_device_id)}: ${state.deviceId.take(20)}…",
                                style = MaterialTheme.typography.labelMedium,
                                color = RoomColors.TextMuted,
                            )
                        }
                        if (state.hasStoredDeviceToken) {
                            OutlinedButton(onClick = { showClearTokenConfirm = true }) {
                                Text(stringResource(R.string.settings_clear_token), color = RoomColors.Error)
                            }
                        }
                    }

                    HorizontalDivider(color = RoomColors.SurfaceOutline)
                    SectionTitle(stringResource(R.string.settings_section_room))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_room_bg), style = MaterialTheme.typography.bodyLarge)
                        OutlinedButton(onClick = onPickImageBg) { Text(stringResource(R.string.settings_room_bg_image)) }
                        OutlinedButton(onClick = onPickVideoBg) { Text(stringResource(R.string.settings_room_bg_video)) }
                        if (state.settings.backgroundType != BackgroundType.DEFAULT) {
                            TextButton(onClick = onResetBg) { Text(stringResource(R.string.settings_room_bg_default)) }
                        }
                    }
                    ToggleRow(
                        title = stringResource(R.string.settings_keep_screen_on),
                        checked = state.settings.keepScreenOn,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(keepScreenOn = checked) } },
                    )
                    ToggleRow(
                        title = stringResource(R.string.settings_immersive_kiosk),
                        checked = state.settings.immersiveKiosk,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(immersiveKiosk = checked) } },
                    )
                    ToggleRow(
                        title = stringResource(R.string.settings_night_dim),
                        checked = state.settings.nightDim,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(nightDim = checked) } },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.settings_idle_standby), style = MaterialTheme.typography.bodyLarge)
                        listOf(0 to "关闭", 1 to "1 分钟", 5 to "5 分钟", 15 to "15 分钟").forEach { (mins, label) ->
                            FilterChip(
                                selected = state.settings.idleStandbyMinutes == mins,
                                onClick = { onUpdateSettings { it.copy(idleStandbyMinutes = mins) } },
                                label = { Text(label) },
                            )
                        }
                    }

                    HorizontalDivider(color = RoomColors.SurfaceOutline)
                    SectionTitle(stringResource(R.string.settings_section_voice))
                    ToggleRow(
                        title = stringResource(R.string.settings_tts_enabled),
                        checked = state.settings.ttsAutoSpeak,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(ttsAutoSpeak = checked) } },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_tts_rate, state.settings.ttsSpeechRate),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = state.settings.ttsSpeechRate,
                            onValueChange = { r -> onUpdateSettings { it.copy(ttsSpeechRate = r) } },
                            valueRange = 0.6f..1.8f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (!state.sttAvailable) {
                        Text(
                            text = stringResource(R.string.voice_stt_unavailable),
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.Warning,
                        )
                    }
                    if (!state.ttsNote.isNullOrBlank()) {
                        Text(
                            text = state.ttsNote,
                            style = MaterialTheme.typography.labelMedium,
                            color = RoomColors.Warning,
                        )
                    }

                    HorizontalDivider(color = RoomColors.SurfaceOutline)
                    SectionTitle(stringResource(R.string.settings_section_widgets))
                    ToggleRow(
                        title = stringResource(R.string.settings_show_media_card),
                        checked = state.settings.showMediaCard,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(showMediaCard = checked) } },
                    )
                    ToggleRow(
                        title = stringResource(R.string.settings_show_notifications),
                        checked = state.settings.showNotifications,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(showNotifications = checked) } },
                    )
                    ToggleRow(
                        title = stringResource(R.string.settings_show_quick_actions),
                        checked = state.settings.showQuickActions,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(showQuickActions = checked) } },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                if (state.notificationAccessGranted) R.string.settings_notif_access_granted
                                else R.string.settings_notif_access_missing
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (state.notificationAccessGranted) RoomColors.Online else RoomColors.Warning,
                        )
                        OutlinedButton(onClick = onOpenNotificationSettings) {
                            Text(stringResource(R.string.settings_notif_access_btn))
                        }
                    }
                    OutlinedTextField(
                        value = customWidget,
                        onValueChange = { customWidget = it },
                        label = { Text(stringResource(R.string.settings_custom_widget_title)) },
                        placeholder = { Text("https://... 或 <div>欢迎回家</div>") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    HorizontalDivider(color = RoomColors.SurfaceOutline)
                    SectionTitle(stringResource(R.string.settings_section_kiosk))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                if (state.isPinSet) R.string.settings_pin_enabled
                                else R.string.settings_pin_disabled
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showPinDialog = true }) {
                                Text(stringResource(R.string.settings_pin_set))
                            }
                            if (state.isPinSet) {
                                TextButton(onClick = onClearPin) {
                                    Text(stringResource(R.string.settings_pin_clear), color = RoomColors.Error)
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                if (state.isDeviceOwner) R.string.settings_kiosk_owner_active
                                else R.string.settings_kiosk_owner_inactive
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = RoomColors.TextSecondary,
                        )
                        OutlinedButton(onClick = onOpenAndroidSettings) {
                            Text(stringResource(R.string.settings_open_android))
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    if (showClearTokenConfirm) {
        AlertDialog(
            onDismissRequest = { showClearTokenConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_token)) },
            text = { Text(stringResource(R.string.settings_clear_token_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearTokenConfirm = false
                    onClearDeviceToken()
                }) { Text(stringResource(R.string.action_clear), color = RoomColors.Error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearTokenConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (showPinDialog) {
        var newPin by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text(stringResource(R.string.settings_pin_set)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { if (it.length <= 6 && it.all { c -> c in '0'..'9' }) newPin = it },
                        label = { Text("4–6 位数字 PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                    err?.let { Text(it, color = RoomColors.Error, style = MaterialTheme.typography.labelMedium) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onSavePin(newPin)) {
                        showPinDialog = false
                    } else {
                        err = "请输入 4–6 位纯数字"
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
fun PinPromptDialog(
    errorText: String?,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_pin_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 6 && it.all { c -> c in '0'..'9' }) pin = it },
                    label = { Text(stringResource(R.string.settings_pin_prompt)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                errorText?.let {
                    Text(it, color = RoomColors.Error, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(pin) }) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = RoomColors.Accent,
    )
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
