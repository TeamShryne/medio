package com.teamshryne.medio.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.teamshryne.medio.core.prefs.AppearanceSettings

object Accents {
    val coral = Color(0xFFFF375F)
    val violet = Color(0xFF8B5CF6)
    val teal = Color(0xFF2DD4BF)
    val amber = Color(0xFFF59E0B)
    val blue = Color(0xFF3B82F6)

    fun byName(name: String): Color = when (name) {
        "violet" -> violet
        "teal" -> teal
        "amber" -> amber
        "blue" -> blue
        else -> coral
    }

    val all = linkedMapOf(
        "coral" to coral, "violet" to violet, "teal" to teal, "amber" to amber, "blue" to blue,
    )
}

@Composable
fun MedioTheme(settings: AppearanceSettings, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (settings.themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val accent = Accents.byName(settings.accent)
    val scheme = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark ->
            dynamicDarkColorScheme(context)
        settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            dynamicLightColorScheme(context)
        dark -> darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = if (settings.amoled) Color.Black else Color(0xFF0B0B0F),
            surface = if (settings.amoled) Color(0xFF000000) else Color(0xFF17171D),
            surfaceVariant = Color(0xFF26262E),
            onBackground = Color(0xFFF5F5F7),
            onSurface = Color(0xFFF5F5F7),
        )
        else -> lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color(0xFFF7F7F9),
            surface = Color.White,
            surfaceVariant = Color(0xFFE8E8EE),
            onBackground = Color(0xFF17171D),
            onSurface = Color(0xFF17171D),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
