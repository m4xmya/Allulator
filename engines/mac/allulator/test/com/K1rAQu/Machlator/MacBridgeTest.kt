package com.K1rAQu.Machlator

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.view.WindowManager
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Setting
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager

class MacBridgeTest : MacTest() {
    private fun game(name: String = "Moon", dir: File = File(tmp.root, name)): GameRef =
        MacBridge.add(ctx, MacBridge.find(ctx, app(dir, name)).single(), com.allulator.core.Progress.None).game!!

    private fun entry(g: GameRef) = GameLibrary.find(ctx, g.key)!!
    private fun prefs(g: GameRef) = MacPrefs.game(ctx, g.key)
    private fun again(g: GameRef) = MacBridge.games(ctx).single { it.key == g.key }

    /** What the start hands to the game's activity. */
    private fun started(launch: Launch): Intent {
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        (launch as Launch.Start).run.run(a)
        return shadowOf(a).nextStartedActivity
    }

    private fun env(i: Intent) = i.getStringArrayExtra(GameActivity.EXTRA_ENV_VARS)!!.toList()

    // ---- library ----

    @Test fun statusSaysWhatIsWrong() {
        val g = game()
        assertEquals(GameStatus.READY, again(g).status)
        File(tmp.root, "Moon").deleteRecursively()
        assertEquals(GameStatus.MISSING, again(g).status)
        assertTrue(again(g).detail.contains("not there"))
        // Without the permission nothing can be seen: that is not the game's fault.
        mayReadFiles(false)
        assertEquals(GameStatus.READY, again(g).status)
    }

    @Test fun removingTheEntryKeepsFilesAndSettings() {
        val g = game()
        prefs(g).edit().putInt(LogStorage.KEY_RENDER_HEIGHT, 720).apply()
        assertNull(MacBridge.remove(ctx, g, false))
        assertEquals(0, MacBridge.games(ctx).size)
        assertTrue(File(tmp.root, "Moon/Moon.app").isDirectory)
        assertEquals(720, prefs(g).getInt(LogStorage.KEY_RENDER_HEIGHT, 0))
    }

    @Test fun filesOutsideTheStorageAreNeverDeleted() {
        // On the test computer nothing lies under /storage: every folder is refused.
        val g = game()
        assertNull(MacBridge.removableFiles(ctx, g))
        assertNotNull(MacBridge.remove(ctx, g, true))
        assertEquals(1, MacBridge.games(ctx).size)
        assertTrue(File(tmp.root, "Moon/Moon.app").isDirectory)
    }

    @Test fun aRunningGameIsNotRemoved() {
        val g = game()
        started(MacBridge.play(ctx, g))
        gameRuns(true)
        assertNotNull(MacBridge.remove(ctx, g, false))
        assertEquals(1, MacBridge.games(ctx).size)
    }

    @Test fun anInstallationCutOffIsTidiedUp() {
        val image = dmg(File(tmp.root, "Moon.dmg"), appFiles("Moon", "com.test.Moon").mapKeys { "Moon.app/${it.key}" })
        val home = File(tmp.root, "Games/Moon").apply { mkdirs() }
        val installer = DmgInstallJob.installer(ctx)
        val plan = installer.plan(image, "Moon.app", home, keepImage = true)
        installer.run(plan, { _, _ -> }) { false }
        // The journal of a run that never got further than its plan.
        val cut = DmgInstallJob.installer(ctx).plan(image, "Moon.app", File(tmp.root, "Games/Moon 2").apply { mkdirs() }, keepImage = true)
        DmgInstallJob.installer(ctx).run(cut, { _, _ -> }) { true }
        assertNotNull(DmgInstallJob.installer(ctx).pending())
        MacBridge.started(ctx)
        assertNull(DmgInstallJob.installer(ctx).pending())
        assertFalse(File(tmp.root, "Games/Moon 2").exists())
        assertTrue(image.isFile)
    }

