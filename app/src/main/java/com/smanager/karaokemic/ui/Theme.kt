package com.smanager.karaokemic.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Palette {
    val background = Color(0xFF12131A)
    val card = Color(0xFF1D1F2A)
    val raised = Color(0xFF2B2E3D)
    val text = Color(0xFFF3F1EC)
    val muted = Color(0xFFB4B5C2)
    val amber = Color(0xFFFFB648)
    val onAmber = Color(0xFF2A1A00)
    val live = Color(0xFF3FD69A)
    val onLive = Color(0xFF00281A)
    val warn = Color(0xFF4A2A20)
    val onWarn = Color(0xFFFFD9C7)
    val hot = Color(0xFFFF6B57)
}

@Composable
fun KaraokeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.amber,
            onPrimary = Palette.onAmber,
            secondary = Palette.live,
            onSecondary = Palette.onLive,
            background = Palette.background,
            onBackground = Palette.text,
            surface = Palette.background,
            onSurface = Palette.text,
            onSurfaceVariant = Palette.muted,
            surfaceVariant = Palette.raised,
            surfaceContainerHigh = Palette.card,
            surfaceContainerHighest = Palette.raised,
            outline = Color(0xFF6C6E80),
        ),
        typography = Typography(
            headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
            titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 25.sp),
            bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
            labelLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        ),
        content = content,
    )
}
