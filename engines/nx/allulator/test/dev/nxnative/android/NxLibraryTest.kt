package dev.nxnative.android

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager
import java.io.File

/** Finding, adding, preparing, starting and removing, through the bridge as the app does it. */
class NxLibraryTest : NxTest() {

    // ---- Finding ----

    @Test fun aGameFolderIsFoundWithItsName() {
        val f = find(dump("some_folder", one)).single()
        assertEquals(EngineId.SWITCH2, f.engine)
        assertEquals(title(one), f.title)
        assertNull(f.problem)
        assertEquals(0, f.rank)
    }

    @Test fun aFileInsideAGameFolderMeansThatGame() {
        val d = dump("One", one)
        assertEquals(d.path, find(File(d, "base/exefs/main")).single().path)
        assertEquals(d.path, find(File(d, "base")).single().path)
    }

    @Test fun aFolderOfGamesListsEachOfThem() {
        dump("One", one)
        dump("Two", two, at = File(folder, "More"))
        File(folder, "Photos").mkdirs()
        val f = find(folder)
        assertEquals(setOf(title(one), title(two)), f.map { it.title }.toSet())
        assertTrue(f.all { it.problem == null })
        assertTrue(f.first { it.title == title(one) }.rank < f.first { it.title == title(two) }.rank)
    }

    @Test fun anUnknownVersionIsSaidAndStillOffered() {
        val f = find(dump("One", one, known = false)).single()
        assertNull(f.problem)
        assertTrue(f.note, f.note.startsWith("Untested version"))
    }

    @Test fun anUnknownGameHasItsOwnNameAndTheReason() {
        val d = dump("x", "0400AAAABBBB0000")
        control(d, "A Game of Its Own")
        val f = find(d).single()
        assertEquals("A Game of Its Own", f.title)
        assertEquals("Allulator cannot run this game yet.", f.problem)
        assertTrue(find(dump("y", "0100AAAABBBB0000")).single().problem!!.contains("first Switch"))
    }

    @Test fun anEncryptedFileSaysSo() {
        val f = find(encrypted("Some_Game [0400AAAABBBB0000][v0].nsp")).single()
        assertEquals("Some Game", f.title)
        assertTrue(f.problem!!, f.problem!!.contains("encrypted"))
    }

    @Test fun otherFilesAreNotClaimed() {
        assertTrue(find(File(folder, "setup.exe").apply { writeBytes(ByteArray(500)) }).isEmpty())
        assertTrue(find(File(folder, "random.xci").apply { writeBytes(ByteArray(500)) }).isEmpty())
        assertTrue(find(File(folder, "gone.nsp")).isEmpty())
        assertTrue(find(File(folder, "empty").apply { mkdirs() }).isEmpty())
        val card = File(folder, "card.xci").apply { writeBytes(ByteArray(0x200).also { "HEAD".toByteArray().copyInto(it, 0x100) }) }
        assertTrue(find(card).single().problem!!.startsWith("Cartridge images cannot be read"))
    }

    // ---- Adding and preparing ----

    @Test fun aNewGameIsInTheListAtOnceAndPrepared() {
        val g = add(dump("One", one))
        assertEquals(GameStatus.BUSY, g.status)
        assertEquals(title(one), g.title)
        assertEquals(1, asked().size)
        assertEquals(listOf(g.key), games().map { it.key })
    }

    @Test fun aFinishedPreparationIsTakenOverOnce() {
        val g = add(dump("One", one))
        val job = asked().single()
        preparing(true)
        assertEquals(GameStatus.BUSY, now(g.key).status)
        finish(job)
        assertEquals(GameStatus.READY, now(g.key).status)
        assertEquals(ownPack(one).path, Game.load(ctx).single().packDir)
        assertNull(NxBridge.remove(ctx, now(g.key), false))
        assertTrue("a removed game came back", games().isEmpty())
    }

