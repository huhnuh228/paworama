package dev.pawllpaper.ui.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = Color(0xFF8C3D63), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9E7), onPrimaryContainer = Color(0xFF3A0923),
    secondary = Color(0xFF735761), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFED9E4), onSecondaryContainer = Color(0xFF2A151D),
    tertiary = Color(0xFF705B3A), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBDDB1), onTertiaryContainer = Color(0xFF281904),
    background = Color(0xFFFFF8FA), onBackground = Color(0xFF211A1D),
    surface = Color(0xFFFFF8FA), onSurface = Color(0xFF211A1D),
    surfaceVariant = Color(0xFFF0DEE4), onSurfaceVariant = Color(0xFF514349),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFF0F5),
    surfaceContainer = Color(0xFFF8E9EF), surfaceContainerHigh = Color(0xFFF2E3E9),
    surfaceContainerHighest = Color(0xFFECDEE3), outline = Color(0xFF827279), outlineVariant = Color(0xFFD4C2C9),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFAFD2), onPrimary = Color(0xFF541D37),
    primaryContainer = Color(0xFF70354E), onPrimaryContainer = Color(0xFFFFD9E7),
    secondary = Color(0xFFE1BDC9), onSecondary = Color(0xFF402A33),
    secondaryContainer = Color(0xFF58404A), onSecondaryContainer = Color(0xFFFED9E4),
    tertiary = Color(0xFFDDC299), onTertiary = Color(0xFF3F2D14),
    tertiaryContainer = Color(0xFF574328), onTertiaryContainer = Color(0xFFFBDDB1),
    background = Color(0xFF171215), onBackground = Color(0xFFECDFE4),
    surface = Color(0xFF171215), onSurface = Color(0xFFECDFE4),
    surfaceVariant = Color(0xFF514349), onSurfaceVariant = Color(0xFFD4C2C9),
    surfaceContainerLowest = Color(0xFF110D10), surfaceContainerLow = Color(0xFF211B1F),
    surfaceContainer = Color(0xFF251F23), surfaceContainerHigh = Color(0xFF30292D),
    surfaceContainerHighest = Color(0xFF3B3438), outline = Color(0xFF9D8C94), outlineVariant = Color(0xFF514349),
)

@Composable
fun PawllpaperTheme(dark: Boolean = isSystemInDarkTheme(), dynamicColor: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, typography = Typography(), shapes = Shapes(
        extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp)), content = content)
}
