package dev.nxnative.android

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.KeyEvent
import android.view.MotionEvent
import com.allulator.core.GameMenuSource
import com.allulator.core.Option
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.Topic
import com.allulator.ui.GameMenu
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The menu in a running Switch 2 game: what nx's own panel (SidePanel) had, as the rows of the game's settings page (NxGameSettings, NxAppSettings) over the same keys. A row
 * here also tells the running game, or says that it counts from the next start.
 */
internal class NxMenu(private val a: GameActivity, private val controls: TouchControls, private val hud: HudLayout) : GameMenuSource() {
    private val game = a.game()
    private val id = game.titleId
    private val prof: Profile? = Profile.of(id)
    private val editor = NxHudEditor(a, hud) { confirmKey to backKey }
    private var strength = Pads.rumble(a)
    private val menu = GameMenu.attach(a, this)

    // ---- the window's side ----

    val isOpen: Boolean get() = menu.isOpen || editor.isOpen
    fun open() = menu.open()
    fun close() = menu.close()
    fun refresh() = menu.refresh()
    fun key(e: KeyEvent) = menu.key(e) || editor.key(e)
    fun motion(e: MotionEvent) = menu.motion(e) || editor.motion(e)
    fun back() = if (editor.isOpen) editor.finish(false) else menu.back()

    /** The controller settings of every game, where the running one has other values */
    fun shared() {
        if (a.live()) PadButtons.zoneChange(a)?.let(a::send)
        val now = Pads.rumble(a)
        if (now == strength) return
        strength = now
        a.rumbleNow()
    }

    // ---- what the menu asks ----

    override val title: String get() = a.intent.getStringExtra("name") ?: id

    override fun status(): List<String> {
        val rate = FloatArray(6)
        val frames = if (Native.fps(rate)) rate[0].roundToInt() else 0
        val heat = a.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        return listOfNotNull("$frames FPS".takeIf { frames > 0 && !paused }, "${(heat / 10f).roundToInt()} °C".takeIf { heat > 0 })
    }

    override val paused: Boolean get() = a.paused()
    override fun pause(on: Boolean) = if (on) a.pause() else a.unpause()
    override fun leave() = a.stop()

    override fun shown(open: Boolean) {
        if (!open) return shared()
        a.releaseGameInput()
        editor.finish(false)
    }

    override val confirmKey: Int get() = agree().first
    override val backKey: Int get() = agree().second

    /** The controller's buttons that are A and B in this game: the menu gets them as they are pressed, before what is set for every game (Pads) and this game's own map */
    private fun agree(): Pair<Int, Int> {
        val (yes, no) = PadPanel.confirmBack(Prefs.padMap(a, id), PadButtons.labelled(Prefs.xboxButtons(a, id)))
        val map = Pads.map(a)
        fun pressed(code: Int) = Pads.usual.firstOrNull { (map[it] ?: it) == code } ?: code
        return if (pressed(yes) == pressed(no)) yes to no else pressed(yes) to pressed(no)
    }

    override fun sections(): List<SettingsSection> {
        val cap = cap()
        if (cap != null && cap.most >= 0 && cap.now > 0) Prefs.ownRate(a, id, cap.rates == 0)   // its settings page shows no limit then either
        val rows = NxAppSettings.inGame(a, id) + NxGameSettings.inGame(a, game)
        return listOf(
            SettingsSection(Topic.PICTURE, "Resolution", resolution(rows)),
            SettingsSection(Topic.PICTURE, "Sharper picture", sharper(rows)),
            SettingsSection(Topic.PICTURE, "Screen", screen(rows)),
            SettingsSection(Topic.PICTURE, "Numbers over the game", numbers(rows)),
            SettingsSection(Topic.PERFORMANCE, "Frame rate", frameRate(rows, cap)),
            SettingsSection(Topic.PERFORMANCE, "Graphics of the game", detail(rows)),
            SettingsSection(Topic.PERFORMANCE, "Shaders", shaders(rows)),
            SettingsSection(Topic.CONTROLS, "Touch controls", touch(rows)),
            SettingsSection(Topic.CONTROLS, "Controller in every game", Pads.settings(a).map { NxRows.live(it) { shared() } }),
            SettingsSection(Topic.CONTROLS, "Controller in this game", controller(rows)),
            SettingsSection(Topic.SOUND, "Sound", sound(rows)),
            SettingsSection(Topic.SYSTEM, "Game", amiibo() + listOfNotNull(rows["nx.lang"]?.let(::later), rows["nx.pause"])),
        ) + cheats() + SettingsSection(Topic.ADVANCED, "Details", details())
    }

