package com.K1rAQu.Machlator

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ServiceInfo
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Progress
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

class MacFinderTest : MacTest() {
    private fun find(f: File) = MacBridge.find(ctx, f)
    private fun add(f: Found, p: Progress = Progress.None): AddResult = MacBridge.add(ctx, f, p)

    @Test fun findsAnAppPickedItselfOrFromInside() {
        val app = app(tmp.root, "Moon", title = "Moon Garden")
        for (picked in listOf(app, File(app, "Contents"), File(app, "Contents/Info.plist"), File(app, "Contents/MacOS/Moon"))) {
            val f = find(picked).single()
            assertEquals("$picked", app.absolutePath, f.path)
            assertEquals("Moon Garden", f.title)
            assertEquals(EngineId.MACOS, f.engine)
            assertNull(f.problem)
        }
    }

    @Test fun findsAppsInAFolderTheGameFirst() {
        app(tmp.root, "CrashReporter")
        app(File(tmp.root, "sub"), "Moon")
        val found = find(tmp.root)
        assertEquals(listOf("Moon", "CrashReporter"), found.map { it.title })
        assertTrue(found[0].rank < found[1].rank)
        assertTrue(found[0].note.contains("sub/Moon.app"))
    }

    @Test fun findsNothingInOtherFolders() {
        val photos = tmp.newFolder("Photos")
        File(photos, "a.jpg").writeText("x")
        File(photos, "game.exe").writeText("MZ")
        File(photos, "Empty.app").mkdirs()
        assertEquals(0, find(photos).size)
        assertEquals(0, find(File(photos, "a.jpg")).size)
        assertEquals(0, find(File(photos, "game.exe")).size)
        assertEquals(0, find(File(photos, "gone")).size)
    }

    @Test fun aWindowsProgramInsideAnAppIsNotOurs() {
        val app = app(tmp.root, "Wrapped")
        val exe = File(app, "Contents/SharedSupport/game.exe").apply { parentFile!!.mkdirs(); writeText("MZ") }
        assertEquals(0, find(exe).size)
    }

    @Test fun intelOnlyComesWithAProblemAndIsNotAdded() {
        val f = find(app(tmp.root, "Old", cpu = MachO.CPU_X86_64)).single()
        assertTrue(f.problem!!.contains("Intel"))
        assertNotNull(add(f).error)
        assertEquals(0, MacBridge.games(ctx).size)
    }

    @Test fun titlesFromImageNames() {
        assertEquals("Some Game", MacFinder.title("Some_Game-1.2.3-arm64.dmg"))
        assertEquals("Some Game", MacFinder.title("Some Game macOS.dmg"))
        assertEquals("Portal 2", MacFinder.title("Portal 2.dmg"))
        assertEquals("1.2.3", MacFinder.title("1.2.3.dmg"))
    }

    @Test fun addingKeepsKeysAndNeverReplacesAnotherCopy() {
        val one = add(find(app(File(tmp.root, "a"), "Moon", "com.test.moon")).single()).game!!
        assertEquals(one.key, add(find(File(tmp.root, "a/Moon.app")).single()).game!!.key)
        assertEquals(1, MacBridge.games(ctx).size)
        val two = add(find(app(File(tmp.root, "b"), "Moon", "com.test.moon")).single()).game!!
        assertNotEquals(one.key, two.key)
        assertEquals(setOf(one.key, two.key), MacBridge.games(ctx).map { it.key }.toSet())
    }

    @Test fun aGameThatMovedKeepsItsKey() {
        val old = app(File(tmp.root, "a"), "Moon", "com.test.moon")
        val key = add(find(old).single()).game!!.key
        assertTrue(old.deleteRecursively())
        assertEquals(key, add(find(app(File(tmp.root, "b"), "Moon", "com.test.moon")).single()).game!!.key)
        assertEquals(1, MacBridge.games(ctx).size)
    }

    // ---- disk images ----

    private fun image(name: String, vararg apps: Pair<String, Int>) = dmg(File(tmp.root, name),
        apps.flatMap { (n, cpu) -> appFiles(n, "com.test.$n", cpu).map { (p, d) -> "$n.app/$p" to d } }.toMap() + ("Read me.txt" to "hello".toByteArray()))

    /** The first look may only give the name; once read, the content. */
    private fun read(f: File): List<Found> {
        repeat(40) { if (MacInstall.read(ctx, f, 500) != null) return find(f) }
        error("not read")
    }

    @Test fun readsADiskImage() {
        val f = read(image("Moon_1.2.dmg", "Moon" to MachO.CPU_ARM64)).single()
        assertEquals("Moon", f.title)
        assertNull(f.problem)
        assertEquals(1, find(tmp.root).size)
    }

