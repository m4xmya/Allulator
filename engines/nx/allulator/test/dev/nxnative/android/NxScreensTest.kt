package dev.nxnative.android

import android.app.Activity
import android.content.Intent
import com.allulator.core.Launch
import com.allulator.core.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** What runs with one of the app's activities in hand. */
class NxScreensTest : NxTest() {
    private fun home(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    @Test fun aStartOpensTheGameScreenWithItsFiles() {
        val g = ready()
        val a = home()
        (NxBridge.play(ctx, g) as Launch.Start).run.run(a)
        val i = shadowOf(a).nextStartedActivity
        assertEquals(GameActivity::class.java.name, i.component!!.className)
        assertEquals(listOf(one, File(folder, "One").path, ownPack(one).path), listOf("title_id", "game", "pack").map { i.getStringExtra(it) })
        assertTrue(games().single().lastPlayed > 0)
    }

    @Test fun missingPermissionOpensAndroidsPageForIt() {
        val g = ready()
        ShadowFiles.allowed = false
        val a = home()
        (NxBridge.play(ctx, g) as Launch.Ask).run.run(a)
        assertEquals("package:" + ctx.packageName, shadowOf(a).nextStartedActivity.dataString)
    }

    @Test fun theUsersReturnToHomeOpensNothingWithoutARunningGame() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        assertFalse(NxBridge.homeShown(home(), launcher))
        assertFalse(NxBridge.homeShown(home(), null))
    }

    @Test fun everyRowThatOpensSomethingDoes() {
        val g = ready()
        File(AppStorage.root(ctx), "logs").run { mkdirs(); File(this, "$one-20260101-000000.log").writeText("log") }
        val actions = rows(NxBridge.gameSettings(ctx, g) + NxBridge.settings(ctx)).filterIsInstance<Setting.Action>()
        assertTrue(actions.map { it.key }.containsAll(listOf("nx.padmap", "nx.padmap.all", "nx.readiness", "nx.selftest", "nx.log")))
        for (r in actions) {
            ShadowDialog.reset()
            val a = home()
            r.run.run(a)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (shadowOf(a).nextStartedActivity == null) assertNotNull(r.key, ShadowDialog.getLatestDialog())
        }
    }
}
