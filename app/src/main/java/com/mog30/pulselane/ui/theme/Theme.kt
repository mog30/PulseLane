package com.mog30.pulselane.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val PulseLaneDarkColorScheme = darkColorScheme(
    primary = Color(0xFF38E8FF),
    onPrimary = Color(0xFF002329),
    primaryContainer = Color(0xFF004F5C),
    onPrimaryContainer = Color(0xFFA6F3FF),
    secondary = Color(0xFFA78BFA),
    onSecondary = Color(0xFF1F1240),
    secondaryContainer = Color(0xFF3A256E),
    onSecondaryContainer = Color(0xFFE9DDFF),
    tertiary = Color(0xFFFF5CA8),
    onTertiary = Color(0xFF3B001D),
    background = Color(0xFF090B14),
    onBackground = Color(0xFFE8ECF8),
    surface = Color(0xFF101526),
    onSurface = Color(0xFFE8ECF8),
    surfaceVariant = Color(0xFF1C233A),
    onSurfaceVariant = Color(0xFFB4BED8),
    outline = Color(0xFF3A4463),
)

@Composable
fun PulseLaneTheme(
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context)
    } else {
        PulseLaneDarkColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
