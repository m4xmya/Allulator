package com.allulator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SaveMatchTest {
    private val roots = listOf("AppData/Roaming", "AppData/Local", "Documents")
    private val now = listOf("AppData/Roaming/EldenRing/765/ER0000.sl2", "AppData/Roaming/EldenRing/GraphicsConfig.xml", "Documents/Moon/Slot1/a.sav", "Documents/Moon/Slot2/a.sav")
    private fun place(vararg picked: String) = SaveMatch.place(picked.toList(), now, roots)

    @Test fun theWholePathSaysItself() =
        assertEquals(mapOf("copy/AppData/Local/X/1.sav" to "AppData/Local/X/1.sav"), place("copy/AppData/Local/X/1.sav", "copy/readme.txt"))

    @Test fun oneFileGoesWhereItsNameIs() = assertEquals(mapOf("ER0000.sl2" to "AppData/Roaming/EldenRing/765/ER0000.sl2"), place("ER0000.sl2"))

    @Test fun theFolderAroundTheSameNames() {
        assertEquals(mapOf("EldenRing/765/ER0000.sl2" to "AppData/Roaming/EldenRing/765/ER0000.sl2", "EldenRing/new.txt" to "AppData/Roaming/EldenRing/new.txt"),
            place("EldenRing/765/ER0000.sl2", "EldenRing/new.txt"))
        // the account of another computer
        assertEquals(mapOf("111/ER0000.sl2" to "AppData/Roaming/EldenRing/765/ER0000.sl2"), place("111/ER0000.sl2"))
    }

    @Test fun whatFitsTwiceIsNotGuessed() {
        assertNull(place("a.sav"))
        assertEquals(mapOf("Slot2/a.sav" to "Documents/Moon/Slot2/a.sav"), place("Slot2/a.sav"))
        assertEquals(mapOf("Moon/Slot3/b.sav" to "Documents/Moon/Slot3/b.sav"), place("Moon/Slot3/b.sav"))
    }

    @Test fun theOnlyFolderWithFilesOfThisKind() {
        assertEquals(mapOf("other.sl2" to "AppData/Roaming/EldenRing/765/other.sl2"), place("other.sl2"))
        assertNull(place("other.dat"))
        assertNull(SaveMatch.place(listOf("a.sav"), emptyList(), roots))
    }

    @Test fun siblingFoldersAreLeftBehind() {
        assertEquals(
            mapOf("Backups/EldenRing/765/ER0000.sl2" to "AppData/Roaming/EldenRing/765/ER0000.sl2", "Backups/EldenRing/new.txt" to "AppData/Roaming/EldenRing/new.txt"),
            place("Backups/EldenRing/765/ER0000.sl2", "Backups/EldenRing/new.txt", "Backups/OtherGame/1.sav", "Backups/photo.jpg"),
        )
        assertEquals(
            mapOf("Backups/111/ER0000.sl2" to "AppData/Roaming/EldenRing/765/ER0000.sl2", "Backups/111/extra.sl2" to "AppData/Roaming/EldenRing/765/extra.sl2"),
            place("Backups/111/ER0000.sl2", "Backups/111/extra.sl2", "Backups/OtherGame/x.dat"),
        )
        assertEquals(
            mapOf("Backups/Moon/Slot3/b.sav" to "Documents/Moon/Slot3/b.sav"),
            place("Backups/Moon/Slot3/b.sav", "Backups/Other/readme.txt"),
        )
        assertEquals(
            mapOf("Backups/Sub/other.sl2" to "AppData/Roaming/EldenRing/765/other.sl2"),
            place("Backups/Sub/other.sl2", "Backups/photo.jpg"),
        )
    }
}
