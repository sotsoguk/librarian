package uk.sotsog.aglibrarian.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import uk.sotsog.aglibrarian.data.AccentColor
import uk.sotsog.aglibrarian.data.ThemeMode

fun AccentColor.swatchColor(): Color = when (this) {
    AccentColor.AMBER -> Color(0xFFD97706)
    AccentColor.INDIGO -> Color(0xFF4F46E5)
    AccentColor.EMERALD -> Color(0xFF059669)
    AccentColor.ROSE -> Color(0xFFE11D48)
    AccentColor.VIOLET -> Color(0xFF7C3AED)
    AccentColor.TEAL -> Color(0xFF0D9488)
    AccentColor.DYNAMIC -> Color(0xFF64748B)
}

@Composable
fun AgLibrarianTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColor: AccentColor = AccentColor.AMBER,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = if (accentColor == AccentColor.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val ctx = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else {
        val seed = accentColor.swatchColor()
        if (darkTheme) {
            darkColorScheme(
                primary = seed.copy(alpha = 0.95f),
                onPrimary = Color.White,
                primaryContainer = seed.copy(alpha = 0.28f),
                onPrimaryContainer = Color(0xFFF8FAFC),
                secondary = seed.copy(alpha = 0.78f),
                secondaryContainer = seed.copy(alpha = 0.22f),
                onSecondaryContainer = Color(0xFFF1F5F9),
                background = Color(0xFF0B101D),
                surface = Color(0xFF111827),
                surfaceContainer = Color(0xFF172033),
                surfaceContainerHigh = Color(0xFF1E293B),
                onBackground = Color(0xFFF1F5F9),
                onSurface = Color(0xFFF1F5F9),
                onSurfaceVariant = Color(0xFF9AA7BD),
                outlineVariant = Color(0xFF334155)
            )
        } else {
            lightColorScheme(
                primary = seed,
                onPrimary = Color.White,
                primaryContainer = seed.copy(alpha = 0.16f),
                onPrimaryContainer = Color(0xFF131824),
                secondary = seed.copy(alpha = 0.8f),
                secondaryContainer = seed.copy(alpha = 0.13f),
                onSecondaryContainer = Color(0xFF131824),
                background = Color(0xFFF1F4FA),
                surface = Color(0xFFF8FAFE),
                surfaceContainer = Color(0xFFFFFFFF),
                surfaceContainerHigh = Color(0xFFFFFFFF),
                onBackground = Color(0xFF131824),
                onSurface = Color(0xFF131824),
                onSurfaceVariant = Color(0xFF556074),
                outlineVariant = Color(0xFFD6DCE8)
            )
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
