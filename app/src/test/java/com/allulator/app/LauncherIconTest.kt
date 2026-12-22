package com.allulator.app

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import com.allulator.core.AppWindow
import com.allulator.core.SharedDefaults
import com.allulator.ui.Accent
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The icon follows the colour, there is always exactly one, and what is kept to open the app does not depend on it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LauncherIconTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val pm get() = app.packageManager
    private val window = "com.allulator.app.MainActivity"

    /** The aliases as the manifest has them (tools/test_audit.py checks the manifest itself): these tests run without the app's resources. */
    @Before fun install() {
        val phone = shadowOf(pm)
        for (accent in Accent.entries) {
            val name = ComponentName(app.packageName, LauncherIcon.alias(accent))
            phone.addOrUpdateActivity(ActivityInfo().apply {
                packageName = app.packageName; this.name = name.className; targetActivity = window; enabled = accent == Accent.DEFAULT; exported = true
                applicationInfo = app.applicationInfo
            })
            phone.addIntentFilterForActivity(name, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
    }

    private fun icons(): List<String> = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName), 0).map { it.activityInfo.name }
    private fun choose(accent: Accent) { SharedDefaults.prefs(app).edit().putString(SharedDefaults.ACCENT, accent.name).commit() }

    @Test fun oneIconInEveryColour() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).get()
        assertEquals(listOf(LauncherIcon.alias(Accent.BONE)), icons())
        LauncherIcon.follow(activity)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getComponentEnabledSetting(ComponentName(app, LauncherIcon.alias(Accent.BONE))))   // nothing to do, nothing touched
        for (accent in listOf(Accent.ICE, Accent.RED, Accent.BONE, Accent.LIME, Accent.SUNSET, Accent.ORANGE)) {
            choose(accent)
            LauncherIcon.follow(activity)
            assertEquals(listOf(LauncherIcon.alias(accent)), icons())
            assertEquals(window, AppWindow.intent(app)!!.component!!.className)
        }
    }

    @Test fun theNamesOfTheManifest() = assertEquals(
        listOf("Bone", "Orange", "Lime", "Sunset", "Ice", "Red").map { "com.allulator.app.Icon$it" }, Accent.entries.map(LauncherIcon::alias),
    )
}
