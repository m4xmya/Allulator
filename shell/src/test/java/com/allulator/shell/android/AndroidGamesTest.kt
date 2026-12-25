package com.allulator.shell.android

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import com.allulator.core.Launch
import com.allulator.core.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidGamesTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Suppress("DEPRECATION")
    private fun install(name: String, title: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED, flags: Int = 0, window: String = "$name.Main") {
        val info = ApplicationInfo().apply { packageName = name; nonLocalizedLabel = title; this.category = category; this.flags = flags or ApplicationInfo.FLAG_INSTALLED; enabled = true }
        val pm = shadowOf(app.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = name; versionName = "1.4"; applicationInfo = info })
        val start = ComponentName(name, window)
        pm.addActivityIfNotPresent(start)
        pm.addIntentFilterForActivity(start, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun titles() = AndroidGames.games(app).map { it.title }.sorted()
    private fun rows() = (AndroidGames.settings(app).single().items.first() as Setting.Page).sections.read(app).flatMap { it.items }.filterIsInstance<Setting.Toggle>()

    private fun phone() {
        install("com.a.race", "Race", ApplicationInfo.CATEGORY_GAME)
        @Suppress("DEPRECATION") install("com.b.old", "Old Game", flags = ApplicationInfo.FLAG_IS_GAME)
        install("com.c.mail", "Mail", ApplicationInfo.CATEGORY_SOCIAL)
    }

    @Test fun gamesAreThereByThemselves() {
        phone()
        assertEquals(listOf("Old Game", "Race"), titles())
        assertEquals("android:com.a.race", AndroidGames.games(app).first { it.title == "Race" }.uid)
    }

    /** The same app under its other name is no game of the phone. The benchmark that has this name can still be chosen. */
    @Test fun theOtherAllulatorIsNotAGame() {
        phone()
        install("com.ludashi.benchmark", "Allulator", ApplicationInfo.CATEGORY_GAME, window = "com.allulator.app.IconBone")
        assertEquals(listOf("Old Game", "Race"), titles())
        assertTrue(rows().none { it.title == "Allulator" })
    }

    @Test fun theBenchmarkIsAnAppLikeOthers() {
        install("com.ludashi.benchmark", "Master Lu")
        rows().first { it.title == "Master Lu" }.set.set(true)
        assertEquals(listOf("Master Lu"), titles())
    }

    @Test fun thePersonChooses() {
        phone()
        AndroidGames.remove(app, AndroidGames.games(app).first { it.title == "Race" }, false)
        assertEquals(listOf("Old Game"), titles())
        rows().first { it.title == "Mail" }.set.set(true)
        rows().first { it.title == "Race" }.also { assertEquals(false, it.value) }.set.set(true)
        assertEquals(listOf("Mail", "Old Game", "Race"), titles())
        rows().first { it.title == "Mail" }.set.set(false)
        assertEquals(listOf("Old Game", "Race"), titles())
    }

    @Test fun anotherName() {
        phone()
        val race = AndroidGames.games(app).first { it.title == "Race" }
        AndroidGames.rename(app, race, "My race")
        assertTrue("My race" in titles())
        AndroidGames.rename(app, race, "")
        assertTrue("Race" in titles())
    }

    @Test fun startsTheGameAndRemembersWhen() {
        phone()
        val race = AndroidGames.games(app).first { it.title == "Race" }
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).get()
        (AndroidGames.play(app, race) as Launch.Start).run.run(activity)
        assertEquals("com.a.race", shadowOf(activity).nextStartedActivity.component!!.packageName)
        assertTrue(Rest.due)
        assertTrue(AndroidGames.games(app).first { it.title == "Race" }.lastPlayed > 0)
        assertTrue(AndroidGames.play(app, race.copy(key = "com.gone")) is Launch.Blocked)
        Rest.due = false
    }
}
