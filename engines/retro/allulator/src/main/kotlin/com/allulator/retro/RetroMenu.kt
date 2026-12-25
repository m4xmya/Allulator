package com.allulator.retro

import android.view.KeyEvent
import com.allulator.core.GameMenuSource
import com.allulator.core.Option
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic

/** The menu of a running console game: the rows of its settings page, over the game, and what only a running game has. */
internal class RetroMenu(private val a: RetroActivity, private val game: Game) : GameMenuSource() {
    override val title: String get() = game.shown
    override fun status(): String = if (a.over.ready) a.over.status() else "Starting"
    override val paused: Boolean get() = a.over.stopped
    override fun pause(on: Boolean) = a.over.stop(on)
    override fun shown(open: Boolean) = a.over.menuShown()
    override fun leave() = a.leave()
    override val leaveNote: String get() = if (a.over.values.on(Values.KEEP_PLACE)) "The next start offers to go on from here. Save in the game too." else super.leaveNote
    override val confirmKey: Int get() = KeyEvent.KEYCODE_BUTTON_A

    /** Asked once a menu: the core answers between two pictures. */
    private var discs: Pair<Int, Int>? = null
    private fun readDiscs() = ConsoleHost.nativeDiscs().split('|').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { it[0] to it[1] }

    override fun sections(): List<SettingsSection> {
        val r = Rows(a, a.over.values, running = true) { a.told(it) }
        if (a.over.ready && discs == null) discs = readDiscs()
        return listOf(
            SettingsSection(Topic.SAVES, "Saved moments", if (a.over.ready) States(a, game.id).rows { a.runOnUiThread { a.over.say("Back at the saved moment") } } + r.keepPlace() else emptyList()),
            SettingsSection(Topic.SYSTEM, "Game", listOfNotNull(
                Setting.Toggle("fast", "Fast forward", "Also with the » button on the screen.", a.fast) { a.fast(it) },
                r.fast(), disc(),
                Buttons.screens(game.console)?.let { b -> Setting.Action("screens", "Change the screens", "The next way to show the two of them. Also with the SCR button on the screen.") { a.over.tap(1 shl b) } },
                Buttons.lid(game.console)?.let { b -> Setting.Action("lid", "Close or open the lid", "Some games want it closed for a moment.") { a.over.tap(b) } },
                r.menuPauses(),
            ) + (if (game.console == Console.PS2) emptyList() else r.cheats()) + listOf(
                Setting.Action("restart", "Restart the console", "What the game has not saved is lost.", danger = true) { a.restart() },
            )),
            SettingsSection(Topic.PICTURE, "Graphics", r.graphics()),
            SettingsSection(Topic.PICTURE, "Screen", r.screen()),
            SettingsSection(Topic.PERFORMANCE, "Speed", r.speed()),
            SettingsSection(Topic.PERFORMANCE, "GPU driver", listOfNotNull(r.driver())),
            SettingsSection(Topic.CONTROLS, "Touch buttons", r.touch() + Setting.Action("touch_edit", "Move, size and hide them", "Each button by itself.") { a.over.editTouch() }),
            SettingsSection(Topic.CONTROLS, "Controller", Pads.settings(a), "The same in every game."),
            SettingsSection(Topic.CONTROLS, "In this game", r.controller()),
            SettingsSection(Topic.SOUND, "Sound", r.sound()),
            SettingsSection(Topic.SYSTEM, "Console", r.system()),
            SettingsSection(Topic.ADVANCED, "Details", listOf(
                Setting.Page("everything", "Every setting of the console", "In the words of its makers. Some count from the next start.") { r.everything() },
                Setting.Info("gpu", "Drawn by", ConsoleHost.nativeGpu().ifEmpty { "Not known yet" }),
                Setting.Info("gaps", "Gaps in the sound", "${ConsoleHost.nativeSoundGaps()} so far"),
            )),
        ).filter { it.items.isNotEmpty() }
    }

    private fun disc(): Setting? {
        val (at, count) = discs?.takeIf { it.second > 1 } ?: return null
        return Setting.Choice("disc", "Disc", "Change it when the game asks for the next one.", (0 until count).map { Option("$it", "Disc ${it + 1}") }, "$at") {
            if (ConsoleHost.nativeDisc(it.toInt())) discs = it.toInt() to count else a.over.say("The disc could not be changed.")
        }
    }
}