    // ---- picture ----

    private fun resolution(rows: Map<String, Setting>): List<Setting> {
        val now = prof != null && prof.resolutionLive()
        val window = listOfNotNull(rows["nx.console"], rows["nx.res"], rows["nx.window"]).map { row ->
            if (!now || row.key == "nx.console") later(row) else NxRows.live(row, if (row.key == "nx.res") join(row.note, "The 3D picture changes at the game's next start") else row.note) {
                val size = prof!!.resolutionLive(Prefs.startWindow(a, id))
                if (size != null && !Native.graphicsSet(size)) Native.note("resolution: this host cannot change it in the running game; it applies at the next start")
            }
        }
        if (prof == null || !prof.renderCfg()) return window
        if (prof.windowTable()) return window + listOfNotNull(rows["nx.render.out"], rows["nx.render.pct"], rows["nx.render.gfx"]).map(::later)   // read at the game's start only
        val was = Prefs.render(a, prof, id)
        val start = a.startRender()
        val waits = start != null && prof.renderRestartNote(was, start, null, Prefs.lowRam(a))
        return window + listOfNotNull(rows["nx.render.out"], rows["nx.render.pct"], rows["nx.render.gfx"]).map { row ->
            NxRows.live(if (waits && row.key == "nx.render.pct") Setting.Choice(row.key, row.title, row.note, (row as Setting.Choice).options, row.value, "Counts from the game's next start", row.set) else row) {
                val change = prof.renderLive(was, Prefs.render(a, prof, id))
                if (change != null && !Native.renderSet(change[0], change[1], change[2])) Native.note("resolution: this host cannot change it in the running game; it applies at the next start")
            }
        }
    }

    /** GameUpscaler sends these to the running game by itself */
    private fun sharper(rows: Map<String, Setting>): List<Setting> =
        if (!Prefs.dlssGame(id) && !GameUpscaler.shown(a, id)) emptyList()
        else listOfNotNull(rows["nx.dlss"], rows["nx.clarity"], rows["nx.dlss.sharp"], rows["nx.upscaler"], rows["nx.screen"], rows["nx.sharp"]).map { control(it) {} }

    private fun screen(rows: Map<String, Setting>): List<Setting> {
        val shape = { a.picture(Prefs.stretch(a, id), Prefs.pictureSize(a, id)) }
        val place = controls.picturePosition()
        val at = PLACES.firstOrNull { abs(it.value.toFloat() - place) < 0.01f }?.value ?: "$place"
        return listOfNotNull(
            rows["nx.stretch"]?.let { control(it, shape) },
            rows["nx.bars"]?.let {
                NxRows.live(it) {
                    val key = Prefs.gameKey("aspect_frame", id)
                    val own = Prefs.of(a).contains(key)
                    a.aspectFrame(Prefs.aspectFrame(a, id))
                    if (!own) Prefs.of(a).edit().remove(key).commit()   // it keeps what it is given as this game's own
                }
            },
            rows["nx.size"]?.let { control(it, shape) },
            Setting.Choice("nx.position", "Place of the picture", "When the picture leaves room above or below", PLACES + if (PLACES.any { it.value == at }) emptyList() else listOf(Option(at, "Where you put it")), at) {
                controls.setPicturePosition(it.toFloat())
            },
            Setting.Toggle("nx.clean", "Only the game's picture", "Hides the numbers, the buttons and everything else over it. Back opens this menu", Prefs.clean(a)) { a.clean(it) },
        )
    }