    @Test fun aSecondGameWaitsForTheFirst() {
        val first = add(dump("One", one))
        val job = asked().single()
        preparing(true)
        val second = add(dump("Two", two))
        assertTrue(asked().isEmpty())
        assertEquals(GameStatus.BUSY, now(second.key).status)
        assertEquals("Waiting to be prepared", now(second.key).detail)
        finish(job)
        assertEquals(GameStatus.READY, now(first.key).status)
        assertEquals(1, asked().size)
        assertEquals(GameStatus.BUSY, now(second.key).status)
        assertTrue(NxPrepare.waiting(ctx).isEmpty())
    }

    @Test fun aPausedPreparationHoldsTheLine() {
        val first = add(dump("One", one))
        val job = asked().single()
        preparing(true)
        val second = add(dump("Two", two))
        stop(job, "paused", "user")
        assertEquals(GameStatus.NEEDS_SETUP, now(first.key).status)
        assertEquals(GameStatus.NEEDS_SETUP, now(second.key).status)
        assertTrue(asked().isEmpty())
        val go = NxBridge.play(ctx, first) as Launch.Blocked
        assertEquals("Go on", go.fix!!.title)
        assertTrue(go.fix!!.go().ok)
        assertEquals(listOf(job), asked())
    }

    @Test fun preparedDataThatFitsIsUsedAsItIs() {
        val d = dump("One", one)
        pack(ownPack(one), d, one, shaders = true)
        val g = add(d)
        assertEquals(GameStatus.READY, g.status)
        assertTrue(asked().isEmpty())
    }

    @Test fun aGameThatIsReadyNeedsNoFreeSpace() {
        space(1 shl 20)
        assertEquals(GameStatus.READY, ready().status)
    }

    @Test fun theKeyStaysWhenThePreparedDataMoves() {
        val g = ready()
        val other = pack(File(storage, "Packs/one"), File(g.key.substringAfter('|')), one, shaders = true)
        NxLibrary.usePack(ctx, File(g.key.substringAfter('|')), other)
        assertEquals(other.path, Game.load(ctx).single().packDir)
        assertEquals(g.key, games().single().key)
    }

    @Test fun addingTwiceKeepsOneEntry() {
        val g = ready()
        assertEquals("Already in your library", find(File(folder, "One")).single().note)
        assertEquals(g.key, add(File(folder, "One")).key)
        assertEquals(1, games().size)
    }

    @Test fun aSecondCopyOfAGameIsRefusedAndTheFirstStays() {
        val g = ready()
        val r = NxBridge.add(ctx, find(dump("Copy", one)).single(), Progress.None)
        assertNull(r.game)
        assertTrue(r.error!!, r.error!!.contains("already in your library"))
        assertEquals(listOf(g.key), games().map { it.key })
    }

    @Test fun aMovedGameTakesTheOldEntrysPlace() {
        ready()
        assertTrue(File(folder, "One").renameTo(File(folder, "Moved")))
        assertEquals(GameStatus.MISSING, games().single().status)
        val g = add(File(folder, "Moved"))
        assertEquals(listOf(g.key), games().map { it.key })
        assertEquals(GameStatus.READY, g.status)
    }

    @Test fun whatCannotBeAddedLeavesNothing() {
        val bad = Found(EngineId.SWITCH2, encrypted("x.nsp").path, "x")
        assertNotNull(NxBridge.add(ctx, bad, Progress.None).error)
        ShadowFiles.allowed = false
        assertEquals(NxLibrary.NO_ACCESS, NxBridge.add(ctx, Found(EngineId.SWITCH2, dump("One", one).path, "x"), Progress.None).error)
        ShadowFiles.allowed = true
        space(1 shl 20)
        val r = NxBridge.add(ctx, find(dump("Two", two)).single(), Progress.None)
        assertTrue(r.error!!, r.error!!.contains("free space"))
        assertFalse(File(folder, "$two-work").exists())
        assertTrue(games().isEmpty())
        assertTrue(asked().isEmpty())
    }

    @Test fun aGamesOwnPictureIsUsed() {
        val d = dump("One", one)
        control(d, "x")
        pack(ownPack(one), d, one, shaders = true)
        add(d)
        // a list waits only a moment for a new picture (NxIcons): on a slow computer it is there on a later look
        val end = System.nanoTime() + 30_000_000_000
        while (games().single().icon == null && System.nanoTime() < end) Thread.sleep(50)
        val icon = games().single().icon
        assertNotNull(icon)
        assertTrue(icon!!.length() > 0)
        assertEquals(icon, games().single().icon)
    }