    @Test fun aNameOfTheirOwnStaysUntilItIsTakenBack() {
        val g = game()
        assertNull(MacBridge.rename(ctx, g, "  My \n Moon "))
        assertEquals("My Moon", again(g).title)
        // The game changed on disk: the library reads it again.
        app(File(tmp.root, "Moon"), "Moon", title = "Moon II")
        File(entry(g).appDir, "Contents/Info.plist").setLastModified(System.currentTimeMillis() + 60_000)
        assertEquals("My Moon", again(g).title)
        assertEquals("Moon II", entry(g).name)
        assertNull(MacBridge.rename(ctx, g, " "))
        assertEquals("Moon II", again(g).title)
        MacBridge.rename(ctx, g, "Mine")
        MacBridge.remove(ctx, g, false)
        assertNotNull(MacBridge.rename(ctx, g, "Mine"))
        assertEquals("Moon", game().title)
    }

    // ---- how a game ended ----

    /** As Android notes it, [after] ms after the last start. */
    private fun ends(g: GameRef, reason: Int, status: Int = 0, after: Long = 60_000, front: Boolean = true, process: String = GameActivity.PROCESS) {
        shadowOf(ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).addApplicationExitInfo(ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
            .setProcessName(ctx.packageName + process).setReason(reason).setStatus(status).setTimestamp(MacPrefs.lastPlayed(ctx, g.key) + after)
            .setImportance(if (front) ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND else ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE).build())
    }

    private var hour = 0

    /** Each start an hour after the one before, so that its end is not taken for the next one's. */
    private fun play(g: GameRef, log: String = "[x] hello"): File =
        File(started(MacBridge.play(ctx, g)).getStringExtra(GameActivity.EXTRA_LOG_PATH)!!).apply {
            writeText(log)
            ctx.getSharedPreferences("machlator_bridge", Context.MODE_PRIVATE).edit().putLong("played." + g.key, System.currentTimeMillis() + 3_600_000L * hour++).commit()
        }

