package com.allulator.app

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ComponentEnabledSetting
import com.allulator.ui.Accent

/**
 * The icon on the phone's home screen follows the app's colour. Android has no call to change an icon: each colour is an
 * activity-alias of [MainActivity] with its own icon, and exactly one of them is on.
 */
internal object LauncherIcon {
    /** The manifest's name for it: IconBone, IconOrange... */
    fun alias(accent: Accent): String = "com.allulator.app.Icon" + accent.name.lowercase().replaceFirstChar(Char::uppercase)

    private fun of(ctx: Context, accent: Accent) = ComponentName(ctx.packageName, alias(accent))

    private fun isOn(pm: PackageManager, ctx: Context, accent: Accent): Boolean = when (pm.getComponentEnabledSetting(of(ctx, accent))) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> accent == Accent.DEFAULT   // as the manifest has it
        else -> false
    }

    /**
     * Makes the icon match the colour. Call it from [MainActivity]'s onStop, never while the person is in the app: turning off the alias a
     * task was started with takes the whole task away, and a game that was started from it.
     */
    fun follow(activity: Activity) {
        val wanted = Accent.of(activity)
        val pm = activity.packageManager
        if (Accent.entries.all { isOn(pm, activity, it) == (it == wanted) }) return
        if (somethingIsOpen(activity)) return   // the next time the person leaves
        // in one call, so there is no moment without an icon
        pm.setComponentEnabledSettings(Accent.entries.map {
            val state = if (it == wanted) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            ComponentEnabledSetting(of(activity, it), state, PackageManager.DONT_KILL_APP)
        })
    }

    /** A game, a file picker or a page of the phone's settings is over Allulator, in this process or another one. */
    private fun somethingIsOpen(activity: Activity): Boolean =
        activity.getSystemService(ActivityManager::class.java).appTasks.any { task ->
            val top = runCatching { task.taskInfo?.topActivity }.getOrNull()
            top != null && top.className != MainActivity::class.java.name
        }
}
