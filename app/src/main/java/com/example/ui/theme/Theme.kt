package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

enum class AppThemeMode(val id: String, val label: String, val subtitle: String) {
    CAPTAIN_VOLT("captain_volt", "Captain Volt", "AMOLED Black • Night"),
    DAYLIGHT_RIDER("daylight_rider", "Daylight Rider", "Crisp White • Sunlight"),
    MINIMAL_FINTECH("minimal_fintech", "Minimal Fintech", "Charcoal • Lime");

    companion object {
        fun fromId(id: String?): AppThemeMode {
            return entries.firstOrNull { it.id == id } ?: CAPTAIN_VOLT
        }
    }
}

val LocalAppThemeMode = compositionLocalOf { AppThemeMode.CAPTAIN_VOLT }

val OutfitFontFamily = FontFamily(
    Font(R.font.outfit, FontWeight.Normal),
    Font(R.font.outfit, FontWeight.Medium),
    Font(R.font.outfit, FontWeight.SemiBold),
    Font(R.font.outfit, FontWeight.Bold),
    Font(R.font.outfit, FontWeight.ExtraBold),
    Font(R.font.outfit, FontWeight.Black)
)

val PlusJakartaSansFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans, FontWeight.ExtraBold)
)

private val CaptainVoltColorScheme = darkColorScheme(
    primary = PrimaryEmerald,
    onPrimary = Color.Black,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = OnEmeraldContainer,
    secondary = VoltGold,
    onSecondary = Color.Black,
    secondaryContainer = VoltGoldContainer,
    onSecondaryContainer = OnVoltGoldContainer,
    tertiary = BlueAccent,
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF0C4A6E),
    onTertiaryContainer = Color(0xFFBAE6FD),
    background = DarkBackground,
    onBackground = TextPrimary,
    surface = DarkSurface,
    onSurface = TextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = CardGlassSurface,
    surfaceContainerHigh = DarkElevatedSurface,
    surfaceContainerHighest = DarkSurfaceVariant,
    outline = SurfaceStroke,
    outlineVariant = SurfaceStroke.copy(alpha = 0.5f),
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainer,
    onErrorContainer = OnErrorContainer
)

private val DaylightRiderColorScheme = lightColorScheme(
    primary = DaylightEmerald,
    onPrimary = Color.White,
    primaryContainer = DaylightEmeraldContainer,
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = DaylightCobalt,
    onSecondary = Color.White,
    secondaryContainer = DaylightCobaltContainer,
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF78350F),
    background = DaylightBackground,
    onBackground = LightTextPrimary,
    surface = DaylightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = DaylightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF1F5F9),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = DaylightOutline,
    outlineVariant = DaylightOutline.copy(alpha = 0.65f),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val MinimalFintechColorScheme = darkColorScheme(
    primary = FintechLime,
    onPrimary = Color(0xFF0E0F11),
    primaryContainer = FintechLimeContainer,
    onPrimaryContainer = Color(0xFFD9F99D),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF0E0F11),
    secondaryContainer = Color(0xFF0C2A3E),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFFFACC15),
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF332900),
    onTertiaryContainer = Color(0xFFFEF08A),
    background = FintechBackground,
    onBackground = Color(0xFFF8FAFC),
    surface = FintechSurface,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = FintechSurfaceVariant,
    onSurfaceVariant = Color(0xFF9CA3AF),
    surfaceContainerLowest = FintechBackground,
    surfaceContainerLow = FintechSurface,
    surfaceContainer = FintechSurface,
    surfaceContainerHigh = FintechSurfaceVariant,
    surfaceContainerHighest = Color(0xFF2B2F38),
    outline = FintechOutline,
    outlineVariant = FintechOutline.copy(alpha = 0.45f),
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainer,
    onErrorContainer = OnErrorContainer
)

val CaptainShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val CaptainTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 38.sp,
        lineHeight = 44.sp,
        fontWeight = FontWeight.Black,
        letterSpacing = (-0.9).sp,
        fontFeatureSettings = "tnum"
    ),
    displayMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.7).sp,
        fontFeatureSettings = "tnum"
    ),
    displaySmall = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.4).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.3).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineSmall = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.2).sp,
        fontFeatureSettings = "tnum"
    ),
    titleLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
        fontFeatureSettings = "tnum"
    ),
    titleMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 16.5.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum"
    ),
    titleSmall = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 14.5.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 15.5.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )
)

@Composable
fun CaptainAutoAcceptTheme(
    themeMode: AppThemeMode = AppThemeMode.CAPTAIN_VOLT,
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val currentDensity = LocalDensity.current
    // Keep layout crisp on bike mounts while still honoring mild accessibility scaling
    val balancedDensity = Density(
        density = currentDensity.density,
        fontScale = currentDensity.fontScale.coerceIn(0.95f, 1.15f)
    )
    val colorScheme = when (themeMode) {
        AppThemeMode.CAPTAIN_VOLT -> CaptainVoltColorScheme
        AppThemeMode.DAYLIGHT_RIDER -> DaylightRiderColorScheme
        AppThemeMode.MINIMAL_FINTECH -> MinimalFintechColorScheme
    }

    CompositionLocalProvider(
        LocalDensity provides balancedDensity,
        LocalAppThemeMode provides themeMode
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CaptainTypography,
            shapes = CaptainShapes,
            content = content
        )
    }
}
