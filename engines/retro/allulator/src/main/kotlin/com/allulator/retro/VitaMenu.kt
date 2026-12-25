package com.allulator.retro

import com.allulator.core.GameMenuSource
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import com.allulator.vita.VitaCore
import org.vita3k.emulator.NativeLib

/** The menu of a running PS Vita game: what [RetroMenu] is for the other consoles. Its core has no saved moments and no fast forward. */
internal class VitaMenu(private val a: VitaActivity, private val game: Game) : GameMenuSource() {
    override val title: String get() = game.shown
    override fun status(): List<String> = if (a.over.ready) a.over.status() else listOf("Starting")
    override val paused: Boolean get() = a.over.stopped
    override fun pause(on: Boolean) = a.over.stop(on)
    override fun shown(open: Boolean) = a.menuShown(open)
    override fun leave() = a.leave()

    override fun sections(): List<SettingsSection> {
        val r = Rows(a, a.over.values, running = true) { a.told(it) }
        return listOf(
            SettingsSection(Topic.SYSTEM, "Game", listOfNotNull(
                Setting.Toggle("back", "Touch the back of the console", "Touches on the picture go to the touch pad behind it.", a.back) { a.back(it) },
                r.menuPauses(), *r.cheats().toTypedArray(),
                if (a.over.ready) Setting.Page("trophies", "Trophies") { trophies() } else null,
                Setting.Action("restart", "Restart the game", "What the game has not saved is lost.", danger = true) { a.restart() },
            )),
            SettingsSection(Topic.PICTURE, "Graphics", r.graphics()),
            SettingsSection(Topic.PICTURE, "Screen", r.screen()),
            SettingsSection(Topic.PERFORMANCE, "Speed", r.speed()),
            SettingsSection(Topic.PERFORMANCE, "GPU driver", listOfNotNull(r.driver())),
            SettingsSection(Topic.CONTROLS, "Touch controls", r.touch() + Setting.Action("touch_edit", "Move, size and hide the buttons") { a.over.editTouch() }),
            SettingsSection(Topic.CONTROLS, "Controller in every game", Pads.settings(a)),
            SettingsSection(Topic.CONTROLS, "Controller in this game", r.controller()),
            SettingsSection(Topic.SOUND, "Sound", r.sound()),
            SettingsSection(Topic.SYSTEM, "Console", r.system()),
            SettingsSection(Topic.ADVANCED, "Details", listOf(
                Setting.Page("everything", "Every setting of the console", "In the words of its makers.") { r.everything() },
                Setting.Info("gpu", "Drawn by", VitaCore.gpu().ifEmpty { "Not known yet" }),
            )),
        ).filter { it.items.isNotEmpty() }
    }

    /** The core keeps the ones of all games together. */
    private fun trophies(): List<SettingsSection> {
        val all = NativeLib.getTrophyCollections().orEmpty().filter { it.trophies.isNotEmpty() }
        val own = all.filter { it.title.equals(game.title, ignoreCase = true) }.ifEmpty { all }
        if (own.isEmpty()) return listOf(SettingsSection(Topic.SYSTEM, "Trophies", listOf(Setting.Info("none", "None yet", "This game has none, or has not given one so far."))))
        return own.map { c ->
            SettingsSection(Topic.SYSTEM, "${c.title}, ${c.unlockedCount} of ${c.totalCount}", c.trophies.map { t ->
                val secret = t.hidden && !t.earned
                Setting.Info("trophy ${c.npComId} ${t.trophyId}", if (secret) "A hidden trophy" else t.name, listOf(if (t.earned) "Yours." else "Not yet.", if (secret) "" else t.detail).filter { it.isNotEmpty() }.joinToString(" "))
            })
        }
    }
}
