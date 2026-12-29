package com.openclaw.display.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object RoomColors {
    val Background = Color(0xFF090C12)
    val Surface = Color(0xFF131924)
    val SurfaceGlass = Color(0xB8131924)
    val SurfaceElevated = Color(0xFF1C2535)
    val SurfaceOutline = Color(0x33FFFFFF)
    val TextPrimary = Color(0xFFF3F6FC)
    val TextSecondary = Color(0xFFA7B3C7)
    val TextMuted = Color(0xFF6E7B91)
    val Accent = Color(0xFF56C2FF)
    val AccentDeep = Color(0xFF1A6FA8)
    val Online = Color(0xFF39D98A)
    val Warning = Color(0xFFFFB547)
    val Error = Color(0xFFFF6B6B)
    val Speaking = Color(0xFF8B7CFF)
    val Listening = Color(0xFF2CE0B8)
    val UserBubble = Color(0xFF1E4C72)
    val AssistantBubble = Color(0xCC161E2C)
}

private val RoomDarkScheme = darkColorScheme(
    primary = RoomColors.Accent,
    onPrimary = Color(0xFF04131E),
    primaryContainer = RoomColors.AccentDeep,
    onPrimaryContainer = RoomColors.TextPrimary,
    secondary = RoomColors.Listening,
    onSecondary = Color(0xFF041914),
    background = RoomColors.Background,
    onBackground = RoomColors.TextPrimary,
    surface = RoomColors.Surface,
    onSurface = RoomColors.TextPrimary,
    surfaceVariant = RoomColors.SurfaceElevated,
    onSurfaceVariant = RoomColors.TextSecondary,
    error = RoomColors.Error,
    onError = Color(0xFF280505),
    outline = RoomColors.SurfaceOutline,
)

private val RoomTypography = Typography(
    displayLarge = TextStyle(
        fontSize = 68.sp,
        lineHeight = 72.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = (-2).sp,
        color = RoomColors.TextPrimary,
    ),
    headlineMedium = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        color = RoomColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        color = RoomColors.TextPrimary,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        color = RoomColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = RoomColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        color = RoomColors.TextSecondary,
    ),
)

@Composable
fun OpenClawRoomTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RoomDarkScheme,
        typography = RoomTypography,
        content = content,
    )
}
