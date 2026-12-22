package com.allulator.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneSearchTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText("x") }
    private fun names(r: PhoneSearch.Result<File>) = r.hits.map { it.relativeTo(tmp.root).path.replace('\\', '/') }

    @Test fun nearestFirstAndNotInsideAHit() {
        file("Games/A/deep/save.zip"); file("Download/save.zip"); file("Saves/A/save.zip"); file("Saves/A/b/save.zip")
        val r = PhoneSearch.find(listOf(tmp.root)) { f -> f.takeIf { it.name == "save.zip" || it.path.replace('\\', '/').endsWith("Saves/A") } }
        assertEquals(listOf("Download/save.zip", "Saves/A", "Games/A/deep/save.zip"), names(r))
        assertTrue(r.complete)
    }

    @Test fun leavesOutPhotosAndClosedFolders() {
        file("DCIM/a.sav"); file("Android/data/x/a.sav"); file("Android/other/a.sav"); file("Games/Music/a.sav"); file("Games/skip/a.sav")
        val r = PhoneSearch.find(listOf(tmp.root), enter = { it.name != "skip" }) { f -> f.takeIf { it.name == "a.sav" } }
        assertEquals(setOf("Android/other/a.sav", "Games/Music/a.sav"), names(r).toSet())
    }

    @Test fun stopsAtItsLimits() {
        repeat(5) { file("d/$it.sav") }
        assertFalse(PhoneSearch.find(listOf(tmp.root), limit = 3) { f -> f.takeIf { it.isFile } }.complete)
        assertTrue(PhoneSearch.find(listOf(tmp.root), limit = 5) { f -> f.takeIf { it.isFile } }.complete)
        val r = PhoneSearch.find(listOf(tmp.root), timeMs = -1) { f -> f.takeIf { it.isFile } }
        assertTrue(r.hits.isEmpty() && !r.complete)
        assertTrue(PhoneSearch.find(listOf(File(tmp.root, "none"))) { it }.complete)
    }

    @Test fun namesOfOneGame() {
        assertTrue(PhoneSearch.sameGame("castlevania_belmonts_curse", "Castlevania: Belmont's Curse"))
        assertTrue(PhoneSearch.sameGame("Hollow Knight saves", "Hollow Knight"))
        assertTrue(PhoneSearch.sameGame("ABZU", "Abzu"))
        assertFalse(PhoneSearch.sameGame("Inside out", "Inside".take(5)))
        assertFalse(PhoneSearch.sameGame("---", "A"))
        assertFalse(PhoneSearch.sameGame("save", "Abzu"))
    }
}