    private fun numbers(rows: Map<String, Setting>): List<Setting> = listOfNotNull(
        rows["nx.overlay"]?.let { NxRows.live(it, after = a::refreshHud) },
        rows["nx.hud"]?.let { NxRows.live(it, after = a::refreshHud) },
        rows["nx.hud.size"]?.let { NxRows.live(it) { hud.resize(Prefs.of(a).getInt("hud_size_pct", 70)) } },
        rows["nx.hud.opacity"]?.let { NxRows.live(it) { a.hudOpacity(Overlay.opacity(Prefs.of(a))) } },
        rows["nx.hud.tag"]?.let { NxRows.live(it, after = a::refreshHud) },
        if (hud.shows()) Setting.Action("nx.hud.move", "Move the numbers", "Drag them, or move them with the controller") { menu.close(); editor.open() } else null,
    )

    // ---- performance ----

    /** @param most the limit now, below zero when this game has none. @param rates the limits it can hold, as bits. @param held what a limited game keeps to */
    private class Cap(val most: Int, val rates: Int, val now: Int, val held: Int)

    private fun cap(): Cap? = Native.fpsCapStatus().split(" ").map { it.toIntOrNull() ?: 0 }.let { if (it.size < 3) null else Cap(it[0], it[1], it[2], it.getOrElse(3) { 0 }) }

    private fun frameRate(rows: Map<String, Setting>, cap: Cap?): List<Setting> {
        val out = mutableListOf<Setting>()
        val row = rows["nx.cap"]
        if (Prefs.limited(id)) {
            if (row != null) out += NxRows.live(row) { Native.fpsLimitSet(Prefs.effectivePaceCap(a, id).let { if (it > 0) it else if (Prefs.paced(id)) 60 else 0 }) }
            val chosen = Prefs.effectivePaceCap(a, id)
            if (cap != null && cap.now > 0 && chosen > 0 && cap.held in 1 until chosen && 60 % chosen != 0) out += Setting.Info("nx.cap.held", "It keeps to ${cap.held} fps", "This game can only go down in whole steps.")
        } else if (cap != null && cap.most < 0) {
            out += Setting.Info("nx.cap", NxAppSettings.CAP, "This game's frame rate cannot be limited.")
        } else if (row is Setting.Choice) {
            val options = row.options.filter { it.value == row.value || cap == null || cap.rates == 0 || RATES[it.value]?.let { bit -> cap.rates shr bit and 1 != 0 } ?: true }
                .map { if (it.value.isEmpty() && Prefs.fpsCap(a) < 0 && Prefs.rec(a, id, Recommend.FPS_CAP) == null) Option("", it.label, LATER) else it }
            out += NxRows.live(Setting.Choice(row.key, row.title, row.note, options, row.value, set = row.set)) { Prefs.fpsCap(a, id).let { if (it >= 0) Native.fpsCapSet(it) } }
        } else if (row != null) {
            out += row
        }
        rows["nx.hold60"]?.let { out += NxRows.live(it) { Native.hold60Set(Prefs.hold60(a, id)) } }
        rows["nx.speed"]?.let { out += NxRows.live(it) { Native.decoupleSet(Prefs.decouple(a, id)) } }
        rows["nx.drs"]?.let { out += NxRows.live(it) { Prefs.DRS[Prefs.drs(a, id)].let { d -> Native.drsSet(d[0], d[1]) } } }
        (rows["nx.fg"] as? Setting.Page)?.let { out += added(it) }
        return out
    }

