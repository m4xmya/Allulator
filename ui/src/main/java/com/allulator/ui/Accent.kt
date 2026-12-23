package com.allulator.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.allulator.core.SharedDefaults

/**
 * The colour of Allulator: the icon on the home screen, and the app's own colours with it. The name is what is saved and what the
 * icon's alias in the manifest is called after, so none is ever renamed.
 */
enum class Accent(val label: String, @param:DrawableRes val back: Int, @param:DrawableRes val front: Int, ground: Long, groundEnd: Long, internal val dark: Tone, internal val light: Tone) {
    BONE(
        "Bone", R.drawable.allulator_icon_bone_back, R.drawable.allulator_icon_bone_front, 0xFF24262D, 0xFF0C0D10,
        dark = Tone(0xFFF1EADB, 0xFF1A1A1E, 0xFF3A3730, 0xFFF4EFE2, 0xFFB8AC90, 0xFFFF8A80, 0xFF3B0907),
        light = Tone(0xFF26272E, 0xFFFBF8F1, 0xFFE3DCCB, 0xFF1A1A1E, 0xFFD9C38F, 0xFFB3261E, 0xFFFFFFFF),
    ),
    ORANGE(
        "Orange", R.drawable.allulator_icon_orange_back, R.drawable.allulator_icon_orange_front, 0xFFFF7A2F, 0xFFF4480F,
        dark = Tone(0xFFFF8A47, 0xFF2A0E00, 0xFF4A2410, 0xFFFFDCC7, 0xFFFF6A22, 0xFFFF6B86, 0xFF3A0010),
        light = Tone(0xFFAD3A00, 0xFFFFFFFF, 0xFFFFDCC7, 0xFF3A1200, 0xFFFF7A2F, 0xFFB00032, 0xFFFFFFFF),
    ),
    LIME(
        "Lime", R.drawable.allulator_icon_lime_back, R.drawable.allulator_icon_lime_front, 0xFFD6FA4E, 0xFFB4E51B,
        dark = Tone(0xFFC8F23A, 0xFF1B2400, 0xFF36420C, 0xFFE6FBA0, 0xFFA8D020, 0xFFFF8A80, 0xFF3B0907),
        light = Tone(0xFF4B6400, 0xFFFFFFFF, 0xFFDDF58A, 0xFF161F00, 0xFFB4E51B, 0xFFB3261E, 0xFFFFFFFF),
    ),
    SUNSET(
        "Sunset", R.drawable.allulator_icon_sunset_back, R.drawable.allulator_icon_sunset_front, 0xFF1D1A24, 0xFF0B0A0F,
        dark = Tone(0xFFFF7F96, 0xFF3B0614, 0xFF571A2C, 0xFFFFD9DF, 0xFFF0306E, 0xFFFFB74A, 0xFF3A2200),
        light = Tone(0xFFB3124A, 0xFFFFFFFF, 0xFFFFD9E0, 0xFF3F0016, 0xFFF0306E, 0xFF8A4B00, 0xFFFFFFFF),
    ),
    ICE(
        "Ice", R.drawable.allulator_icon_ice_back, R.drawable.allulator_icon_ice_front, 0xFF10202E, 0xFF060C13,
        dark = Tone(0xFF6CCBFF, 0xFF00263D, 0xFF0E3B59, 0xFFCDEBFF, 0xFF2F8FE0, 0xFFFF8A80, 0xFF3B0907),
        light = Tone(0xFF0059B3, 0xFFFFFFFF, 0xFFCFE6FF, 0xFF001C3A, 0xFF49A4FF, 0xFFB3261E, 0xFFFFFFFF),
    ),
    RED(
        "Red", R.drawable.allulator_icon_red_back, R.drawable.allulator_icon_red_front, 0xFFF7F1E4, 0xFFE9DFCB,
        dark = Tone(0xFFFF7A66, 0xFF3D0600, 0xFF5C1910, 0xFFFFDAD3, 0xFFD8402C, 0xFFFFB74A, 0xFF3A2200),
        light = Tone(0xFFC02A18, 0xFFFFFFFF, 0xFFFFDAD3, 0xFF410001, 0xFFE8B85C, 0xFF8A4B00, 0xFFFFFFFF),
    ),
    ;

    /** The icon's ground, from its upper left corner to its lower right one: the app opens on it. */
    val ground = Color(ground)
    val groundEnd = Color(groundEnd)

