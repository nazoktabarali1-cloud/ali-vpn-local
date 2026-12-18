package com.ali.vpn.ui

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat

enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    DARK("dark"),
    LIGHT("light"),
    AMOLED("amoled");

    companion object {
        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DARK
    }
}

enum class AccentPalette(
    val id: String,
    val previewColor: Color,
    val primaryDark: Color,
    val onPrimaryDark: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
    val secondaryDark: Color,
    val primaryLight: Color,
    val onPrimaryLight: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
    val secondaryLight: Color
) {
    EMERALD(
        id = "emerald",
        previewColor = Color(0xFF10B981),
        primaryDark = Color(0xFF34D399),
        onPrimaryDark = Color(0xFF003825),
        primaryContainerDark = Color(0xFF065F46),
        onPrimaryContainerDark = Color(0xFFA7F3D0),
        secondaryDark = Color(0xFF38BDF8),
        primaryLight = Color(0xFF059669),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD1FAE5),
        onPrimaryContainerLight = Color(0xFF064E3B),
        secondaryLight = Color(0xFF0284C7)
    ),
    OCEAN(
        id = "ocean",
        previewColor = Color(0xFF3B82F6),
        primaryDark = Color(0xFF60A5FA),
        onPrimaryDark = Color(0xFF002F65),
        primaryContainerDark = Color(0xFF1D4ED8),
        onPrimaryContainerDark = Color(0xFFDBEAFE),
        secondaryDark = Color(0xFF34D399),
        primaryLight = Color(0xFF2563EB),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFDBEAFE),
        onPrimaryContainerLight = Color(0xFF1E3A8A),
        secondaryLight = Color(0xFF059669)
    ),
    PURPLE(
        id = "purple",
        previewColor = Color(0xFF8B5CF6),
        primaryDark = Color(0xFFA78BFA),
        onPrimaryDark = Color(0xFF2E1065),
        primaryContainerDark = Color(0xFF5B21B6),
        onPrimaryContainerDark = Color(0xFFEDE9FE),
        secondaryDark = Color(0xFFF472B6),
        primaryLight = Color(0xFF7C3AED),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFEDE9FE),
        onPrimaryContainerLight = Color(0xFF4C1D95),
        secondaryLight = Color(0xFFDB2777)
    ),
    AMBER(
        id = "amber",
        previewColor = Color(0xFFF59E0B),
        primaryDark = Color(0xFFFBBF24),
        onPrimaryDark = Color(0xFF451A03),
        primaryContainerDark = Color(0xFF92400E),
        onPrimaryContainerDark = Color(0xFFFEF3C7),
        secondaryDark = Color(0xFF38BDF8),
        primaryLight = Color(0xFFD97706),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFEF3C7),
        onPrimaryContainerLight = Color(0xFF78350F),
        secondaryLight = Color(0xFF0284C7)
    ),
    CRIMSON(
        id = "crimson",
        previewColor = Color(0xFFEF4444),
        primaryDark = Color(0xFFF87171),
        onPrimaryDark = Color(0xFF450A0A),
        primaryContainerDark = Color(0xFF991B1B),
        onPrimaryContainerDark = Color(0xFFFEE2E2),
        secondaryDark = Color(0xFFFBBF24),
        primaryLight = Color(0xFFDC2626),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFEE2E2),
        onPrimaryContainerLight = Color(0xFF7F1D1D),
        secondaryLight = Color(0xFFD97706)
    ),
    CYAN(
        id = "cyan",
        previewColor = Color(0xFF06B6D4),
        primaryDark = Color(0xFF22D3EE),
        onPrimaryDark = Color(0xFF083344),
        primaryContainerDark = Color(0xFF155E75),
        onPrimaryContainerDark = Color(0xFFCFFAFE),
        secondaryDark = Color(0xFF818CF8),
        primaryLight = Color(0xFF0891B2),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFCFFAFE),
        onPrimaryContainerLight = Color(0xFF164E63),
        secondaryLight = Color(0xFF4F46E5)
    );

    companion object {
        fun fromId(id: String?): AccentPalette =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: EMERALD
    }
}

