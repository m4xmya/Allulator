package dev.nxnative.android

import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Preparing
import com.allulator.core.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The two halves of the button on a game's sheet, and the one game that needs all its shaders before it starts, after an update of Allulator. */
class NxPrepareTest : NxTest() {
    private val elden = "0400F5802371E000"
    private val every get() = Profile.of(elden).shaderTotal
    private val current = BuildConfig.NX_DMSH_VK_CHAIN

    private fun shaders(pack: File, id: String, chain: String = current, entries: Int = 1, inputs: String = Profile.of(id).shaderInputs, abi: String = BuildConfig.NX_DMSH_VK_ABI) =
        library(File(pack, "shaders/v-$chain/dmsh_vk.lib"), id, chain, abi, inputs, entries)

    /** Elden Ring as an earlier version of Allulator prepared it */
    private fun older(entries: Int = every, inputs: String = Profile.of(elden).shaderInputs, abi: String = BuildConfig.NX_DMSH_VK_ABI): GameRef {
        val d = dump("Elden", elden)
        shaders(pack(ownPack(elden), d, elden), elden, OLD, entries, inputs, abi)
        NxLibrary.put(ctx, Game(elden, title(elden), d.path, ownPack(elden).path), null)
        NxLibrary.tried(ctx, elden)
        NxLibrary.forgetAll()
        return games().single()
    }

    /** Its preparation, stopped as 0.6.0 left it: nothing says that the shaders were asked for */
    private fun failed(): File {
        add(dump("Elden", elden))
        val job = asked().single()
        Job.read(File(job)).run { fail(PrepareText.Failure("It stopped", "why", PrepareText.FIX_RETRY)); save() }
        preparing(false)
        after(job)
        return File(job)
    }

    private fun halves(g: GameRef): Preparing = NxBridge.preparing(ctx, g)!!

    // ---- After an update ----

    @Test fun allTheShadersOfAnEarlierVersionAreEnough() {
        assertTrue(every > 20_000)
        val g = older()
        assertEquals(GameStatus.READY, g.status)
        assertTrue(NxBridge.play(ctx, g) is Launch.Start)
        repeat(2) { games() }
        assertTrue("half an hour of the same work was asked for", asked().isEmpty())
        val page = row<Setting.Page>(NxBridge.gameSettings(ctx, g), "nx.shaders.ready")
        assertEquals("All ready", page.value)
        assertTrue(texts(page.sections.read(ctx)).any { "none is missing" in it })
    }

    @Test fun aMissingShaderIsNotEnough() = notEnough(older(entries = every - 1))
    @Test fun shadersMadeFromOtherTablesAreNotEnough() = notEnough(older(inputs = "abcabcabcabc"))
    @Test fun shadersOfAnotherFormatAreNotEnough() = notEnough(older(abi = "0123456789ab"))

    private fun notEnough(g: GameRef) {
        assertTrue(NxBridge.play(ctx, g) is Launch.Blocked)
        assertTrue(Pack.needsLibrary(ownPack(elden), elden))
    }

    @Test fun aFailedPreparationBesideThemDoesNotHoldTheGame() {
        failed()
        val g = older()
        assertEquals(GameStatus.READY, g.status)
        assertTrue(NxBridge.play(ctx, g) is Launch.Start)
    }

    @Test fun whatWasCutOffGoesOnWithTheCodeAlone() {
        val job = failed()
        val g = older()
        Job.read(job).run { pack(ownPack(elden)); save() }
        assertFalse(Job.read(job).codeOnly())
        val go = halves(g).make!!
        assertEquals("Try again", go.title)
        assertTrue(go.go().ok)
        assertTrue(Job.read(job).codeOnly())
    }

    @Test fun shadersThatWereAskedForAreStillMade() {
        val job = failed()
        val g = older()
        Job.read(job).run { pack(ownPack(elden)); shadersWanted(true); save() }
        assertTrue(halves(g).make!!.go().ok)
        assertFalse(Job.read(job).codeOnly())
    }

    // ---- The button ----

    @Test fun theFirstHalfFollowsThePreparation() {
        val g = add(dump("One", one))
        val job = asked().single()
        preparing(true)
        val next = add(dump("Two", two))
        assertEquals("Pause preparing", halves(g).make!!.title)
        assertEquals("Do not prepare it now", halves(next).make!!.title)
        stop(job, "paused", "user")
        assertEquals("Go on preparing", halves(g).make!!.title)
        assertEquals("Prepare now", halves(next).make!!.title)
        Job.read(File(job)).run { fail(PrepareText.Failure("It stopped", "why", PrepareText.FIX_RETRY)); save() }
        assertEquals("Try again", halves(g).make!!.title)
        Job.read(File(job)).run { fail(PrepareText.Failure("It stopped", "why", PrepareText.FIX_NONE)); save() }
        assertNull("nothing helps here, but the folder may", halves(g).make)
        File(job).delete()
        NxLibrary.forgetAll()
        assertEquals("Prepare", halves(g).make!!.title)
        assertNull("nothing is lost by the first time", halves(g).make!!.confirm)
        for (r in listOf(g, next)) assertEquals("Find in a folder", halves(r).find.title)
    }

    @Test fun aReadyGameIsOnlyMadeAgainAfterAYes() {
        val g = ready()
        val again = halves(g).make!!
        assertEquals("Prepare again", again.title)
        assertTrue(again.confirm, again.confirm!!.contains("is ready to play") && again.confirm!!.contains("Saves stay."))
        assertTrue(asked().isEmpty())
        // the question was answered: all of it, although nothing is missing
        assertTrue(again.go().ok)
        val j = Job.read(File(asked().single()))
        assertTrue(j.redoesCode() && j.shaderSteps())
        assertNotEquals("done", j.state())
    }

