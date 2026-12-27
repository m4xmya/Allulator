package com.allulator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SaveMirrorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val inside by lazy { tmp.newFolder("inside") }
    private val outside by lazy { File(tmp.root, "Games/X/saves") }
    private val older by lazy { File(tmp.root, "Games/X/older") }
    private var kept = 0
    private var clock = 1_700_000_000_000L

    private fun write(dir: File, rel: String, text: String) = File(dir, rel).apply { parentFile!!.mkdirs(); writeText(text); clock += 60_000; setLastModified(clock) }
    private fun text(dir: File) = dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path.replace('\\', '/') to it.readText() }
    private fun mirror() = SaveMirror(outside, File(tmp.root, "list")) { older }
    private fun sync(may: Boolean = true) = mirror().sync(text(inside).keys.associateWith { File(inside, it) }, { if (it.startsWith("bad")) null else File(inside, it) }) { kept++; may }

    @Test fun whatWasPlayedGoesToTheFolder() {
        write(inside, "a/1.sav", "one"); write(inside, "a/2.sav", "two")
        assertEquals(2, sync().out)
        assertEquals(text(inside), text(outside))
        assertEquals(0, sync().let { it.out + it.back })
        write(inside, "a/1.sav", "one, later"); File(inside, "a/2.sav").delete()   // the game deleted a place
        assertEquals(1, sync().out)
        assertEquals(mapOf("a/1.sav" to "one, later"), text(outside))
        assertEquals("nothing came back, so nothing had to be kept", 0, kept)
    }

    @Test fun whatIsPutIntoTheFolderIsUsed() {
        write(inside, "a/1.sav", "one"); sync()
        assertFalse(mirror().changedOutside())
        write(outside, "a/1.sav", "from a friend"); write(outside, "b/new.sav", "new"); write(outside, "bad/x", "x")
        assertTrue(mirror().changedOutside())
        assertEquals(2, sync().back)
        assertEquals(mapOf("a/1.sav" to "from a friend", "b/new.sav" to "new"), text(inside))
        assertEquals(1, kept)
        // The folder is emptied: that deletes no save, it comes back
        outside.deleteRecursively()
        assertEquals(2, sync().out)
        assertEquals("from a friend", File(inside, "a/1.sav").readText())
    }

    @Test fun theAppIsInstalledAnew() {
        write(inside, "a/1.sav", "one"); sync()
        inside.deleteRecursively(); File(tmp.root, "list").delete()
        assertEquals(1, sync().back)
        assertEquals("one", File(inside, "a/1.sav").readText())
    }

    @Test fun aLostWindowsDoesNotTakeTheFolderAlong() {
        write(inside, "a/1.sav", "one"); write(inside, "b/2.sav", "two"); sync()
        // one of the places was not found this time
        mirror().sync(mapOf("a/1.sav" to File(inside, "a/1.sav")), { File(inside, it) })
        assertEquals(2, text(outside).size)
        File(inside, "b").deleteRecursively()
        assertEquals(1, sync().back)
        for (f in inside.walkTopDown().filter { it.isFile }.toList()) f.delete()   // the folders are there, nothing else is
        assertEquals(2, sync().back)
        assertEquals(mapOf("a/1.sav" to "one", "b/2.sav" to "two"), text(inside))
    }

    @Test fun changedOnBothSidesTheNewerOneIsTaken() {
        write(inside, "1.sav", "one"); write(inside, "2.sav", "two"); sync()
        write(inside, "1.sav", "played"); write(outside, "1.sav", "brought")
        write(outside, "2.sav", "brought"); write(inside, "2.sav", "played")
        sync()
        assertEquals(mapOf("1.sav" to "brought", "2.sav" to "played"), text(inside))
        assertEquals(text(inside), text(outside))
        assertEquals("the others are kept", mapOf("1.sav" to "played", "2.sav" to "brought"), text(older))
    }

    @Test fun withoutACopyOfNowNothingIsChanged() {
        write(inside, "1.sav", "one"); sync()
        write(outside, "1.sav", "brought")
        assertNotNull(runCatching { sync(may = false) }.exceptionOrNull())
        assertEquals("one", File(inside, "1.sav").readText())
        assertEquals(1, sync().back)
    }
}
