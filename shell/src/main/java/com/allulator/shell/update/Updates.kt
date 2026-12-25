package com.allulator.shell.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.allulator.core.Progress
import com.allulator.shell.art.Http
import com.allulator.shell.art.HttpError
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONException
import org.json.JSONObject

/** The downloaded app, handed to Android's installer. A class of its own: the engines declare a FileProvider too. */
class UpdateFiles : FileProvider()

/** @param sha256 of the file, as GitHub says it, or empty */
class Release(val version: String, val url: String, val size: Long, val sha256: String, val notes: String)

/** Large files over https, straight to storage. */
fun interface Download { fun to(file: File, url: String, size: Long, progress: Progress) }

object WebDownload : Download {
    override fun to(file: File, url: String, size: Long, progress: Progress) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            if (c.responseCode != 200) throw HttpError(c.responseCode)
            if (c.url.protocol != "https") throw IOException("Not a secure address")
            var done = 0L
            c.inputStream.use { input -> file.outputStream().use { out ->
                val buffer = ByteArray(256 * 1024)
                while (!progress.cancelled()) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    progress.step("${done shr 20} of ${size shr 20} MB", if (size > 0) (done * 100 / size).toInt() else -1)
                }
            } }
        } finally {
            c.disconnect()
        }
    }
}

/**
 * New versions of Allulator, from its own releases on GitHub. Nothing about the person or the phone is sent. A file is only handed to
 * Android's installer when it is this app, newer, and signed with the same key as the one that runs. Blocking.
 */
class Updates(private val app: Context, source: String, private val http: Http, private val download: Download = WebDownload) {
    private val api = source.replace("https://github.com/", "https://api.github.com/repos/") + "/releases/latest"
    private val folder = File(app.cacheDir, "update")

    /** The newest release when it is newer than [installed], or null. */
    fun newer(installed: String): Release? {
        val text = try {
            String(http.get(api, mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "Allulator")))
        } catch (e: HttpError) {
            if (e.code == 404) return null else throw e   // nothing was released yet
        }
        return try { read(JSONObject(text)) } catch (e: JSONException) { throw IOException("The answer could not be read") }?.takeIf { isNewer(it.version, installed) }
    }

    private fun read(release: JSONObject): Release? {
        val assets = release.getJSONArray("assets")
        val ludashi = app.packageName == LUDASHI
        val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").let { n -> n.endsWith(".apk", true) && ("ludashi" in n) == ludashi } } ?: return null
        return Release(
            release.getString("tag_name").removePrefix("v"), apk.getString("browser_download_url"), apk.optLong("size"),
            apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:").orEmpty(), release.optString("body").trim(),
        )
    }

    /** @return the checked file, or null when the person cancelled. Throws [IOException] with what is wrong with it */
    fun fetch(release: Release, progress: Progress): File? {
        if (!release.url.startsWith("https://github.com/")) throw IOException("The update is not where it should be.")
        folder.deleteRecursively()
        folder.mkdirs()
        if (folder.usableSpace < release.size * 2) throw IOException("There is not enough free space. The update needs ${(release.size * 2) shr 20} MB.")
        val file = File(folder, "Allulator-${release.version.filter { it.isLetterOrDigit() || it in ".-" }}.apk")
        try {
            download.to(file, release.url, release.size, progress)
            if (progress.cancelled()) { file.delete(); return null }
            progress.step("Checking the file", -1)
            problem(file, release)?.let { throw IOException(it) }
        } catch (e: IOException) {
            file.delete()
            throw e
        }
        return file
    }

    private fun problem(file: File, release: Release): String? {
        if (release.size > 0 && file.length() != release.size || release.sha256.isNotEmpty() && !hash(file).equals(release.sha256, true)) return "The download is damaged. Try again."
        val pm = app.packageManager
        val new = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return "The download is not an app. Try again."
        val now = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        return when {
            new.packageName != app.packageName -> "The download is not Allulator."
            new.longVersionCode <= now.longVersionCode -> "The download is not newer than the version you have."
            keys(new).isEmpty() || keys(new) != keys(now) -> "The new version is signed with another key than yours, so Android can't put it over yours. Download it from Allulator's page. Installing it means removing this one first, and that deletes your saves in it: back them up before."
            else -> null
        }
    }

    private fun keys(info: PackageInfo): Set<String> = info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val b = ByteArray(1 shl 20); while (true) { val n = input.read(b); if (n < 0) break; digest.update(b, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** What an update left behind. */
    fun tidy() { folder.deleteRecursively() }

    companion object {
        /** The app has two names (the flavors in app/build.gradle.kts), and a release holds an APK of each: "Allulator-0.6.1.apk" and "Allulator-ludashi-0.6.1.apk". */
        private const val LUDASHI = "com.ludashi.benchmark"

        /** Android asks the person, also for the right to install, and puts it over this version. Everything in the app stays. */
        fun install(activity: Activity, file: File) = activity.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(activity, "${activity.packageName}.update", file), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )

        /** "0.10.0" is newer than "0.9.2". A trial version ("0.3.0-test1") is older than the version itself. */
        fun isNewer(version: String, than: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(version)
            val b = parts(than)
            for (i in 0 until maxOf(a.size, b.size)) a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
            return '-' in than && '-' !in version
        }
    }
}
