package com.winlator.cmod

import android.app.Activity
import android.content.Intent
import com.allulator.core.Launch
import com.winlator.cmod.core.ContainerSessionGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File

class WineLaunchTest : WineTest() {
    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).get() }
    private fun started(): Intent? = shadowOf(activity).nextStartedActivity
    private fun blocked(l: Launch) = l as? Launch.Blocked ?: throw AssertionError("not blocked: $l")

    @Test fun aGoodGameStarts() {
        val game = add(exe(File(storage, "A/a.exe")), "A")
        (WineBridge.play(ctx, game) as Launch.Start).run.run(activity)
        val i = started()!!
        assertEquals(XServerDisplayActivity::class.java.name, i.component!!.className)
        assertEquals(1, i.getIntExtra("container_id", 0))
        assertEquals(WineLibrary.open(ctx, game.key)!!.file.path, i.getStringExtra("shortcut_path"))
        assertEquals("A", i.getStringExtra("shortcut_name"))
    }

    @Test fun aRunningGameComesBack() {
        val a = add(exe(File(storage, "A/a.exe")), "A")
        val b = add(exe(File(storage, "B/b.exe")), "B")
        assertFalse(WineBridge.homeShown(activity, Intent()))
        (WineBridge.play(ctx, a) as Launch.Start).run.run(activity)
        started()
        ContainerSessionGate.start(1)
        (WineBridge.play(ctx, a) as Launch.Start).run.run(activity)
        assertNull(started()!!.getStringExtra("shortcut_path"))
        val other = WineBridge.play(ctx, b) as Launch.Ask
        assertTrue(other.question, other.question.startsWith("A is still running"))
        assertFalse(WineBridge.homeShown(activity, null))
        assertTrue(WineBridge.homeShown(activity, Intent(Intent.ACTION_MAIN)))
        assertNotNull(started())
        // its settings and files are left alone meanwhile
        assertNotNull(WineBridge.remove(ctx, a, false))
        assertTrue(runCatching { WineLibrary.edit(ctx, a.key) { putExtra("lc_all", "") } }.isFailure)
        ContainerSessionGate.stop(1)
        assertTrue(WineBridge.play(ctx, b) is Launch.Start)
    }

    @Test fun missingFilesSaySo() {
        val program = exe(File(storage, "A/a.exe"))
        val game = add(program, "A")
        program.writeText("damaged")
        assertNotNull(blocked(WineBridge.play(ctx, game)).fix)
        program.delete()
        val l = blocked(WineBridge.play(ctx, game))
        assertTrue(l.reason, "a.exe" in l.reason)
        assertNotNull(l.fix!!.pick)
        File(game.key).delete()
        assertNull(blocked(WineBridge.play(ctx, game)).fix)
    }

    @Test fun aGameOnADriveThatIsNotSetIsBlocked() {
        val game = add(exe(File(storage, "A/a.exe")), "A")
        val file = File(game.key)
        file.writeText(file.readLines().joinToString("\n") { if (it.startsWith("Exec=")) "Exec=env WINEPREFIX=\"x\" wine \"Q:\\\\A\\\\a.exe\"" else it })
        // without the drive it can't be told where the file is
        assertNotNull(blocked(WineBridge.play(ctx, game)).fix)
    }

    @Test fun aMissingRuntimeCanBeFetched() {
        environment(2, "Old", "proton-9.0-x86_64")
        val game = add(exe(File(storage, "A/a.exe")), "A")
        assertNull(WineLibrary.move(ctx, game.key, 2))
        val l = blocked(WineBridge.play(ctx, game))
        assertTrue(l.reason, "proton-9.0-x86_64" in l.reason)
        assertNotNull(l.fix)
    }

    @Test fun setupComesFirst() {
        val game = add(exe(File(storage, "A/a.exe")), "A")
        File(ctx.filesDir, "imagefs").resolve(com.winlator.cmod.xenvironment.ImageFs.find(ctx).imgVersionFile.relativeTo(File(ctx.filesDir, "imagefs"))).delete()
        assertNotNull(blocked(WineBridge.play(ctx, game)).fix)
    }

    @Test fun notDuringOtherWork() {
        val game = add(exe(File(storage, "A/a.exe")), "A")
        assertTrue(ContainerSessionGate.maintain())
        assertNull(blocked(WineBridge.play(ctx, game)).fix)
        ContainerSessionGate.maintained()
        assertTrue(WineBridge.play(ctx, game) is Launch.Start)
    }
}