    private fun added(page: Setting.Page) = Setting.Page(page.key, page.title, page.note, page.value) { c ->
        val parts = page.sections.read(c).map { s -> SettingsSection(s.topic, s.title, s.items.map { if (it.key in ADDED_LATER) later(it) else NxRows.live(it) { Lsfg.push(a, id) } }, s.note) }
        val now = when (Native.frameGenStatus().substringBefore(' ').toIntOrNull()) {
            1 -> "Frames are being added."
            2 -> "On. No frames are added at the moment."
            0 -> "Off."
            -1 -> "It does not work with this game or this phone's GPU."
            else -> null
        }
        if (now == null) parts else parts + SettingsSection(Topic.PERFORMANCE, "Now", listOf(Setting.Info("nx.fg.now", "In this game", now)))
    }

    private fun detail(rows: Map<String, Setting>): List<Setting> {
        val out = mutableListOf<Setting>()
        rows["nx.er.gfx"]?.let { row ->
            out += NxRows.live(row, join(row.note, "Changes at once in the game's world, otherwise at its next start")) {
                val value = EldenGraphics.read(a, id)
                val mode = EldenGraphics.mode(value)
                if (mode == EldenGraphics.CUSTOM) EldenGraphics.indices(value).forEachIndexed { i, step -> Native.erQuality(10 + i * 5 + (step - '0')) } else Native.erQuality(ER_PRESETS[mode])
            }
        }
        (rows["nx.er.gfx.own"] as? Setting.Page)?.let { page ->
            out += Setting.Page(page.key, page.title, page.note, page.value) { c ->
                page.sections.read(c).map { s ->
                    SettingsSection(s.topic, s.title, s.items.mapIndexed { i, row -> NxRows.live(row) { Native.erQuality(10 + i * 5 + (EldenGraphics.indices(EldenGraphics.read(a, id))[i] - '0')) } }, s.note)
                }
            }
        }
        for (o in prof?.options.orEmpty()) {
            val row = rows["nx.opt." + o.env] ?: continue
            if (o.live) out += control(row) { a.send("env ${o.env}=${if (Prefs.gameOption(a, id, o.env)) 1 else 0}\n") }
            else if (!o.settingsOnly) out += later(row)
        }
        for (r in AdvancedSettings.table(a)) {
            if (!r.live() || !r.forGame(id) || r.options().isEmpty()) continue
            out += control(NxGameSettings.switchRow(a, r, id)) { a.send("env ${r.name}=${AdvancedSettings.effective(a, r.name, id).orEmpty()}\n") }
        }
        return out
    }

    private fun shaders(rows: Map<String, Setting>): List<Setting> =
        if (!a.layerShown()) emptyList()
        else listOfNotNull(Setting.Info("nx.shaders.now", "Shaders of this game", a.layerLine().removePrefix("Shaders: ").replaceFirstChar(Char::uppercase)), rows["nx.hud.shaders"])

    // ---- controls ----

    private fun touch(rows: Map<String, Setting>): List<Setting> = listOfNotNull(
        rows["nx.touch.input"]?.let { NxRows.live(it) { controls.setTouchInput(TouchControls.touchInput(a, id)) } },
        *listOfNotNull(rows["nx.mouse.pos"], rows["nx.mouse.drag"], rows["nx.mouse.window"]).map { NxRows.live(it) { controls.sendMouseSettings() } }.toTypedArray(),
    ) + if (TouchControls.touchInput(a, id) != TouchControls.INPUT_PAD) emptyList() else listOfNotNull(
        rows["nx.touch"]?.let { NxRows.live(it) { controls.setMode(TouchControls.mode(a, id)) } },
        rows["nx.touch.kind"]?.let { NxRows.live(it) { controls.readKind() } },
        if (controls.mobile()) Setting.Range("nx.touch.look", "Speed of looking around", "", 25, 250, 5, controls.lookSpeed(), "%") { controls.setLookSpeed(it) } else null,
        Setting.Range("nx.touch.opacity", "How visible the buttons are", "", 10, 100, 5, controls.opacityPercent(), "%") { controls.setStyle(it, controls.sizePercent()) },
        Setting.Range("nx.touch.size", "Size of the buttons", "", 60, 150, 5, controls.sizePercent(), "%") { controls.setStyle(controls.opacityPercent(), it) },
        Setting.Toggle("nx.touch.vibrate", "Vibrate when a button is touched", "", controls.haptics()) { controls.setHaptics(it) },
        rows["nx.touch.button"]?.let { NxRows.live(it) { controls.readToggleButton() } },
        Setting.Action("nx.touch.layout", "Move and resize the buttons", "Drag a button to move it. Tap it to make it bigger or smaller, or to hide it") { controls.startEditLayout() },
        Setting.Action("nx.touch.reset", "Reset the look of the buttons", "Their size and vibration too. They stay where they are") { controls.resetStyle() },
    )

