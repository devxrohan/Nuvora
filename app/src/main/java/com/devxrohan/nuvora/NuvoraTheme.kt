package com.devxrohan.nuvora

import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

private val Outfit = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_medium, FontWeight.Medium),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold),
    Font(R.font.outfit_extrabold, FontWeight.ExtraBold),
    Font(R.font.outfit_black, FontWeight.Black),
)

private val dark = darkColorScheme(
    primary = Color(0xFF448AFF), onPrimary = Color.Black,
    background = Color.Black, surface = Color.Black,
    surfaceContainer = Color(0xFF18181F), surfaceContainerHigh = Color(0xFF22222E),
    onBackground = Color(0xFFE5E7EB), onSurface = Color(0xFFE5E7EB),
    onSurfaceVariant = Color(0xFF9CA3AF), outlineVariant = Color(0xFF22222E),
    secondary = Color(0xFF10B981), error = Color(0xFFEF4444),
)
@Composable
internal fun NuvoraTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicDarkColorScheme(context).copy(
            background = Color.Black, surface = Color.Black,
            surfaceContainer = Color(0xFF18181F), surfaceContainerHigh = Color(0xFF22222E),
            onBackground = dark.onBackground, onSurface = dark.onSurface, onSurfaceVariant = dark.onSurfaceVariant,
        )
        else -> dark
    }
    val type = Typography()
    MaterialTheme(
        colorScheme = colors,
        typography = type.copy(
            displayLarge = type.displayLarge.copy(fontFamily = Outfit, fontSize = 32.sp, fontWeight = FontWeight.Bold),
            displayMedium = type.displayMedium.copy(fontFamily = Outfit, fontSize = 28.sp, fontWeight = FontWeight.Bold),
            displaySmall = type.displaySmall.copy(fontFamily = Outfit, fontSize = 24.sp, fontWeight = FontWeight.Bold),
            headlineLarge = type.headlineLarge.copy(fontFamily = Outfit),
            headlineMedium = type.headlineMedium.copy(fontFamily = Outfit, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
            headlineSmall = type.headlineSmall.copy(fontFamily = Outfit),
            titleLarge = type.titleLarge.copy(fontFamily = Outfit, fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = type.titleMedium.copy(fontFamily = Outfit, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
            titleSmall = type.titleSmall.copy(fontFamily = Outfit),
            bodyLarge = type.bodyLarge.copy(fontFamily = Outfit, fontSize = 16.sp),
            bodyMedium = type.bodyMedium.copy(fontFamily = Outfit, fontSize = 14.sp),
            bodySmall = type.bodySmall.copy(fontFamily = Outfit, fontSize = 12.sp),
            labelLarge = type.labelLarge.copy(fontFamily = Outfit, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            labelMedium = type.labelMedium.copy(fontFamily = Outfit),
            labelSmall = type.labelSmall.copy(fontFamily = Outfit),
        ),
        content = content,
    )
}