    @Test fun imagesThatCannotBePlayedSayWhy() {
        assertTrue(read(image("Old.dmg", "Old" to MachO.CPU_X86_64)).single().problem!!.contains("Intel"))
        val broken = File(tmp.root, "Broken.dmg").apply { writeBytes(ByteArray(2000)) }
        assertTrue(find(broken).single().problem!!.contains("not a disk image"))
        assertNotNull(add(Found(EngineId.MACOS, broken.absolutePath, "Broken")).error)
    }

    @Test fun installsFromAnImageAndKeepsIt() {
        val dmg = image("Moon.dmg", "Moon" to MachO.CPU_ARM64)
        val size = dmg.length()
        val steps = ArrayList<String>()
        val r = add(read(dmg).single(), object : Progress { override fun step(text: String, percent: Int) { steps += text } override fun cancelled() = false })
        assertNull(r.error)
        val home = File(DmgInstallUi.builtInInstallDir(), "Moon/game")
        assertEquals(home.absolutePath, r.game!!.source)
        assertTrue(File(home, "Moon.app/Contents/Resources/data.bin").readBytes().contentEquals(ByteArray(20_000) { (it * 7).toByte() }))
        assertEquals(size, dmg.length())
        assertTrue(steps.isNotEmpty())
        assertNull(DmgInstallJob.installer(ctx).pending())
        // Once more: it is there already.
        assertTrue(add(find(dmg).single()).error!!.contains("already"))
        assertEquals(1, MacBridge.games(ctx).size)
    }

    @Test fun oneOfSeveralAppsInAnImage() {
        val dmg = image("Two.dmg", "Moon" to MachO.CPU_ARM64, "Sun" to MachO.CPU_ARM64)
        val found = read(dmg)
        assertEquals(setOf("Moon", "Sun"), found.map { it.title }.toSet())
        assertNotNull(add(Found(EngineId.MACOS, dmg.absolutePath, "Two")).error)
        assertEquals("Sun", add(found.first { it.title == "Sun" }).game!!.title)
        assertFalse(File(DmgInstallUi.builtInInstallDir(), "Moon").exists())
    }

    @Test fun cancelLeavesNothing() {
        val dmg = image("Moon.dmg", "Moon" to MachO.CPU_ARM64)
        read(dmg)
        val r = add(find(dmg).single(), object : Progress { override fun step(text: String, percent: Int) {} override fun cancelled() = true })
        assertNull(r.game)
        assertNull(r.error)
        assertFalse(File(DmgInstallUi.builtInInstallDir(), "Moon").exists())
        assertEquals(0, MacBridge.games(ctx).size)
    }

    // ---- an installation that takes longer than anybody waits ----

    /** [work] while the unpacking stands still at its beginning. */
    private fun whileInstalling(dmg: File, work: (GameRef) -> Unit) {
        val go = CountDownLatch(1)
        val wait = MacInstall.waitMs
        MacInstall.waitMs = 0
        DmgInstallJob.listener = { if (Thread.currentThread().name == "mlr-dmg-install") go.await(20, TimeUnit.SECONDS) }
        try {
            val r = add(read(dmg).single())
            assertNull(r.error)
            work(r.game!!)
        } finally {
            go.countDown()
            val job = MacInstall.job
            job?.done?.await(20, TimeUnit.SECONDS)
            DmgInstallJob.listener = null
            MacInstall.waitMs = wait
        }
    }

    @Test fun aLongInstallationIsShownUntilItIsDone() {
        whileInstalling(image("Moon.dmg", "Moon" to MachO.CPU_ARM64)) { g ->
            assertEquals(GameStatus.BUSY, g.status)
            val shown = MacBridge.games(ctx).single()
            assertEquals(g.key, shown.key)
            assertEquals("Moon", shown.title)
            assertTrue(shown.detail, shown.detail.startsWith("Installing"))
            assertTrue((MacBridge.play(ctx, g) as Launch.Blocked).reason.contains("still being installed"))
            assertTrue(MacBridge.rename(ctx, g, "Sun")!!.contains("still being installed"))
            assertTrue(MacBridge.gameSettings(ctx, g).single().items.single().title.contains("still being installed"))
            assertTrue(add(find(image("Sun.dmg", "Sun" to MachO.CPU_ARM64)).single()).error!!.contains("Another game"))
            // A second start of the app's screens must not touch it.
            MacBridge.started(ctx)
            assertEquals(GameStatus.BUSY, MacBridge.games(ctx).single().status)
            assertEquals(InstallService::class.java.name, shadowOf(ctx as Application).nextStartedService.component!!.className)
        }
        val done = MacBridge.games(ctx).single()
        assertEquals("com.test.Moon", done.key)
        assertEquals(GameStatus.READY, done.status)
        assertNull(MacBridge.ended(ctx))
        // The screen may still show the first key.
        assertTrue(MacBridge.play(ctx, GameRef(EngineId.MACOS, "installing:Moon", "Moon", "", 0L, GameStatus.BUSY)) is Launch.Start)
        assertEquals("Moon is installed", notices().single())
    }