    private fun controller(rows: Map<String, Setting>): List<Setting> {
        val pads = a.gamepads()
        val chosen = Prefs.padFirst(a)
        val one = a.playerOne()?.name ?: "none"
        return listOfNotNull(
            rows["nx.xbox"]?.let {
                val redraw = a.live() && PadButtons.redrawn(GameActivity.runButtons()) != PadButtons.redrawn(Prefs.xboxButtons(a, id))
                control(if (redraw) noted(it, PadButtons.PICTURES_LATER) else it) { sendButtons() }
            },
            rows["nx.padmap"]?.let { row -> Setting.Action(row.key, row.title, if (a.live()) row.note else join(row.note, LATER), (row as Setting.Action).value) { PadMapUi.forGame(it, game) { sendButtons(); refresh() } } },
            (rows["nx.padmap.clear"] as? Setting.Task)?.let { row -> Setting.Action(row.key, row.title, if (a.live()) row.note else join(row.note, LATER)) { PadButtons.clearMap(a, id); sendButtons() } },
            if (pads.isEmpty()) null else Setting.Choice(
                "nx.player1", "Player 1", "The controller that plays first, in every Switch 2 game",
                listOf(Option("", "Chosen by itself", if (chosen.isEmpty()) "Now: $one" else "")) + pads.map { Option(it.key, it.name) }.distinctBy { it.value } +
                    if (chosen.isEmpty() || pads.any { it.key == chosen }) emptyList() else listOf(Option(chosen, "One that is not connected")), chosen,
            ) { a.choosePlayerOne(it) },
            rows["nx.rumble"]?.let { NxRows.live(it) { a.rumbleNow() } },
            rows["nx.motion"]?.let { NxRows.live(it) { Native.motionSens(Prefs.MOTION_PCT[Prefs.motionSens(a, id)] / 100f) } },
        )
    }

    private fun sendButtons() = a.send(PadButtons.live(Prefs.xboxButtons(a, id), Prefs.padMap(a, id)))

    // ---- sound ----

    private fun sound(rows: Map<String, Setting>): List<Setting> {
        val now = { Native.audioVolume(AppVolume.gain(Prefs.volume(a, id))) }
        return listOfNotNull(
            rows["nx.volume"]?.let { NxRows.live(it, after = now) },
            rows["nx.volume.clear"]?.let { row -> Setting.Action(row.key, row.title, row.note) { Prefs.volumeOwn(a, id, null); now() } },
        )
    }

    // ---- system ----

    /** Only while the game asks for a figure, or has one: from a file, as the game has no reader here */
    private fun amiibo(): List<Setting> {
        val state = Native.amiiboState()
        return listOfNotNull(
            if (state <= 0) null else Setting.Action("nx.amiibo", "Scan an amiibo", "Pick the file of a figure that you own") { menu.close(); a.pickAmiibo() },
            if (state <= 1) null else Setting.Action("nx.amiibo.remove", "Take the amiibo away", "") { Native.amiiboRemove() },
        )
    }

