package com.K1rAQu.Machlator

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Environment
import android.widget.Toast
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import java.io.File
import java.time.LocalDateTime

/** Videos of a game ([GameRecorder]): how they are made, and those that are there. The recording itself is started in the running game. */
internal class MacRecordings(private val ctx: Context, private val e: GameEntry, private val s: LiveSettings, private val rows: SettingRows, private val live: MacRows) {
    fun section(): SettingsSection {
        val videos = videos(e)
        return SettingsSection(Topic.PICTURE, "Recording a video", live.video() + listOfNotNull(
            if (s.recordMic && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                Setting.Action("record_mic_allow", "Allow the microphone", "Android has not allowed it yet: your voice will be missing.") { a ->
                    a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 0)
                } else null,
            if (videos.isEmpty()) Setting.Info("record_folder", "Where videos go", "$PLACE on the phone.")
            else Setting.Page("recordings", "Videos of this game", "They are in $PLACE on the phone.", "${videos.size}", rows.page { recordings().page() }),
        ), "Start and stop a recording in the running game: open its menu there and turn on Record video." +
            if (s.hdrOutput) " While the game shows HDR, nothing can be recorded: turn HDR off first." else "")
    }

    fun page(): List<SettingsSection> = listOf(SettingsSection(Topic.PICTURE, "Videos of this game", videos(e).map { f ->
        Setting.Action("video ${f.name}", STAMP.find(f.name)!!.destructured.let { (day, h, m) -> "$day $h:$m" }, f.name, sizeText(f.length())) { a -> open(a, f) }
    }))

    /** Another app may only be given the address the phone's gallery has for a file. */
    private fun open(a: Activity, f: File) {
        MediaScannerConnection.scanFile(a.applicationContext, arrayOf(f.absolutePath), arrayOf("video/mp4")) { _, uri ->
            a.runOnUiThread {
                val ok = uri != null && !a.isFinishing && runCatching {
                    a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.isSuccess
                if (!ok) Toast.makeText(a, "No app could open the video. It is in $PLACE.", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val PLACE = "Movies/Allulator"
        private val STAMP = Regex(" (\\d{4}-\\d\\d-\\d\\d)_(\\d\\d)-(\\d\\d)-\\d\\d\\.mp4$")

        @Suppress("DEPRECATION")
        fun dir(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Allulator")

        /** This game's, the newest first. A video has the name of its game, cut to what a file name may hold. */
        fun videos(e: GameEntry): List<File> {
            val name = RecordNames.file(e.name, LocalDateTime.now()).replace(STAMP, "")
            return dir().listFiles().orEmpty().filter { f -> STAMP.find(f.name)?.let { f.name.substring(0, it.range.first) == name } == true && f.isFile }
                .sortedByDescending { it.name }
        }
    }
}