    companion object {
        val DEFAULT = BONE

        /** The saved one. Game processes ask here too: the menu over a game has the app's colours. */
        fun of(ctx: Context): Accent = named(SharedDefaults.accent(ctx))

        fun named(name: String?): Accent = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** What differs from one [Accent] to the next. Everything else is the same grey, moved a little towards [tint]. */
internal class Tone(primary: Long, onPrimary: Long, container: Long, onContainer: Long, tint: Long, error: Long, onError: Long) {
    val primary = Color(primary)
    val onPrimary = Color(onPrimary)
    val container = Color(container)
    val onContainer = Color(onContainer)
    val tint = Color(tint)
    val error = Color(error)
    val onError = Color(onError)
}

/** By channel, not Compose's lerp: that one goes through Oklab, and the colours were checked for contrast this way. */
private fun Color.towards(to: Color, by: Float) = Color(red + (to.red - red) * by, green + (to.green - green) * by, blue + (to.blue - blue) * by)

fun Accent.scheme(dark: Boolean): ColorScheme = if (dark) darkScheme(this.dark) else lightScheme(this.light)

private fun darkScheme(t: Tone) = darkColorScheme(
    primary = t.primary,
    onPrimary = t.onPrimary,
    primaryContainer = t.container,
    onPrimaryContainer = t.onContainer,
    secondaryContainer = Color(0xFF262A35).towards(t.tint, 0.14f),
    onSecondaryContainer = Color(0xFFF1F2F6).towards(t.tint, 0.02f),
    background = Color(0xFF0E0F13).towards(t.tint, 0.03f),
    onBackground = Color(0xFFF1F2F6).towards(t.tint, 0.02f),
    surface = Color(0xFF0E0F13).towards(t.tint, 0.03f),
    onSurface = Color(0xFFF1F2F6).towards(t.tint, 0.02f),
    surfaceVariant = Color(0xFF1C1F27).towards(t.tint, 0.06f),
    onSurfaceVariant = Color(0xFFABAFBE).towards(t.tint, 0.1f),
    surfaceContainerLowest = Color(0xFF0A0B0E).towards(t.tint, 0.02f),
    surfaceContainerLow = Color(0xFF14161C).towards(t.tint, 0.05f),
    surfaceContainer = Color(0xFF181A21).towards(t.tint, 0.06f),
    surfaceContainerHigh = Color(0xFF1E2129).towards(t.tint, 0.08f),
    surfaceContainerHighest = Color(0xFF262A34).towards(t.tint, 0.09f),
    outline = Color(0xFF5A6072).towards(t.tint, 0.12f),
    outlineVariant = Color(0xFF2A2E39).towards(t.tint, 0.1f),
    inverseSurface = Color(0xFFF1F2F6).towards(t.tint, 0.02f),
    inverseOnSurface = Color(0xFF0E0F13).towards(t.tint, 0.03f),
    error = t.error,
    onError = t.onError,
)

private fun lightScheme(t: Tone) = lightColorScheme(
    primary = t.primary,
    onPrimary = t.onPrimary,
    primaryContainer = t.container,
    onPrimaryContainer = t.onContainer,
    secondaryContainer = Color(0xFFE7E8EF).towards(t.tint, 0.22f),
    onSecondaryContainer = Color(0xFF14161C),
    background = Color(0xFFF6F6FA).towards(t.tint, 0.07f),
    onBackground = Color(0xFF14161C),
    surface = Color(0xFFF6F6FA).towards(t.tint, 0.07f),
    onSurface = Color(0xFF14161C),
    surfaceVariant = Color(0xFFE7E8EF).towards(t.tint, 0.14f),
    onSurfaceVariant = Color(0xFF565B6B).towards(t.tint, 0.06f),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF).towards(t.tint, 0.03f),
    surfaceContainer = Color(0xFFF0F1F6).towards(t.tint, 0.12f),
    surfaceContainerHigh = Color(0xFFE9EAF1).towards(t.tint, 0.14f),
    surfaceContainerHighest = Color(0xFFE1E3EB).towards(t.tint, 0.16f),
    outline = Color(0xFF7C8192).towards(t.tint, 0.1f),
    outlineVariant = Color(0xFFD6D8E2).towards(t.tint, 0.16f),
    inverseSurface = Color(0xFF14161C),
    inverseOnSurface = Color(0xFFF6F6FA).towards(t.tint, 0.07f),
    error = t.error,
    onError = t.onError,
)