    @Test fun removingItCancels() {
        val dmg = image("Moon.dmg", "Moon" to MachO.CPU_ARM64)
        whileInstalling(dmg) { g ->
            val removed = FutureTask { MacBridge.remove(ctx, g, false) }
            thread { removed.run() }
            while (MacInstall.job?.stopping == false) Thread.sleep(5)
            assertEquals("Stopping", MacBridge.games(ctx).single().detail)
        }
        assertEquals(0, MacBridge.games(ctx).size)
        assertFalse(File(DmgInstallUi.builtInInstallDir(), "Moon").exists())
        assertNull(DmgInstallJob.installer(ctx).pending())
        assertTrue(dmg.isFile)
        assertNull(MacBridge.ended(ctx))
        assertEquals(0, notices().size)
    }

    @Test fun aFailureNobodySawIsToldOnce() {
        val dmg = image("Moon.dmg", "Moon" to MachO.CPU_ARM64)
        whileInstalling(dmg) { assertTrue(dmg.delete()) }
        assertEquals(0, MacBridge.games(ctx).size)
        assertFalse(File(DmgInstallUi.builtInInstallDir(), "Moon").exists())
        assertEquals("Moon could not be installed", notices().single())
        val end = MacBridge.ended(ctx)!!
        assertEquals("Moon could not be installed", end.title)
        assertTrue(end.text.isNotBlank())
        assertNull(end.share)
        assertNull(MacBridge.ended(ctx))
        assertEquals(0, notices().size)
    }

    @Test fun theServiceShowsItAndCancels() {
        whileInstalling(image("Moon.dmg", "Moon" to MachO.CPU_ARM64)) {
            val s = Robolectric.buildService(InstallService::class.java).create().startCommand(0, 1)
            val n = shadowOf(s.get()).lastForegroundNotification
            assertEquals("Installing Moon", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, s.get().foregroundServiceType)
            val cancel = shadowOf(n.actions.single().actionIntent).savedIntent
            assertEquals(InstallService.STOP, cancel.action)
            s.get().onStartCommand(cancel, 0, 2)
            assertTrue(MacInstall.job!!.stopping)
        }
        assertEquals(0, MacBridge.games(ctx).size)
        // Nothing left to do: it ends by itself.
        val s = Robolectric.buildService(InstallService::class.java).create().startCommand(0, 1).get()
        assertTrue(shadowOf(s).isStoppedBySelf)
        val info = ctx.packageManager.getServiceInfo(ComponentName(ctx, InstallService::class.java), 0)
        assertFalse(info.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, info.foregroundServiceType)
        assertEquals(ctx.packageName, info.processName)
    }

    @Test fun whatAKillCutOffIsFinished() {
        val dmg = image("Moon.dmg", "Moon" to MachO.CPU_ARM64)
        val home = File(DmgInstallUi.builtInInstallDir(), "Moon").apply { mkdirs() }
        val plan = DmgInstallJob.installer(ctx).plan(dmg, "Moon.app", home, keepImage = true)
        // The process ends here as soon as something is unpacked.
        assertTrue(runCatching { DmgInstallJob.installer(ctx).run(plan, { done, _ -> check(done == 0L) }) { false } }.isFailure)
        assertNotNull(DmgInstallJob.installer(ctx).pending())
        assertTrue(DmgInstallJob.installer(ctx).readState().watermark != Long.MAX_VALUE)
        assertEquals(0, MacBridge.games(ctx).size)
        MacBridge.started(ctx)
        MacInstall.job?.done?.await(20, TimeUnit.SECONDS)
        assertEquals("Moon", MacBridge.games(ctx).single().title)
        assertNull(DmgInstallJob.installer(ctx).pending())
    }

    private fun notices(): List<String> = shadowOf(ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications.map { it.extras.getString(Notification.EXTRA_TITLE)!! }

    @Test fun aFolderOfThatNameIsNotTouched() {
        val other = File(DmgInstallUi.builtInInstallDir(), "Moon/notes.txt").apply { parentFile!!.mkdirs(); writeText("mine") }
        val r = add(read(image("Moon.dmg", "Moon" to MachO.CPU_ARM64)).single())
        assertEquals("Moon (Mac)", File(r.game!!.source).parentFile!!.name)
        assertEquals("mine", other.readText())
    }
}