    /** The row that looks for what does not fit any more is another thing: the shaders fit, so they stay */
    @Test fun checkingAReadyGameLeavesItsShaders() {
        val g = ready()
        val check = all(NxBridge.gameSettings(ctx, g)).values.single { it.title == "Check prepared data" } as Setting.Task
        val r = check.go()
        assertTrue(r.message, r.ok)
        for (job in asked().map { Job.read(File(it)) }) {
            assertFalse(job.shadersWanted())
            assertEquals("done", job.stepState("shaders"))
            // the packer's stand-in in CI works on a pack of its own, and does not note the library that is kept
            if (BuildConfig.NX_PACK_ENGINE == "native") assertFalse(job.shaderSteps())
        }
    }

    @Test fun aGameThatMadeItsShadersWhilePlayingStillDoesAfterwards() {
        val g = ready(shaders = false)
        assertTrue(halves(g).make!!.go().ok)
        val j = Job.read(File(asked().single()))
        assertTrue(j.redoesCode())
        assertFalse(j.shaderSteps())
    }

    // ---- The folder ----

    private fun find(g: GameRef, at: File) = halves(g).find.go(path = at.path)

    /** A game that has only its files */
    private fun unprepared(): GameRef {
        val d = dump("One", one)
        NxLibrary.put(ctx, Game(one, title(one), d.path, ownPack(one).path), null)
        return games().single()
    }

    @Test fun preparedDataIsTakenOutOfAFolder() {
        val g = unprepared()
        assertEquals(GameStatus.NEEDS_SETUP, g.status)
        val from = File(storage, "Old phone")
        shaders(pack(File(from, "Allulator/packs/old"), File(folder, "One"), one), one, OLD)
        shaders(pack(File(from, "Allulator/packs/$one"), File(folder, "One"), one), one)
        pack(File(from, "Allulator/packs/$two"), dump("Two", two), two)
        val r = find(g, from)
        assertTrue(r.message, r.ok)
        assertEquals(GameStatus.READY, now(g.key).status)
        assertTrue("the one of this version is the better one", File(ownPack(one), "shaders/v-$current/dmsh_vk.lib").isFile)
        assertTrue("the person's own files stay", File(from, "Allulator/packs/$one/pack.tsv").isFile)
        assertTrue(asked().isEmpty())
    }

    @Test fun theFolderItselfOrAnExportedFileWillDo() {
        val g = unprepared()
        val data = shaders(pack(File(storage, "Data/mine"), File(folder, "One"), one), one).parentFile!!.parentFile!!.parentFile!!
        zip(File(storage, "Exported/game.zip"), data, "$one/")
        assertTrue(find(g, File(storage, "Exported")).message, find(g, File(storage, "Exported")).ok)
        assertEquals(GameStatus.READY, now(g.key).status)
        ownPack(one).deleteRecursively()
        NxLibrary.forgetAll()
        assertEquals(GameStatus.NEEDS_SETUP, now(g.key).status)
        assertTrue(find(g, data).ok)
        assertEquals(GameStatus.READY, now(g.key).status)
    }

    @Test fun whatDoesNotFitSaysWhyAndChangesNothing() {
        val g = unprepared()
        val none = File(storage, "Photos").apply { mkdirs() }
        assertEquals("There is no prepared data for ${title(one)} in Photos.", find(g, none).message)
        val other = dump("Changed", one, known = false, at = File(storage, "Elsewhere"))
        shaders(pack(File(storage, "Changed data/x"), other, one), one)
        val r = find(g, File(storage, "Changed data"))
        assertFalse(r.ok)
        assertTrue(r.message, "another version of the game" in r.message)
        assertEquals(GameStatus.NEEDS_SETUP, now(g.key).status)
        assertFalse(ownPack(one).exists())
    }

    @Test fun aReadyGameTakesNothingAndItsOwnDataIsNotAFind() {
        val g = ready()
        shaders(pack(File(storage, "Data/x"), File(folder, "One"), one), one)
        assertTrue(find(g, File(storage, "Data")).message.contains("ready already"))
        ownPack(one).deleteRecursively()
        NxLibrary.forgetAll()
        val r = find(now(g.key), folder)
        assertFalse(r.message, r.ok)
        assertTrue(r.message, "no prepared data" in r.message)
    }

    @Test fun foundDataEndsAHalfFinishedPreparation() {
        val g = add(dump("One", one))
        val job = asked().single()
        val from = File(storage, "Data")
        shaders(pack(File(from, "x"), File(folder, "One"), one), one)
        preparing(true)
        assertTrue(find(g, from).message.contains("Pause that first"))
        stop(job, "paused", "user")
        val r = find(g, from)
        assertTrue(r.message, r.ok)
        assertEquals(GameStatus.READY, now(g.key).status)
        assertNull(NxPrepare.unfinished(File(folder, "One"), one))
        assertNotNull(halves(now(g.key)).make!!.confirm)
    }

    @Test fun shadersAloneAreTakenByAGameThatHasItsCode() {
        val g = ready(shaders = false)
        shaders(File(storage, "Shaders"), one)
        val r = find(g, File(storage, "Shaders"))
        assertTrue(r.message, r.ok)
        assertNull(Pack.libraryProblem(ownPack(one), one))
    }

    private fun assertNotEquals(not: String, value: String) = assertTrue(value, value != not)
}