data class UiSettings(
    val language: AppLanguage = AppLanguage.FA,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accent: AccentPalette = AccentPalette.EMERALD
)

object UiPrefs {
    private const val PREF_NAME = "vpn_prefs"
    private const val KEY_LANG = "ui_language"
    private const val KEY_THEME = "ui_theme_mode"
    private const val KEY_ACCENT = "ui_accent_color"

    fun load(ctx: Context): UiSettings {
        val prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return UiSettings(
            language = AppLanguage.fromCode(prefs.getString(KEY_LANG, AppLanguage.FA.code)),
            themeMode = ThemeMode.fromId(prefs.getString(KEY_THEME, ThemeMode.DARK.id)),
            accent = AccentPalette.fromId(prefs.getString(KEY_ACCENT, AccentPalette.EMERALD.id))
        )
    }

    fun save(ctx: Context, settings: UiSettings) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_LANG, settings.language.code)
            .putString(KEY_THEME, settings.themeMode.id)
            .putString(KEY_ACCENT, settings.accent.id)
            .apply()
    }
}

private fun buildColorScheme(
    accent: AccentPalette,
    isDark: Boolean,
    isAmoled: Boolean
): ColorScheme {
    return if (isDark) {
        val bg = if (isAmoled) Color(0xFF000000) else Color(0xFF0B1220)
        val surface = if (isAmoled) Color(0xFF090D16) else Color(0xFF111A2E)
        val surfaceVariant = if (isAmoled) Color(0xFF141B29) else Color(0xFF1B2740)
        val outline = if (isAmoled) Color(0xFF263042) else Color(0xFF2B3B5A)

        darkColorScheme(
            primary = accent.primaryDark,
            onPrimary = accent.onPrimaryDark,
            primaryContainer = accent.primaryContainerDark,
            onPrimaryContainer = accent.onPrimaryContainerDark,
            secondary = accent.secondaryDark,
            onSecondary = Color(0xFF042235),
            background = bg,
            onBackground = Color(0xFFE6EEF8),
            surface = surface,
            onSurface = Color(0xFFE6EEF8),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(0xFF9FB0C8),
            outline = outline,
            outlineVariant = Color(0xFF1F2D45),
            error = Color(0xFFF87171),
            onError = Color(0xFF450A0A)
        )
    } else {
        lightColorScheme(
            primary = accent.primaryLight,
            onPrimary = accent.onPrimaryLight,
            primaryContainer = accent.primaryContainerLight,
            onPrimaryContainer = accent.onPrimaryContainerLight,
            secondary = accent.secondaryLight,
            onSecondary = Color(0xFFFFFFFF),
            background = Color(0xFFF3F6FB),
            onBackground = Color(0xFF0F172A),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF0F172A),
            surfaceVariant = Color(0xFFE8EEF7),
            onSurfaceVariant = Color(0xFF475569),
            outline = Color(0xFFCBD5E1),
            outlineVariant = Color(0xFFE2E8F0),
            error = Color(0xFFDC2626),
            onError = Color(0xFFFFFFFF)
        )
    }
}

@Composable
fun AliVpnTheme(
    settings: UiSettings,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.LIGHT -> false
    }
    val isAmoled = settings.themeMode == ThemeMode.AMOLED
    val colorScheme = buildColorScheme(
        accent = settings.accent,
        isDark = isDark,
        isAmoled = isAmoled
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = colorScheme.background.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = colorScheme.surface.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !isDark
            controller.isAppearanceLightNavigationBars = !isDark
        }
    }

    val layoutDir = if (settings.language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = if (settings.language == AppLanguage.FA) FaStrings else EnStrings

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDir,
        LocalAppLanguage provides settings.language,
        LocalAppStrings provides strings
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography(),
            content = content
        )
    }
}
