package com.allulator.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessesTest {
    /** The two names of the app (flavors in app/build.gradle.kts) */
    private val names = listOf("com.allulator.app", "com.ludashi.benchmark")

    @Test fun mainProcessRunsWineAndNx() {
        for (pkg in names) assertEquals(setOf(Engine.WINE, Engine.NX), Processes.enginesFor(pkg, pkg))
    }

    @Test fun nxProcessesRunOnlyNx() {
        for (pkg in names) for (p in listOf("pack", "selftest", "readiness", "nx_game", "nx_secondary")) assertEquals(p, setOf(Engine.NX), Processes.enginesFor("$pkg:$p", pkg))
    }

    @Test fun windowsProcessesRunOnlyWine() {
        for (pkg in names) for (p in listOf("win_game", "labs_gpu_test")) assertEquals(p, setOf(Engine.WINE), Processes.enginesFor("$pkg:$p", pkg))
    }

    /** Winlator ends every process with one of these in its name (ProcessHelper) when a game is left. */
    @Test fun noProcessLooksLikeAWindowsProgram() {
        for (pkg in names) for (p in Processes.table.keys) assertTrue(p, "wine" !in "$pkg:$p" && "exe" !in "$pkg:$p")
    }

    @Test fun unknownProcessGetsEverything() {
        for (pkg in names) assertEquals(Engine.entries.toSet(), Processes.enginesFor("$pkg:other", pkg))
    }

    /** Every android:process the engines' manifests declare has a row: a new one must be thought about, not defaulted. */
    @Test fun everyDeclaredProcessIsInTheTable() {
        val root = File("..").canonicalFile
        val manifests = listOf(
            "engines/wine/app/src/main/AndroidManifest.xml",
            "engines/nx/runtime/android/app/src/main/AndroidManifest.xml",
            "engines/nx/runtime/android/app/src/ondevice/AndroidManifest.xml",   // the debug and release manifest of nx: PackService, LayerService
            "engines/mac/android-app/src/main/AndroidManifest.xml",
            "engines/retro/allulator/src/main/AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml",
        ).map { File(root, it) }
        val removed = removedComponents(File(root, "app/src/main/AndroidManifest.xml"))
        val declared = mutableSetOf<String>()
        val windows = mutableSetOf("")
        for (m in manifests) {
            assertTrue("$m", m.isFile)
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(m)
            val all = doc.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val e = all.item(i) as org.w3c.dom.Element
                val proc = e.getAttributeNS(ANDROID, "process")
                val name = e.getAttributeNS(ANDROID, "name")
                if (proc.startsWith(":") && name.substringAfterLast('.') !in removed) {
                    declared += proc.removePrefix(":")
                    if (e.tagName == "activity") windows += proc.removePrefix(":")
                }
            }
        }
        assertTrue(declared.isNotEmpty())
        for (p in declared) assertTrue("process :$p has no row in Processes.table", p in Processes.table)
        // nx's two checks of the phone and its black second screen have a window too, but no game and nothing for a controller to feel
        assertEquals("the processes that show a window", windows - setOf("selftest", "readiness", "nx_secondary"), Processes.windows.keys)
    }

    /** Simple names of the components the app's manifest takes out (tools:node="remove"), e.g. XrActivity's :vr_process */
    private fun removedComponents(app: File): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(app)
        val all = doc.getElementsByTagName("*")
        return (0 until all.length).map { all.item(it) as org.w3c.dom.Element }
            .filter { it.getAttributeNS(TOOLS, "node") == "remove" }
            .map { it.getAttributeNS(ANDROID, "name").substringAfterLast('.') }.toSet()
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val TOOLS = "http://schemas.android.com/tools"
    }
}
