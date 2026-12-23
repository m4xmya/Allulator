package com.allulator.app

import android.app.Activity
import com.allulator.ui.Accent

/**
 * What Android itself draws from the tap on the icon to the app's first picture. It would put the icon there, and then the opening would
 * bring the logo up a second time. So it is only a colour: the icon's ground, on which the opening (Opening in :shell) goes on. When there
 * is no opening, on the way back from a game, it is the app's own background.
 *
 * Android keeps the choice and reads it at the next start, before anything of the app runs.
 */
internal object StartWindow {
    fun theme(accent: Accent, opens: Boolean, dark: Boolean): Int = when {
        !opens -> if (dark) R.style.Theme_Allulator_Start_Dark else R.style.Theme_Allulator_Start_Light
        else -> when (accent) {
            Accent.BONE -> R.style.Theme_Allulator_Start_Bone
            Accent.ORANGE -> R.style.Theme_Allulator_Start_Orange
            Accent.LIME -> R.style.Theme_Allulator_Start_Lime
            Accent.SUNSET -> R.style.Theme_Allulator_Start_Sunset
            Accent.ICE -> R.style.Theme_Allulator_Start_Ice
            Accent.RED -> R.style.Theme_Allulator_Start_Red
        }
    }

    /** For the next start. @param opens it will be the person who opens the app, not the way back from a game */
    fun follow(activity: Activity, accent: Accent, opens: Boolean, dark: Boolean) {
        runCatching { activity.splashScreen.setSplashScreenTheme(theme(accent, opens, dark)) }
    }

    /** The first picture is there. The opening begins with the same colour: nothing to hide. Anything else fades in. */
    fun leave(activity: Activity, opening: () -> Boolean) = activity.splashScreen.setOnExitAnimationListener { view ->
        if (opening()) view.remove() else view.animate().alpha(0f).setDuration(220).withEndAction(view::remove).start()
    }
}
