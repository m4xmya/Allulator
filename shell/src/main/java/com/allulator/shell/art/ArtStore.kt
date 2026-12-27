package com.allulator.shell.art

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.security.MessageDigest

enum class ArtKind(val key: String, val longSide: Int) { COVER("cover", 900), BANNER("banner", 920) }

/**
 * The covers and banners, in one folder under the games' uids, so two games with one name never share a picture. The person's own
 * picture (".own") wins over a downloaded one. Any thread.
 */
class ArtStore(private val dir: File) {
    fun file(uid: String, kind: ArtKind): File? = own(uid, kind).takeIf(File::isFile) ?: found(uid, kind).takeIf(File::isFile)

    fun hasOwn(uid: String, kind: ArtKind): Boolean = own(uid, kind).isFile

    /** Keeps a downloaded picture. @return false when the bytes are no picture */
    fun keepFound(uid: String, kind: ArtKind, bytes: ByteArray): Boolean = write(found(uid, kind), kind, bytes)

    /** Keeps the person's own picture. @return false when the bytes are no picture */
    fun keepOwn(uid: String, kind: ArtKind, bytes: ByteArray): Boolean = write(own(uid, kind), kind, bytes)

    fun removeOwn(uid: String) = ArtKind.entries.forEach { own(uid, it).delete() }

    fun remove(uid: String) {
        removeOwn(uid)
        ArtKind.entries.forEach { found(uid, it).delete() }
        searched(uid).delete()
    }

    /** The game has another uid now. */
    fun move(from: String, to: String) {
        for (kind in ArtKind.entries) { own(from, kind).renameTo(own(to, kind)); found(from, kind).renameTo(found(to, kind)) }
        searched(from).renameTo(searched(to))
    }

    /** Whether this game was looked up under this title already, so a game that has no art is not asked for at every start. */
    fun wasSearched(uid: String, title: String): Boolean = try { searched(uid).readText() == title } catch (e: IOException) { false }

    fun markSearched(uid: String, title: String) {
        try { dir.mkdirs(); searched(uid).writeText(title) } catch (e: IOException) { }   // asked again next time
    }

    /** Looks every game up again, for a new key. */
    fun forgetSearches() { dir.listFiles { f -> f.name.endsWith(".searched") }?.forEach(File::delete) }

    private fun own(uid: String, kind: ArtKind) = File(dir, "${name(uid)}.${kind.key}.own")
    private fun found(uid: String, kind: ArtKind) = File(dir, "${name(uid)}.${kind.key}")
    private fun searched(uid: String) = File(dir, "${name(uid)}.searched")

    /** The new picture is complete before it takes the old one's place. A large photo is made smaller first. */
    private fun write(to: File, kind: ArtKind, bytes: ByteArray): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        val side = maxOf(size.outWidth, size.outHeight)
        if (side <= 0) return false
        val tmp = File(to.path + ".new")
        return try {
            dir.mkdirs()
            if (side <= kind.longSide * 2) {
                tmp.writeBytes(bytes)
            } else {
                var sample = 1
                while (side / (sample * 2) >= kind.longSide) sample *= 2
                val small = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
                tmp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                small.recycle()
            }
            (!to.exists() || to.delete()) && tmp.renameTo(to)
        } catch (e: IOException) {
            false
        } finally {
            tmp.delete()
        }
    }

    private fun name(uid: String): String =
        MessageDigest.getInstance("SHA-1").digest(uid.toByteArray()).joinToString("") { "%02x".format(it) }
}