    // ---- By itself ----

    private fun byItself(on: Boolean) = row<Setting.Toggle>(NxBridge.settings(ctx), "nx.prepare.auto").set.set(on)

    @Test fun shadersAreMadeAgainAfterAnUpdateAndTheGameStaysPlayable() {
        val g = ready()
        games()
        assertTrue(asked().isEmpty())
        outdated(ownPack(one), one)
        games()
        val job = asked().single()
        inPlace(job)
        preparing(true)
        assertEquals(GameStatus.READY, now(g.key).status)
        assertTrue(NxBridge.play(ctx, g) !is Launch.Blocked)
        finish(job)
        assertEquals(GameStatus.READY, now(g.key).status)
        assertNull(Pack.libraryProblem(ownPack(one), one))
        assertTrue(asked().isEmpty())
    }

    @Test fun aFailureIsNotRepeatedWithTheSameVersion() {
        ready()
        outdated(ownPack(one), one)
        games()
        val job = asked().single()
        Job.read(File(job)).run { fail(PrepareText.Failure("It stopped", "why", PrepareText.FIX_RETRY)); save() }
        after(job)
        repeat(3) { games() }
        assertTrue(asked().isEmpty())
        File(job).delete()
        repeat(3) { games() }
        assertTrue(asked().isEmpty())
    }

    @Test fun onlyAGameThatHadAllItsShadersGetsThemAgain() {
        ready(shaders = false)
        games()
        assertTrue(asked().isEmpty())
        assertTrue(NxPrepare.waiting(ctx).isEmpty())
    }

    @Test fun nothingStartsByItselfOnALowBatteryOrBehindOtherApps() {
        ready()
        outdated(ownPack(one), one)
        battery(8)
        games()
        assertTrue(asked().isEmpty())
        battery(80)
        android(playing = false, front = false)
        games()
        assertTrue(asked().isEmpty())
        playing(true)
        games()
        assertTrue(asked().isEmpty())
        playing(false)
        battery(8, plugged = true)
        games()
        assertEquals(1, asked().size)
    }

    @Test fun theSwitchKeepsItOff() {
        ready()
        byItself(false)
        outdated(ownPack(one), one)
        games()
        assertTrue(asked().isEmpty())
        byItself(true)
        games()
        assertEquals(1, asked().size)
    }

    @Test fun aPreparationThatWasCutOffGoesOn() {
        val g = add(dump("One", one))
        val job = asked().single()
        stop(job, "running")
        assertEquals(GameStatus.BUSY, now(g.key).status)
        assertEquals(listOf(job), asked())
        // cut off at the same place again and again: then it is the person's to look at
        for (i in 1..5) {
            stop(job, "running")
            games()
        }
        assertEquals(2, asked().size)
        assertEquals(GameStatus.NEEDS_SETUP, now(g.key).status)
    }