    /** The cheats this game started with, in the parts their file has. One that is written as an "on" and an "off" is one switch: the game undoes it by itself */
    private fun cheats(): List<SettingsSection> {
        val all = a.cheats()
        val on = Prefs.cheatsOn(a, id)
        val pairs = all.filter { it.name.endsWith(ON) }.map { it.name.removeSuffix(ON) }.toSet()
        val out = mutableListOf<SettingsSection>()
        for (e in all) {
            if (e.name.endsWith(OFF) && e.name.removeSuffix(OFF) in pairs) continue
            val title = if (e.section.isEmpty()) "Cheats" else if (e.imported()) "Cheats from ${e.section.removePrefix(Cheats.SECTION_IMPORTED)}" else "Cheats: ${e.section}"
            val row = Setting.Toggle("nx.cheat." + e.key, e.name.removeSuffix(ON), "", e.key in on) {
                val done = Native.cheatSet(e.key, it)
                if (done != 1) {
                    Native.note("[RED] [nxlaunch] cheat \"${e.key}\" ${if (it) "on" else "off"}: the host did not take it ($done)")
                    throw IllegalArgumentException("This cheat could not be changed.")
                }
                Prefs.cheatOn(a, id, e.key, it)
            }
            val last = out.lastOrNull()
            if (last?.title == title) out[out.lastIndex] = SettingsSection(Topic.SYSTEM, title, last.items + row, last.note)
            else out += SettingsSection(Topic.SYSTEM, title, listOf(row), if (out.isEmpty()) "Back up your save first: what a cheat changed in it stays when you turn the cheat off." else "")
        }
        return out
    }

    private fun details(): List<Setting> = listOf(
        Setting.Toggle("nx.touch.log", "Show the log over the game", "What the game writes, for finding errors", TouchControls.showLog(a, id)) { TouchControls.lookBool(a, null, "log", it); a.clean(Prefs.clean(a)) },
        Setting.Info("nx.about", "This game", "GPU driver: ${GpuDriver.selected(a, id)?.label() ?: NxDrivers.PHONE}. Number of the game: $id"),
    )

    // ---- notes ----

    /** For what goes through the control file: a game without one has it from its next start */
    private fun control(row: Setting, after: () -> Unit): Setting = NxRows.live(if (a.live()) row else later(row), after = after)

    private fun later(row: Setting): Setting = noted(row, LATER)

    private fun noted(row: Setting, more: String): Setting = if (row is Setting.Info) row else NxRows.live(row, join(row.note, more)) {}

    private fun join(note: String, more: String) = if (note.isEmpty()) more else "${note.trimEnd('.')}. $more"

    companion object {
        private const val LATER = "Changes at the game's next start"
        private const val ON = " - on"
        private const val OFF = " - off"
        private val PLACES = listOf(Option("0", "Top"), Option("0.5", "Middle"), Option("1", "Bottom"))
        /** The bit of each limit in the host's answer */
        private val RATES = mapOf("15" to 0, "20" to 1, "30" to 2, "60" to 5)
        private val ADDED_LATER = setOf("nx.fg.pacer", "nx.fg.npu", "nx.fg.hud")
        /** The host's commands for EldenGraphics.PRESETS. "My own" goes setting by setting */
        private val ER_PRESETS = intArrayOf(6, 1, 4, 2)

        /** Once after the first start: how to open this */
        @JvmStatic fun hint(ctx: Context): String = "Menu: press Back, or swipe in from the right edge\nWith a controller: " + when (SharedDefaults.menuButton(ctx)) {
            SharedDefaults.MENU_HOME -> "the ${Pads.logo()}"
            SharedDefaults.MENU_HELD -> "hold ${Pads.middle()}"
            else -> "the ${Pads.logo()}, or hold ${Pads.middle()}"
        }
    }
}
