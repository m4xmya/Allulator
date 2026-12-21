package com.allulator.shell.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** P22: the design system. Dark first, one accent (the icon's violet), neutral badges, and few sizes. */
enum class ThemeChoice(val label: String) { DARK("Dark"), LIGHT("Light"), SYSTEM("Same as the phone") }

private val Dark = darkColorScheme(
    primary = Color(0xFF9D90FF),
    onPrimary = Color(0xFF17123A),
    primaryContainer = Color(0xFF2C2756),
    onPrimaryContainer = Color(0xFFE2DDFF),
    secondaryContainer = Color(0xFF262A35),
    onSecondaryContainer = Color(0xFFE6E7EE),
    background = Color(0xFF0E0F13),
    onBackground = Color(0xFFF1F2F6),
    surface = Color(0xFF0E0F13),
    onSurface = Color(0xFFF1F2F6),
    surfaceVariant = Color(0xFF1C1F27),
    onSurfaceVariant = Color(0xFFABAFBE),
    surfaceContainerLowest = Color(0xFF0A0B0E),
    surfaceContainerLow = Color(0xFF14161C),
    surfaceContainer = Color(0xFF181A21),
    surfaceContainerHigh = Color(0xFF1E2129),
    surfaceContainerHighest = Color(0xFF262A34),
    outline = Color(0xFF5A6072),
    outlineVariant = Color(0xFF2A2E39),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3B0907),
)

private val Light = lightColorScheme(
    primary = Color(0xFF5746D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4DFFF),
    onPrimaryContainer = Color(0xFF1B1159),
    secondaryContainer = Color(0xFFE7E8EF),
    onSecondaryContainer = Color(0xFF1D2028),
    background = Color(0xFFF6F6FA),
    onBackground = Color(0xFF14161C),
    surface = Color(0xFFF6F6FA),
    onSurface = Color(0xFF14161C),
    surfaceVariant = Color(0xFFE7E8EF),
    onSurfaceVariant = Color(0xFF565B6B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F1F6),
    surfaceContainerHigh = Color(0xFFE9EAF1),
    surfaceContainerHighest = Color(0xFFE1E3EB),
    outline = Color(0xFF7C8192),
    outlineVariant = Color(0xFFD6D8E2),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

private val Type = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.015).em),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.06.em),
)

/** Spaces between things. Nothing uses a size that is not here. */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 40.dp
}

object Radius {
    val badge = RoundedCornerShape(6.dp)
    val cover = RoundedCornerShape(12.dp)
    val card = RoundedCornerShape(18.dp)
    val sheet = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
}

/** How things move: a spring for what follows a finger or the focus, a short fade for what changes in place. */
object Motion {
    fun <T> focus() = spring<T>(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
    fun <T> press() = spring<T>(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)
    fun <T> fade() = tween<T>(durationMillis = 220, easing = FastOutSlowInEasing)
    fun <T> slowFade() = tween<T>(durationMillis = 480, easing = FastOutSlowInEasing)
}

@Composable
fun ThemeChoice.isDark(): Boolean = when (this) {
    ThemeChoice.DARK -> true
    ThemeChoice.LIGHT -> false
    ThemeChoice.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun AllulatorTheme(choice: ThemeChoice = ThemeChoice.DARK, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (choice.isDark()) Dark else Light,
        typography = Type,
        shapes = Shapes(extraSmall = Radius.badge, small = RoundedCornerShape(10.dp), medium = Radius.cover, large = Radius.card),
        content = content,
    )
}
