package me.champdev.weblock

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object NexusPalette {
    val VoidBg = Color(0xFF060A14)
    val SurfaceDark = Color(0xFF0D1424)
    val CardDark = Color(0xFF111B30)
    val CardElevated = Color(0xFF172540)
    val OutlineSubtle = Color(0xFF243554)
    val CyberCyan = Color(0xFF38BDF8)
    val ElectricBlue = Color(0xFF2979FF)
    val IndigoGlow = Color(0xFF818CF8)
    val EmeraldOk = Color(0xFF34D399)
    val AmberWarn = Color(0xFFFBBF24)
    val RoseDorama = Color(0xFFF472B6)
    val CoralRed = Color(0xFFEF4444)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
}

val SpaceGroteskFont = FontFamily(
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val JakartaBodyFont = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium)
)

val JetBrainsMonoFont = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium)
)

private val NexusDarkColorScheme = darkColorScheme(
    primary = NexusPalette.CyberCyan,
    onPrimary = Color(0xFF031525),
    primaryContainer = Color(0xFF0E3A5C),
    onPrimaryContainer = Color(0xFFCDEEFF),
    secondary = NexusPalette.IndigoGlow,
    onSecondary = Color(0xFF0E1030),
    secondaryContainer = Color(0xFF262A5C),
    onSecondaryContainer = Color(0xFFE0E7FF),
    tertiary = NexusPalette.EmeraldOk,
    onTertiary = Color(0xFF02261B),
    background = NexusPalette.VoidBg,
    onBackground = NexusPalette.TextPrimary,
    surface = NexusPalette.SurfaceDark,
    onSurface = NexusPalette.TextPrimary,
    surfaceVariant = NexusPalette.CardDark,
    onSurfaceVariant = NexusPalette.TextMuted,
    surfaceContainerLow = NexusPalette.SurfaceDark,
    surfaceContainer = NexusPalette.CardDark,
    surfaceContainerHigh = NexusPalette.CardElevated,
    outline = NexusPalette.OutlineSubtle,
    error = NexusPalette.CoralRed,
    onError = Color.White
)

val NexusTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = SpaceGroteskFont,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGroteskFont,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = JakartaBodyFont,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = JakartaBodyFont,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelMedium = TextStyle(
        fontFamily = JetBrainsMonoFont,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp
    )
)

val NexusShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun NexusTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NexusDarkColorScheme,
        typography = NexusTypography,
        shapes = NexusShapes,
        content = content
    )
}
