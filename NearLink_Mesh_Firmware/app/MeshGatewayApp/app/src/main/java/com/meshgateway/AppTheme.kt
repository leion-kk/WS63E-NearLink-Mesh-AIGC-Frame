package com.meshgateway

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 浅色 UI 语义色（白底 + 柔和点缀） */
object AppColors {
    val Bg = Color(0xFFF5F7FA)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFF0F2F6)
    val Border = Color(0xFFE4E8EF)

    val TextPrimary = Color(0xFF111827)
    val TextSecondary = Color(0xFF6B7280)
    val TextMuted = Color(0xFF9CA3AF)

    val Primary = Color(0xFF2563EB)
    val PrimaryLight = Color(0xFFEFF6FF)

    val Accent = Color(0xFF7C3AED)
    val AccentLight = Color(0xFFF5F3FF)

    val Success = Color(0xFF059669)
    val SuccessLight = Color(0xFFECFDF5)

    val Warning = Color(0xFFD97706)
    val WarningLight = Color(0xFFFFF7ED)

    val Error = Color(0xFFDC2626)
    val ErrorLight = Color(0xFFFEF2F2)

    val Panel4in = Color(0xFFCA8A04)
    val Panel4inLight = Color(0xFFFEFCE8)

    val Panel7in3 = Color(0xFF0284C7)
    val Panel7in3Light = Color(0xFFF0F9FF)

    val LogSend = Color(0xFF2563EB)
    val LogRecv = Color(0xFF059669)
    val LogDefault = Color(0xFF94A3B8)

    val Connected = Color(0xFF22C55E)
    val Scanning = Color(0xFF3B82F6)
    val Connecting = Color(0xFFF59E0B)
    val Disconnected = Color(0xFFCBD5E1)
}

@Composable
fun MeshTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = AppColors.Primary,
        onPrimary = Color.White,
        primaryContainer = AppColors.PrimaryLight,
        onPrimaryContainer = AppColors.Primary,
        secondary = AppColors.Panel4in,
        onSecondary = Color.White,
        secondaryContainer = AppColors.Panel4inLight,
        onSecondaryContainer = AppColors.Panel4in,
        tertiary = AppColors.Accent,
        onTertiary = Color.White,
        tertiaryContainer = AppColors.AccentLight,
        onTertiaryContainer = AppColors.Accent,
        background = AppColors.Bg,
        onBackground = AppColors.TextPrimary,
        surface = AppColors.Surface,
        onSurface = AppColors.TextPrimary,
        surfaceVariant = AppColors.SurfaceMuted,
        onSurfaceVariant = AppColors.TextSecondary,
        outline = AppColors.Border,
        error = AppColors.Error,
        onError = Color.White,
    )
    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