    @Test fun aGameOfAnyPlatformOnTheScreenIsSeen() {
        for (p in listOf(":nx_game", ":win_game", ":mac_game")) {
            process(p, RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
            assertTrue(p, NxLibrary.playing(ctx))
            process(p, RunningAppProcessInfo.IMPORTANCE_CACHED)
            assertFalse(p, NxLibrary.playing(ctx))
        }
        process(":pack", RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
        assertFalse(NxLibrary.playing(ctx))
    }

    @Test fun aPreparationWaitsWhileAGameIsPlayedAndGoesOnAfterItEvenWhenItWasEnded() {
        val g = add(dump("One", one))
        val job = asked().single()
        Job.read(File(job)).run { state("paused", "game", null); save() }
        preparing(true)
        assertTrue(now(g.key).detail, now(g.key).detail.startsWith("Waiting while you play"))
        playing(true)
        stop(job, "paused", "game")
        games()
        assertTrue(asked().isEmpty())
        playing(false)
        games()
        assertEquals(listOf(job), asked())
    }

    @Test fun aPreparationThePersonPausedOrThatFailedDoesNotGoOn() {
        add(dump("One", one))
        val job = asked().single()
        stop(job, "paused", "user")
        games()
        assertTrue(asked().isEmpty())
        Job.read(File(job)).run { fail(PrepareText.Failure("It stopped", "why", PrepareText.FIX_RETRY)); save() }
        games()
        assertTrue(asked().isEmpty())
        stop(job, "paused", "battery")
        byItself(false)
        games()
        assertTrue(asked().isEmpty())
        byItself(true)
        games()
        assertEquals(listOf(job), asked())
    }

    // ---- Names ----

    @Test fun aNewNameStaysThroughReadingAgainAndPreparing() {
        val g = ready()
        assertNull(NxBridge.rename(ctx, g, "  My   Game "))
        assertEquals("My Game", now(g.key).title)
        NxLibrary.forgetAll()
        assertEquals("My Game", now(g.key).title)
        assertEquals("My Game", add(File(folder, "One")).title)
        outdated(ownPack(one), one)
        games()
        val job = asked().single()
        assertEquals("My Game", Job.read(File(job)).name())
        finish(job)
        assertEquals("My Game", now(g.key).title)
        assertNull(NxBridge.rename(ctx, g, ""))
        assertEquals(title(one), now(g.key).title)
    }

    @Test fun aNewNameMovesWithTheGame() {
        val g = ready()
        assertNull(NxBridge.rename(ctx, g, "Mine"))
        val other = pack(File(storage, "Packs/one"), File(folder, "One"), one, shaders = true)
        NxLibrary.usePack(ctx, File(g.key.substringAfter('|')), other)
        assertEquals("Mine", now(g.key).title)
        assertNull(NxBridge.rename(ctx, g, " "))
        assertEquals(title(one), now(g.key).title)
        assertNull(NxBridge.remove(ctx, g, false))
        assertNotNull(NxBridge.rename(ctx, g, "x"))
    }

    // ---- A game that ended ----

    private fun ended(state: String = "running", reason: Int = ApplicationExitInfo.REASON_CRASH_NATIVE, status: Int = 11, start: Long = System.currentTimeMillis() + 60_000, log: String = "") {
        val dir = LogProvider.dir(ctx).apply { mkdirs() }
        if (log.isNotEmpty()) File(dir, "run.log").writeText(log)
        ExitWatch.record(ctx).run {
            parentFile!!.mkdirs()
            writeText("title=$one\nname=x\npid=4711\nstart=$start\nstate=$state\n" + if (log.isEmpty()) "" else "log=run.log\n")
        }
        if (reason != 0) shadowOf(ctx.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder().setPid(4711).setProcessName(ctx.packageName + GameActivity.PROCESS).setReason(reason).setStatus(status)
                .setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND).setTimestamp(start + 1000).build(),
        )
    }

    @Test fun aCrashIsToldOnceWithTheLog() {
        val g = ready()
        assertNull(NxBridge.ended(ctx))
        NxBridge.rename(ctx, g, "Mine")
        ended(log = "one line\n")
        playing(true)
        assertNull("it still runs", NxBridge.ended(ctx))
        playing(false)
        val e = NxBridge.ended(ctx)!!
        assertEquals("Mine stopped", e.title)
        assertTrue(e.text, e.text.startsWith("The game crashed."))
        assertNotNull(e.share)
        assertNull(NxBridge.ended(ctx))
    }

    @Test fun whatThePersonStoppedIsNotTold() {
        ready()
        ended(state = "stopped", reason = ApplicationExitInfo.REASON_USER_REQUESTED)
        assertNull(NxBridge.ended(ctx))
    }

    @Test fun aLackOfMemoryIsSaid() {
        ready()
        ended(reason = ApplicationExitInfo.REASON_LOW_MEMORY, status = 0)
        val e = NxBridge.ended(ctx)!!
        assertTrue(e.text, e.text.contains("ran out of memory"))
        assertNull(e.share)
    }

    @Test fun aRestartOfThePhoneIsSaid() {
        ready()
        ended(reason = 0, start = 1000)
        val e = NxBridge.ended(ctx)!!
        assertTrue(e.text, e.text.startsWith("The phone was switched off or restarted"))
    }

    /** Every verdict there is has words of ours, and none names an engine or is written for programmers */
    @Test fun everyEndHasPlainWords() {
        val kinds = listOf("out_of_memory", "killed", "driver_lost", "hang", "anr", "host_fatal", "java_crash", "crashed", "host_error", "cut_short", "something new")
        val rules = listOf("", "gpu-hang", "fence-stuck", "upload-stuck", "device-lost", "graceful-late", "game-abort", "romfs-missing", "fatal-open", "missing-symbol", "crash-ill", "tls-slot", "guest-block", "save-journal", "crash-bus")
        for (k in kinds) for (r in rules) for (behind in listOf(true, false)) {
            val text = NxEnd.words(ExitWatch.End("", ApplicationExitInfo.REASON_CRASH_NATIVE, 11, "", behind), LogDigest.Verdict().apply { kind = k; rule = r })!!
            assertTrue(text, text.endsWith(".") && !Regex("nxnative|\\b(pack|dump|host|romfs|vulkan|sig[a-z]+)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text))
        }
    }

    // ---- Starting ----

    @Test fun aReadyGameStarts() {
        val g = ready()
        val start = NxBridge.play(ctx, g)
        assertTrue(start.toString(), start is Launch.Start)
    }

    @Test fun shadersMadeWhilePlayingAreExplainedOnce() {
        val g = ready(shaders = false)
        assertEquals(GameStatus.READY, g.status)
        val ask = NxBridge.play(ctx, g) as Launch.Ask
        ask.run.run(Robolectric.buildActivity(Activity::class.java).setup().get())
        assertTrue(NxBridge.play(ctx, g) is Launch.Start)
    }

    @Test fun anUnpreparedGameOffersToPrepareIt() {
        val g = add(dump("One", one))
        val job = asked().single()
        assertNull((NxBridge.play(ctx, g) as Launch.Blocked).fix)   // it is being prepared already
        after(job)
        File(job).delete()
        val b = NxBridge.play(ctx, g) as Launch.Blocked
        assertEquals("Prepare", b.fix!!.title)
        assertTrue(b.fix!!.go().ok)
        assertEquals(1, asked().size)
    }

    @Test fun anUntestedVersionIsAskedAbout() {
        val d = dump("One", one, known = false)
        pack(ownPack(one), d, one, shaders = true)
        NxLibrary.put(ctx, Game(one, title(one), d.path, ownPack(one).path), null)
        val g = games().single()
        assertEquals("Untested version", g.detail)
        assertTrue(NxBridge.play(ctx, g) is Launch.Ask)
    }

    @Test fun changedGameFilesNeedPreparingAgain() {
        val g = ready()
        dump("One", one, known = false)
        NxLibrary.forgetAll()
        assertEquals(GameStatus.NEEDS_SETUP, now(g.key).status)
        assertEquals("Prepare again", (NxBridge.play(ctx, g) as Launch.Blocked).fix!!.title)
    }

    @Test fun aGameWithoutItsFilesOrPermissionDoesNotStart() {
        val g = ready()
        ShadowFiles.allowed = false
        assertEquals(GameStatus.NEEDS_SETUP, now(g.key).status)
        assertTrue(NxBridge.play(ctx, g) is Launch.Ask)
        ShadowFiles.allowed = true
        File(folder, "One").deleteRecursively()
        assertEquals(GameStatus.MISSING, now(g.key).status)
        assertNull((NxBridge.play(ctx, g) as Launch.Blocked).fix)
    }

    @Test fun aGoneSaveFolderIsNeverReplacedSilently() {
        val g = ready()
        Prefs.folder(ctx, "save_$one", File(storage, "MySaves").path)
        NxLibrary.forgetAll()
        assertEquals(GameStatus.NEEDS_SETUP, now(g.key).status)
        val b = NxBridge.play(ctx, g) as Launch.Blocked
        assertTrue(b.fix!!.go().ok)
        assertTrue(NxBridge.play(ctx, g) is Launch.Start)
    }

    @Test fun aGameWithWorkOnItsFilesDoesNotStart() {
        val g = ready()
        assertTrue(NxLibrary.take(one))
        try {
            assertTrue(NxBridge.play(ctx, g) is Launch.Blocked)
            assertNotNull(NxBridge.remove(ctx, g, true))
        } finally {
            NxLibrary.give(one)
        }
        assertTrue(NxBridge.play(ctx, g) is Launch.Start)
    }

    // ---- Removing ----

    @Test fun removingNeverTouchesThePersonsFilesOrSaves() {
        val g = ready()
        val dump = File(folder, "One")
        val save = File(AppStorage.save(ctx, one), "slot0").apply { parentFile!!.mkdirs(); writeText("save") }
        val beside = File(folder, "holiday.jpg").apply { writeText("mine") }
        val text = NxBridge.removableFiles(ctx, g)!!
        assertTrue(text, text.contains("Its prepared data") && text.endsWith("The game's own files and your saves stay."))
        assertNull(NxBridge.remove(ctx, g, true))
        assertFalse(ownPack(one).exists())
        assertTrue(File(dump, "base/exefs/main").isFile)
        assertTrue(save.isFile && beside.isFile)
        assertTrue(games().isEmpty())
    }

    @Test fun removingFromTheListKeepsEveryFile() {
        val g = ready()
        assertNull(NxBridge.remove(ctx, g, false))
        assertTrue(ownPack(one).isDirectory)
        assertTrue(File(folder, "One").isDirectory)
    }

    @Test fun preparedDataFromElsewhereIsNotAllulatorsToDelete() {
        val d = dump("One", one)
        val own = pack(File(storage, "Packs/one"), d, one, shaders = true)
        NxLibrary.put(ctx, Game(one, title(one), d.path, own.path), null)
        val g = games().single()
        assertNull(NxBridge.removableFiles(ctx, g))
        assertNull(NxBridge.remove(ctx, g, true))
        assertTrue(File(own, "pack.tsv").isFile)
    }

    @Test fun anotherGamesFilesStay() {
        val g = ready()
        ready("Two", two)
        assertNull(NxBridge.remove(ctx, g, true))
        assertTrue(File(ownPack(two), "pack.tsv").isFile)
        assertEquals(1, games().size)
    }

    @Test fun allulatorsOwnCopyGoesWithTheGame() {
        val copy = dump("One", one, at = CopyPlan.games(AppStorage.root(ctx)))
        pack(ownPack(one), copy, one, shaders = true)
        val g = add(copy)
        assertTrue(NxBridge.removableFiles(ctx, g)!!.contains("Allulator's own copy of the game"))
        assertNull(NxBridge.remove(ctx, g, true))
        assertFalse(copy.exists())
        assertTrue(CopyPlan.games(AppStorage.root(ctx)).isDirectory)
    }

    @Test fun aGameThatIsPreparedOrPlayedIsNotRemoved() {
        val g = add(dump("One", one))
        val job = asked().single()
        preparing(true)
        assertTrue(NxBridge.remove(ctx, g, true)!!.contains("being prepared"))
        stop(job, "paused", "user")
        playing(true)
        assertTrue(NxBridge.remove(ctx, g, true)!!.contains("running"))
        playing(false)
        assertTrue(NxBridge.removableFiles(ctx, g)!!.contains("Files left by preparing it"))
        assertNull(NxBridge.remove(ctx, g, true))
        assertFalse(File(folder, "$one-work").exists())
        assertTrue(File(folder, "One/base/exefs/main").isFile)
    }

    @Test fun aGameThatIsGoneAnswersCalmly() {
        val g = ready()
        assertNull(NxBridge.remove(ctx, g, false))
        assertNull(NxBridge.remove(ctx, g, true))
        assertNull(NxBridge.removableFiles(ctx, g))
        assertTrue(NxBridge.play(ctx, g) is Launch.Blocked)
        assertTrue(NxBridge.gameSettings(ctx, g).flatMap { it.items }.none { it is Setting.Task })
    }
}