    @Test fun anEndIsToldOnceAndTheLogGoesAlong() {
        val g = game()
        assertNull(MacBridge.ended(ctx))
        val log = play(g)
        assertNull(MacBridge.ended(ctx))  // Android has not noted anything yet
        ends(g, ApplicationExitInfo.REASON_CRASH_NATIVE, 11)
        gameRuns(true)
        assertNull(MacBridge.ended(ctx))
        gameRuns(false)
        MacBridge.rename(ctx, g, "My Moon")
        val end = MacBridge.ended(ctx)!!
        assertEquals("My Moon closed by itself", end.title)
        assertTrue(end.text.contains("GPU driver"))
        assertNull(MacBridge.ended(ctx))
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        end.share!!.run(a)
        @Suppress("DEPRECATION") val send = shadowOf(a).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(LogFileProvider.uriForLogFile(ctx, log), send.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java))
        // The next one, without a log.
        play(g).delete()
        ends(g, ApplicationExitInfo.REASON_LOW_MEMORY)
        MacBridge.ended(ctx)!!.let { assertTrue(it.text.contains("memory")); assertNull(it.share) }
    }

    @Test fun anEndThatWasWantedIsNotTold() {
        val g = game()
        play(g)
        Thread.sleep(5)
        GameClosing.mark(ctx)
        ends(g, ApplicationExitInfo.REASON_CRASH_NATIVE, 11)
        assertNull(MacBridge.ended(ctx))
        play(g, "[x] Game main() returned 0 (trampoline stubs: 3)")
        ends(g, ApplicationExitInfo.REASON_SIGNALED, 9)
        assertNull(MacBridge.ended(ctx))
        play(g)
        ends(g, ApplicationExitInfo.REASON_USER_REQUESTED)
        assertNull(MacBridge.ended(ctx))
        // Another process of the app is not the game.
        play(g)
        ends(g, ApplicationExitInfo.REASON_CRASH, process = ":other")
        assertNull(MacBridge.ended(ctx))
    }

    @Test fun whyAGameEnded() {
        val kill = ApplicationExitInfo.REASON_SIGNALED
        val self = ApplicationExitInfo.REASON_EXIT_SELF
        fun why(reason: Int, status: Int, log: String = "", background: Boolean = false, lived: Long = 60_000) = MacEnd.why(reason, status, background, lived, log)
        assertTrue(why(kill, 9)!!.contains("memory"))
        assertTrue(why(kill, 9, background = true)!!.contains("another app"))
        assertTrue(why(self, 75)!!.contains("graphics chip"))
        assertTrue(why(kill, 9, "GPU device lost: ending the run now")!!.contains("graphics chip"))
        assertNull(why(self, 0))
        assertTrue(why(self, 0, lived = 3_000)!!.contains("right after its start"))
        assertTrue(why(kill, 9, "Guest called exit(3) from 0x1")!!.contains("number 3"))
        assertNull(why(kill, 9, "Game ended: the launcher starts the app it asked for (/x)", lived = 3_000))
        assertNull(why(self, 142))
        assertTrue(why(ApplicationExitInfo.REASON_ANR, 0)!!.contains("did not answer"))
    }

    @Test fun theRuntimeStillWritesWhatIsLookedFor() {
        val runtime = File("../runtime")
        fun has(file: String, vararg texts: String) = File(runtime, file).readText().let { t -> texts.forEach { assertTrue("$file: $it", it in t) } }
        has("game/game_runner.cpp", MacEnd.RETURNED + "%d", MacEnd.HANDED_OVER, MacEnd.TEST_TIMER)
        has("darwin/darwin_crt.cpp", MacEnd.CALLED_EXIT + "%d)")
        has("graphics/metal/metal_runtime_submit_commit.inl", MacEnd.GPU_LOST, "_exit(75)")
    }

    // ---- the buttons without the game ----

    @Test fun theLayoutEditorWritesTheGamesOwnFile() {
        val moon = game("Moon")
        val sun = game("Sun")
        val row = MacBridge.gameSettings(ctx, moon).flatMap { it.items }.first { it.key == "layout_edit" } as Setting.Action
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        row.run.run(a)
        val i = shadowOf(a).nextStartedActivity
        assertEquals(LayoutActivity::class.java.name, i.component!!.className)
        assertFalse(ctx.packageManager.getActivityInfo(i.component!!, 0).exported)
        val editor = Robolectric.buildActivity(LayoutActivity::class.java, i).setup()
        // The game's window goes under the camera: this one too, or a button would land elsewhere.
        val source = File("../android-app/src/main/kotlin/com/K1rAQu/Machlator/GameActivity.kt").readText()
        assertTrue("LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS" in source)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS, editor.get().window.attributes.layoutInDisplayCutoutMode)
        fun first(g: GameRef) = MacBridge.withGame(ctx, g.key) { ControlStore.load(ctx).selected.elements.first { it.kind == ControlElement.Kind.BUTTON } }!!
        val before = first(moon).dx
        editor.get().layouts.selected.elements.first { it.kind == ControlElement.Kind.BUTTON }.dx = before + 7f
        MacBridge.withGame(ctx, sun.key) { }  // the page behind it looks at another game
        @Suppress("DEPRECATION") editor.get().onBackPressed()
        assertTrue(editor.get().isFinishing)
        editor.pause().stop().destroy()
        assertEquals(before + 7f, first(moon).dx, 0.001f)
        assertEquals(before, first(sun).dx, 0.001f)
        // Its own menu is the place while it runs.
        started(MacBridge.play(ctx, moon))
        gameRuns(true)
        row.run.run(a)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    // ---- start ----

    @Test fun startHandsOverWhatTheGameNeeds() {
        val g = game()
        val i = started(MacBridge.play(ctx, g))
        val e = entry(g)
        assertEquals(GameActivity::class.java.name, i.component!!.className)
        assertEquals(e.exePath, i.getStringExtra(GameActivity.EXTRA_EXE_PATH))
        assertEquals(e.appDir, i.getStringExtra(GameActivity.EXTRA_APP_BUNDLE))
        assertEquals(e.dataRoot, i.getStringExtra(GameActivity.EXTRA_GAME_ROOT))
        assertEquals(e.id, i.getStringExtra(GameActivity.EXTRA_GAME_ID))
        assertEquals(GameLibrary.dataDir(ctx, e.id).absolutePath, i.getStringExtra(GameActivity.EXTRA_DATA_DIR))
        assertEquals(0, i.getIntExtra(GameActivity.EXTRA_STEAM_APP_ID, -1))
        assertEquals(1080, i.getIntExtra(GameActivity.EXTRA_RENDER_HEIGHT, 0))
        assertEquals(1920, i.getIntExtra(GameActivity.EXTRA_RENDER_WIDTH, 0))
        assertEquals("", i.getStringExtra(GameActivity.EXTRA_VK_DRIVER_DIR))
        assertFalse(i.getBooleanExtra(GameActivity.EXTRA_PSO_WARMUP_ONLY, true))
        assertTrue(Regex("machlator_\\d{8}_\\d{6}\\.log").matches(File(i.getStringExtra(GameActivity.EXTRA_LOG_PATH)!!).name))
        assertTrue(again(g).lastPlayed > 0)
    }

    @Test fun launchOptionsAndTheOrderOfVariables() {
        val g = game()
        prefs(g).edit().putString(LogStorage.KEY_LAUNCH_OPTIONS, "FOO=1 %command% -windowed \"a b\"").putInt(LogStorage.KEY_TEXTURE_MAX, 512)
            .putString(LogStorage.KEY_JAVA_OPTIONS, "-Xmx2g\n-Dx=1").putString(LogStorage.KEY_ENV_VARS, "FOO=2").apply()
        val i = started(MacBridge.play(ctx, g))
        assertArrayEquals(arrayOf("-windowed", "a b"), i.getStringArrayExtra(GameActivity.EXTRA_PLAYER_ARGS))
        // The testing page is off: its variables don't count.
        assertEquals(listOf("MACHLATOR_TEXTURE_MAX=512", "FOO=1", "_JAVA_OPTIONS=-Xmx2g -Dx=1"), env(i))
        prefs(g).edit().putBoolean(LogStorage.KEY_DEBUG_MODE, true).apply()
        assertEquals("FOO=2", env(started(MacBridge.play(ctx, g))).last())
    }

    @Test fun testingValuesCountOnlyWhenItIsOn() {
        val g = game()
        prefs(g).edit().putInt(LogStorage.KEY_AB_FLAGS, MachlatorJni.EXP_BARRIERS_ALL).putBoolean(LogStorage.KEY_DEBUG_LOG, true)
            .putInt(LogStorage.KEY_ALARM_SEC, 15).putString(LogStorage.KEY_TU_DEBUG, "sysmem").apply()
        started(MacBridge.play(ctx, g)).let {
            assertEquals(0, it.getIntExtra(GameActivity.EXTRA_AB_FLAGS, -1))
            assertEquals(0, it.getIntExtra(GameActivity.EXTRA_ALARM_SEC, -1))
            assertFalse(it.getBooleanExtra(GameActivity.EXTRA_DEBUG_LOG, true))
            assertEquals("", it.getStringExtra(GameActivity.EXTRA_TU_DEBUG))
        }
        prefs(g).edit().putBoolean(LogStorage.KEY_DEBUG_MODE, true).apply()
        started(MacBridge.play(ctx, g)).let {
            assertEquals(MachlatorJni.EXP_BARRIERS_ALL, it.getIntExtra(GameActivity.EXTRA_AB_FLAGS, -1))
            assertEquals(15, it.getIntExtra(GameActivity.EXTRA_ALARM_SEC, -1))
            assertTrue(it.getBooleanExtra(GameActivity.EXTRA_DEBUG_LOG, false))
            assertEquals("sysmem", it.getStringExtra(GameActivity.EXTRA_TU_DEBUG))
        }
    }

    @Test fun whatStopsAStart() {
        val g = game()
        fun reason() = (MacBridge.play(ctx, g) as Launch.Blocked).reason
        mayReadFiles(false)
        assertNotNull((MacBridge.play(ctx, g) as Launch.Blocked).fix)
        mayReadFiles(true)
        File(entry(g).exePath).delete()
        assertTrue(reason().contains("missing"))
        File(tmp.root, "Moon").deleteRecursively()
        assertTrue(reason().contains("add the game again"))
        MacBridge.remove(ctx, g, false)
        assertTrue(reason().contains("not in the library"))
    }

    @Test fun theRunningGameComesBackAndAnotherOneWaits() {
        val moon = game("Moon")
        val sun = game("Sun")
        started(MacBridge.play(ctx, moon))
        gameRuns(true)
        val back = started(MacBridge.play(ctx, moon))
        assertEquals(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT, back.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        assertNull(back.getStringExtra(GameActivity.EXTRA_EXE_PATH))
        assertTrue((MacBridge.play(ctx, sun) as Launch.Blocked).reason.contains("still running"))
    }

    @Test fun severalProgramsAreAskedForUntilOneIsChosen() {
        val g = game()
        val tool = File(entry(g).appDir, "Contents/MacOS/Editor").apply { writeBytes(machO(MachO.CPU_ARM64)); setExecutable(true) }
        val ask = MacBridge.play(ctx, g) as Launch.Choose
        assertEquals(2, ask.options.size)
        val picked = started(Launch.Start(ask.options.first { it.label.startsWith("Editor") }.run))
        assertEquals(tool.absolutePath, picked.getStringExtra(GameActivity.EXTRA_EXE_PATH))
        prefs(g).edit().putString(MacPrefs.LAUNCH_TARGET, tool.absolutePath).apply()
        assertEquals(tool.absolutePath, started(MacBridge.play(ctx, g)).getStringExtra(GameActivity.EXTRA_EXE_PATH))
        tool.delete()
        assertEquals(entry(g).exePath, started(MacBridge.play(ctx, g)).getStringExtra(GameActivity.EXTRA_EXE_PATH))
    }

    @Test fun aProgramTheGameAsksForUsesItsData() {
        val g = game()
        val data = tmp.newFolder("asker")
        val asked = MacLaunch.Asked(File(entry(g).exePath), arrayOf("episode", "2"), data, null)
        val i = started(MacBridge.withGame(ctx, g.key) { MacLaunch.play(ctx, it, asked = asked) }!!)
        assertArrayEquals(arrayOf("episode", "2"), i.getStringArrayExtra(GameActivity.EXTRA_GAME_ARGS))
        assertEquals(data.absolutePath, i.getStringExtra(GameActivity.EXTRA_DATA_DIR))
    }

    @Test fun relaunchGoesThroughOurInvisibleScreen() {
        val g = game()
        val request = File(tmp.root, "logs/${Relaunch.FILE_NAME}").apply { parentFile!!.mkdirs(); writeText(entry(g).exePath + "\n-x") }
        assertTrue(Relaunch.handOver(ctx, request))
        val i = shadowOf(ctx as android.app.Application).nextStartedActivity
        assertEquals(RelaunchActivity::class.java.name, i.component!!.className)
        val info = ctx.packageManager.getActivityInfo(i.component!!, 0)
        assertFalse(info.exported)
    }

    // ---- once ----

    @Test fun oldTestingValuesGoOnce() {
        val g = game()
        prefs(g).edit().clear().putBoolean(LogStorage.KEY_DEBUG_MODE, true).putBoolean(LogStorage.KEY_GPU_BREADCRUMBS, true)
            .putString(LogStorage.KEY_ENV_VARS, "MACHLATOR_DRIVER_HEAP=1\nMINE=1").apply()
        MacPrefs.migrate(ctx, entry(g))
        assertFalse(prefs(g).getBoolean(LogStorage.KEY_DEBUG_MODE, true))
        assertFalse(prefs(g).getBoolean(LogStorage.KEY_GPU_BREADCRUMBS, true))
        assertEquals("MINE=1", prefs(g).getString(LogStorage.KEY_ENV_VARS, ""))
        prefs(g).edit().putBoolean(LogStorage.KEY_DEBUG_MODE, true).apply()
        MacPrefs.migrate(ctx, entry(g))
        assertTrue(prefs(g).getBoolean(LogStorage.KEY_DEBUG_MODE, false))
    }

    @Test fun theAppSpeaksEnglishAndTheChoiceStays() {
        val p = ctx.getSharedPreferences(LogStorage.PREFS_NAME, Context.MODE_PRIVATE)
        p.edit().putString(L10n.KEY_LANGUAGE, "ru").apply()
        L10n.load(ctx)
        MacBridge.started(ctx)
        assertEquals("en", L10n.language)
        assertEquals("ru", p.getString(L10n.KEY_LANGUAGE, null))
    }

    @Test fun theUsualGamesFolderIsOnTheStorage() {
        assertEquals(File(Environment.getExternalStorageDirectory(), "Games"), DmgInstallUi.defaultInstallDir(ctx))
    }
}
