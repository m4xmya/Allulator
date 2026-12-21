package com.allulator.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessesTest {
    private val pkg = "com.allulator.app"

    @Test fun mainProcessRunsWineAndNx() =
        assertEquals(setOf(Engine.WINE, Engine.NX), Processes.enginesFor(pkg, pkg))

    @Test fun nxProcessesRunOnlyNx() {
        for (p in listOf("pack", "selftest", "readiness", "nx_game", "ps4", "ps4restart")) assertEquals(p, setOf(Engine.NX), Processes.enginesFor("$pkg:$p", pkg))
    }

    @Test fun wineGpuTestRunsOnlyWine() =
        assertEquals(setOf(Engine.WINE), Processes.enginesFor("$pkg:labs_gpu_test", pkg))

    @Test fun unknownProcessGetsEverything() =
        assertEquals(Engine.entries.toSet(), Processes.enginesFor("$pkg:other", pkg))

    /** Every android:process the engines' manifests declare has a row: a new one must be thought about, not defaulted. */
    @Test fun everyDeclaredProcessIsInTheTable() {
        val root = File("..").canonicalFile
        val manifests = listOf(
            "engines/wine/app/src/main/AndroidManifest.xml",
            "engines/nx/runtime/android/app/src/main/AndroidManifest.xml",
            "engines/nx/runtime/android/app/src/ondevice/AndroidManifest.xml",   // the debug and release manifest of nx: PackService, LayerService
            "engines/mac/android-app/src/main/AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml",
        ).map { File(root, it) }
        val removed = removedComponents(File(root, "app/src/main/AndroidManifest.xml"))
        val declared = mutableSetOf<String>()
        // The PS4 build's activities (-Pps4=true) are a fragment prepare_ps4.py puts in nx's manifest, with no root element of its own
        val ps4 = File(root, "engines/nx/runtime/android/app/src/dual/activities.xml").readText()
        declared += Regex("android:process=\":(\\w+)\"").findAll(ps4).map { it.groupValues[1] }
        assertEquals(setOf("ps4", "ps4restart"), declared)
        for (m in manifests) {
            assertTrue("$m", m.isFile)
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(m)
            val all = doc.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val e = all.item(i) as org.w3c.dom.Element
                val proc = e.getAttributeNS(ANDROID, "process")
                val name = e.getAttributeNS(ANDROID, "name")
                if (proc.startsWith(":") && name.substringAfterLast('.') !in removed) declared += proc.removePrefix(":")
            }
        }
        assertTrue(declared.isNotEmpty())
        for (p in declared) assertTrue("process :$p has no row in Processes.table", p in Processes.table)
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
