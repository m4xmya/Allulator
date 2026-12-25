package com.allulator.retro

import android.content.ContentProvider
import android.content.ContentProviderClient
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.os.ResultReceiver
import com.allulator.core.Progress
import com.allulator.vita.VitaCore
import java.io.File
import kotlin.concurrent.thread
import org.vita3k.emulator.NativeLib
import org.vita3k.emulator.data.InstallCallback

/**
 * The PS Vita core without a window, in a process of its own (:vita_tool): it puts games and the console's system files in place. A broken
 * archive that ends it ends nothing else, and it leaves no core behind that a game would find already started.
 */
class VitaTool : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method == BYE) Process.killProcess(Process.myPid())
        val ctx = context!!
        @Suppress("DEPRECATION") val told = extras?.getParcelable<ResultReceiver>(TOLD)
        val step = object : InstallCallback { override fun onProgress(percent: Int, status: String) { told?.send(percent, null) } }
        VitaCore.load()
        if (!NativeLib.init(Dirs.vita(ctx).apply { mkdirs() }.path)) return answer("")
        return answer(when (method) {
            GAME -> if (File(arg!!).isDirectory) VitaCore.installFolder(arg).let { if (it > 0) "$it" else "" } else if (NativeLib.installArchive(arg, step, false)) "1" else ""
            FIRMWARE -> NativeLib.installFirmware(arg!!, step)
            LICENCE -> if (NativeLib.copyLicense(arg!!)) "1" else ""
            else -> ""
        })
    }

    private fun answer(text: String) = Bundle().apply { putString(TEXT, text) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0

    companion object {
        const val GAME = "game"
        const val FIRMWARE = "firmware"
        const val LICENCE = "licence"
        private const val BYE = "bye"
        private const val TOLD = "told"
        private const val TEXT = "text"

        /** Does the work. Not the process in the tests. */
        internal var run: (Context, String, File, String, Progress) -> String? = ::ask

        /**
         * Blocks until it is done.
         *
         * @return what the core says about it, empty when it did not work, or null when it ended on the way or was told to
         */
        @Synchronized private fun ask(ctx: Context, method: String, file: File, say: String, progress: Progress): String? {
            val client = ctx.contentResolver.acquireUnstableContentProviderClient(ctx.packageName + ".retro.vita") ?: return null
            var busy = true
            val told = object : ResultReceiver(null) { override fun onReceiveResult(percent: Int, data: Bundle?) = progress.step(say, percent.coerceIn(0, 100)) }
            thread(name = "vita-cancel") { while (busy) { Thread.sleep(300); if (busy && progress.cancelled()) { bye(client); break } } }
            return try {
                progress.step(say, -1)
                client.call(method, file.path, Bundle().apply { putParcelable(TOLD, plain(told)) })?.getString(TEXT).orEmpty()
            } catch (e: RemoteException) {
                note("vita tool: $method ${file.name}: $e")
                null
            } finally {
                busy = false
                bye(client)
                client.close()
            }
        }

        /** The same receiver without the name of our own class, which the other process can't read in a bundle. */
        internal fun plain(r: ResultReceiver): ResultReceiver {
            val p = Parcel.obtain()
            try { r.writeToParcel(p, 0); p.setDataPosition(0); return ResultReceiver.CREATOR.createFromParcel(p) } finally { p.recycle() }
        }

        private fun bye(client: ContentProviderClient) { try { client.call(BYE, null, null) } catch (_: RemoteException) { } }
    }
}
