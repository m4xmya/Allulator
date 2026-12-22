package com.allulator.core

import android.content.Context
import android.content.Intent

object AppWindow {
    /**
     * Opens Allulator, for an intent that is kept: in a notification, in a shortcut. What the launcher opens is one of six aliases, and it is
     * turned off when the person takes another icon. The window behind it stays.
     */
    @JvmStatic fun intent(ctx: Context): Intent? {
        val pm = ctx.packageManager
        val open = pm.getLaunchIntentForPackage(ctx.packageName) ?: return null
        val window = open.component?.let { pm.getActivityInfo(it, 0).targetActivity } ?: return open
        return open.setClassName(ctx.packageName, window)
    }
}
