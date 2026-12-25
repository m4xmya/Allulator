package com.allulator.shell.update

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import com.allulator.core.Progress
import com.allulator.shell.art.Http
import com.allulator.shell.art.HttpError
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatesTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val source = "https://github.com/someone/Allulator"

    private fun signed(name: String, code: Long, key: String) = PackageInfo().apply {
        packageName = name
        longVersionCode = code
        signingInfo = Shadow.newInstanceOf(SigningInfo::class.java).also { Shadow.extract<ShadowSigningInfo>(it).setSignatures(arrayOf(Signature(key))) }
    }

    /** @return what is wrong with a download that is [name], [code], [key], or null */
    private fun fetch(name: String, code: Long, key: String, sha: String = "", size: Long = 3): String? {
        val pm = shadowOf(app.packageManager)
        pm.installPackage(signed(app.packageName, 5, "aa").apply { applicationInfo = app.applicationInfo })
        val updates = Updates(app, source, { _, _ -> ByteArray(0) }) { file, _, _, _ ->
            file.writeText("apk")
            pm.setPackageArchiveInfo(file.path, signed(name, code, key))
        }
        return try { assertNotNull(updates.fetch(Release("0.3.0", "$source/releases/download/a.apk", size, sha, ""), Progress.None)); null } catch (e: IOException) { e.message }
    }

    @Test fun versionsInOrder() {
        assertTrue(Updates.isNewer("0.10.0", "0.9.2"))
        assertTrue(Updates.isNewer("1.0", "0.9.9"))
        assertTrue(Updates.isNewer("0.3.0", "0.3.0-test1"))
        assertFalse(Updates.isNewer("0.3.0-test1", "0.3.0"))
        assertFalse(Updates.isNewer("0.2.0", "0.2.0"))
        assertFalse(Updates.isNewer("0.2", "0.2.0"))
        assertFalse(Updates.isNewer("words", "0.2.0"))
    }

    @Test fun readsGitHubsAnswer() {
        fun updates(http: Http) = Updates(app, source, http)
        val r = updates { _, _ -> """{"tag_name":"v0.3.0","body":" New ","assets":[{"name":"notes.txt","browser_download_url":"x"},{"name":"A.apk","size":9,"digest":"sha256:ab","browser_download_url":"$source/a"}]}""".toByteArray() }.newer("0.2.0")!!
        assertEquals(listOf("0.3.0", "$source/a", "ab", "New"), listOf(r.version, r.url, r.sha256, r.notes))
        assertNull(updates { _, _ -> throw HttpError(404) }.newer("0.2.0"))
        assertNull(updates { _, _ -> """{"tag_name":"v0.3.0","assets":[]}""".toByteArray() }.newer("0.2.0"))   // a release without the app
        assertThrows(IOException::class.java) { updates { _, _ -> "<html>".toByteArray() }.newer("0.2.0") }
    }

    /** A release holds the app under both of its names. */
    @Test fun eachOfTheTwoAppsTakesItsOwn() {
        val answer = listOf("Allulator-0.7.0.apk", "Allulator-ludashi-0.7.0.apk").let { names -> listOf(names, names.reversed()) }.map { names ->
            """{"tag_name":"v0.7.0","assets":[${names.joinToString { """{"name":"$it","browser_download_url":"$source/$it"}""" }}]}""" }
        fun asked(name: String, text: String) = Updates(object : android.content.ContextWrapper(app) { override fun getPackageName() = name }, source, { _, _ -> text.toByteArray() }).newer("0.6.0")?.url
        for (text in answer) {
            assertEquals("$source/Allulator-0.7.0.apk", asked("com.allulator.app", text))
            assertEquals("$source/Allulator-ludashi-0.7.0.apk", asked("com.ludashi.benchmark", text))
        }
        assertNull("no APK of this name", asked("com.ludashi.benchmark", """{"tag_name":"v0.7.0","assets":[{"name":"Allulator-0.7.0.apk","browser_download_url":"x"}]}"""))
        // up to 0.6.0 the app takes the first .apk that GitHub names, and GitHub sorts by name
        assertTrue(listOf("Allulator-ludashi-0.7.0.apk", "Allulator-0.7.0.apk").sorted().first() == "Allulator-0.7.0.apk")
    }

    @Test fun onlyThisAppNewerAndWithTheSameKey() {
        assertNull(fetch(app.packageName, 6, "aa"))
        assertTrue("another key" in fetch(app.packageName, 6, "bb")!!)
        assertTrue("not newer" in fetch(app.packageName, 5, "aa")!!)
        assertTrue("not Allulator" in fetch("com.other", 6, "aa")!!)
        assertTrue("damaged" in fetch(app.packageName, 6, "aa", size = 4)!!)
        assertTrue("damaged" in fetch(app.packageName, 6, "aa", sha = "00")!!)
    }

    @Test fun onlyFromGitHub() {
        val updates = Updates(app, source, { _, _ -> ByteArray(0) }) { _, _, _, _ -> error("not asked for") }
        assertThrows(IOException::class.java) { updates.fetch(Release("0.3.0", "https://example.com/a.apk", 3, "", ""), Progress.None) }
    }
}
