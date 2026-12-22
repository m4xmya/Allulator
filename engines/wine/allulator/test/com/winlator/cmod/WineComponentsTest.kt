package com.winlator.cmod

import androidx.preference.PreferenceManager
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import com.winlator.cmod.contents.ContentProfile.ContentType
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WineComponentsTest : WineTest() {
    private fun wcp(version: String, target: String, vararg more: String): File {
        val profile = JSONObject().put("type", "DXVK").put("versionName", version).put("versionCode", 1).put("description", "")
            .put("files", JSONArray().put(JSONObject().put("source", "system32/d3d11.dll").put("target", target)))
        val file = tmp.newFile("$version.wcp")
        TarArchiveOutputStream(XZCompressorOutputStream(file.outputStream())).use { tar ->
            for ((name, text) in listOf("profile.json" to profile.toString(), "system32/" to "", "system32/d3d11.dll" to "x") + more.map { it to "x" }) {
                tar.putArchiveEntry(TarArchiveEntry(name, true).apply { size = text.length.toLong() })
                tar.write(text.toByteArray())
                tar.closeArchiveEntry()
            }
        }
        return file
    }

    private fun parts() = WineComponents.page().sections.read(ctx).flatMap { it.items }
    private fun dxvk() = (parts().first { it.key == "win_components_dxvk" } as Setting.Page).sections.read(ctx)
    private fun run(s: Setting, file: File? = null): TaskResult = (s as Setting.Task).run.run(ctx, TaskInput("", file?.path), Progress.None)
    private fun fromFile(file: File) = run(parts().first { it.key == "win_components_file" }, file)
    private fun installed(v: String) = v in WineComponents.versions(ctx, ContentType.CONTENT_TYPE_DXVK)

    /** The list and the package are files here: nothing is asked from the internet. */
    @Test fun aPartIsDownloadedUsedAndDeleted() {
        val list = tmp.newFile("list.json")
        list.writeText(JSONArray().put(JSONObject().put("type", "DXVK").put("verName", "9.9-test").put("verCode", 1)
            .put("remoteUrl", wcp("9.9-test", "\${system32}/d3d11.dll").toURI().toString())).toString())
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().putString("downloadable_contents_url", list.toURI().toString()).commit()
        assertFalse(installed("9.9-test"))
        val get = dxvk()[1].items.single()
        assertEquals("9.9-test", get.title)
        val r = run(get)
        assertTrue(r.message, r.ok)
        assertTrue(installed("9.9-test"))
        assertTrue(ctx.cacheDir.listFiles().orEmpty().none { it.name.startsWith("wine-part-") })

        val key = add(exe(File(storage, "A/a.exe")), "A").key
        WineLibrary.edit(ctx, key) { putExtra("dxwrapperConfig", "version=9.9-test,framerate=0") }
        fun delete() = run(dxvk()[0].items.first { it.title == "9.9-test" })
        val used = delete()
        assertFalse(used.ok)
        assertTrue(used.message, "A" in used.message)
        WineLibrary.edit(ctx, key) { putExtra("dxwrapperConfig", "version=2.3.1,framerate=0") }
        assertTrue(delete().ok)
        assertFalse(installed("9.9-test"))
    }

    @Test fun filesOfUnknownOriginAreChecked() {
        assertTrue(fromFile(wcp("1-good", "\${system32}/d3d11.dll")).ok)
        assertTrue(installed("1-good"))
        assertFalse(fromFile(wcp("2-foreign", "\${system32}/kernel32.dll")).ok)
        assertFalse(fromFile(wcp("3-outside", "\${bindir}/../../../../shared_prefs/x.xml")).ok)
        assertFalse(installed("2-foreign") || installed("3-outside"))
        // an entry that climbs out of the package is not written
        val outside = File(ctx.filesDir, "outside.txt")
        fromFile(wcp("4-climbs", "\${system32}/d3d11.dll", "../../outside.txt", "../beside.txt"))
        assertFalse(outside.exists() || File(ctx.filesDir, "tmp/beside.txt").exists())
        assertFalse(fromFile(tmp.newFile("junk.wcp").apply { writeText("junk") }).ok)
        val zip = tmp.newFile("other.zip")
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("meta.json")); it.write("{}".toByteArray()) }
        assertFalse(fromFile(zip).ok)
    }
}
