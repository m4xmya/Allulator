package com.winlator.cmod

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.Spinner
import com.allulator.core.GameMenuSource
import com.allulator.core.Option
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.ui.GameMenu
import com.winlator.cmod.core.CPUStatus
import com.winlator.cmod.core.ProcessHelper
import com.winlator.cmod.inputcontrols.ExternalController
import com.winlator.cmod.ui.library.formatBinarySize
import com.winlator.cmod.ui.CompleteHudOptions
import com.winlator.cmod.ui.UiStrings
import com.winlator.cmod.widget.AspectFrameView
import com.winlator.cmod.widget.SeekBar
import com.winlator.cmod.widget.VulkanRendererControls
import com.winlator.cmod.widget.WinlatorHUD
import com.winlator.cmod.winhandler.OnGetProcessInfoListener
import com.winlator.cmod.winhandler.ProcessInfo
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A running Windows game's part of the menu that every game has. The engine's own side menu stays in the window, out of sight: its
 * switches and lists are what applies a change and saves it, so a row here moves one of them the way a finger did. A row is there
 * when the old switch was.
 */
internal class WineMenu private constructor(private val game: XServerDisplayActivity) : GameMenuSource() {
    private val main = Handler(Looper.getMainLooper())
    private val menu = GameMenu.attach(game, this)
    private var ready = false

    // ---- what the game's window calls ----

    val isOpen: Boolean get() = menu.isOpen
    fun open() { if (ready) menu.open() }
    fun back() { if (ready) menu.back() }
    fun onRuntimeStatusChanged() = menu.refresh()
    fun onLocaleChanged() = menu.refresh()

    /** The game's picture and the switches are there. */
    fun ready() {
        ready = true
        ExternalController.readDeadZone(game)
        val shape = game.shortcut?.getExtra(SHAPE)?.toIntOrNull() ?: return
        if (shape in 2..3) game.setSidebarDisplayMode(shape)
    }

    private val held = LinkedHashMap<Long, KeyEvent>()
    private val moved = HashSet<Int>()
    private var lettingGo = false

    /** Every key comes here first. @return true: it is not for the game */
    fun key(e: KeyEvent): Boolean {
        if (lettingGo || !ready) return false
        if (menu.key(e)) return true
        val id = e.deviceId.toLong() shl 32 or e.keyCode.toLong()
        if (e.action == KeyEvent.ACTION_DOWN) held[id] = KeyEvent(e) else held.remove(id)
        return false
    }

    /** Every movement of a stick or a mouse comes here first. @return true: it is not for the game */
    fun motion(e: MotionEvent): Boolean {
        if (lettingGo || !ready) return false
        if (menu.motion(e)) return true
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) if (AXES.any { e.getAxisValue(it) != 0f }) moved += e.deviceId else moved -= e.deviceId
        return false
    }

    /** The game never hears that what is held now is let go of later: that goes to the menu. So it is told here. */
    private fun letGo() {
        lettingGo = true
        try {
            for (e in held.values) game.dispatchKeyEvent(KeyEvent.changeAction(e, KeyEvent.ACTION_UP))
            val now = SystemClock.uptimeMillis()
            for (device in moved) {
                val still = MotionEvent.obtain(now, now, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), arrayOf(MotionEvent.PointerCoords()),
                    0, 0, 1f, 1f, device, 0, InputDevice.SOURCE_JOYSTICK, 0)
                game.dispatchGenericMotionEvent(still)
                still.recycle()
            }
        } finally {
            held.clear()
            moved.clear()
            lettingGo = false
        }
    }

    // ---- what the menu asks ----

    override val title: String get() = game.shortcut?.let { WineLibrary.title(it) } ?: game.container?.name ?: "Windows"

    override fun status(): List<String> {
        val frames = (game.findViewById<ViewGroup>(R.id.FLXServerDisplay))?.let { all -> (0 until all.childCount).firstNotNullOfOrNull { all.getChildAt(it) as? AspectFrameView } }?.framesNow() ?: -1
        val heat = game.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        return listOfNotNull("$frames FPS".takeIf { frames >= 0 && !paused }, "${(heat / 10f).roundToInt()} °C".takeIf { heat > 0 })
    }

    override val paused: Boolean get() = game.isPaused

    override fun pause(on: Boolean) { if (on != game.isPaused) game.findViewById<View>(R.id.BTItemPause)?.performClick() }

    override fun shown(open: Boolean) {
        if (open) {
            letGo()
            game.releasePointerForSidebar()
        } else {
            main.removeCallbacksAndMessages(null)
            ExternalController.readDeadZone(game)
            game.winHandler?.setOnGetProcessInfoListener(null)
            game.cancelSidebarRuntimeStatus()
            asked = false
            programs = null
            cores.clear()
            game.restorePointerAfterSidebar()
        }
    }

    override fun leave() { game.findViewById<View>(R.id.BTItemExit)?.performClick() }

    override fun sections(): List<SettingsSection> = listOf(
        SettingsSection(Topic.PICTURE, "Screen", screen()),
        SettingsSection(Topic.PICTURE, "Performance overlay", numbers()),
        SettingsSection(Topic.PICTURE, "Sharper picture", sharper()),
        SettingsSection(Topic.PICTURE, "Colours and effects", effects()),
        SettingsSection(Topic.PICTURE, "Frame generation", frames()),
        SettingsSection(Topic.PERFORMANCE, "Speed", listOf(limit { hold(it) }, limitOwn { hold(it) })),
        SettingsSection(Topic.CONTROLS, "Touch controls", touch()),
        SettingsSection(Topic.CONTROLS, "Controller in every game", Pads.settings(game)),
        SettingsSection(Topic.CONTROLS, "Controller and mouse in this game", input()),
        SettingsSection(Topic.SYSTEM, "Windows", windows()),
        SettingsSection(Topic.ADVANCED, "Details", details()),
    )

    // ---- the old switches ----

    private fun <V : View> old(id: Int): V? = game.findViewById<V>(id)?.takeIf { view ->
        // its panel is out of sight, but what is in the panel comes and goes with the game's settings
        generateSequence<View>(view) { it.parent as? View }.takeWhile { it.id !in PANELS }.all { it.visibility == View.VISIBLE }
    }

    private fun usable(view: View) = require(view.isEnabled) { "One moment, the last change is still being made." }

    private fun toggle(id: Int, key: String, title: String, note: String = "", after: (Boolean) -> Unit = {}): Setting? = old<CompoundButton>(id)?.let { view ->
        Setting.Toggle(key, title, note, view.isChecked) { usable(view); view.isChecked = it; after(it) }
    }

    /** @param names an option for each entry, in the same order; without it the entries' own names */
    private fun choice(id: Int, key: String, title: String, note: String = "", names: List<Option>? = null, after: () -> Unit = {}): Setting? = old<Spinner>(id)?.let { view ->
        val count = view.adapter?.count ?: 0
        if (count == 0) return null
        val options = (0 until count).map { i -> names?.getOrNull(i)?.let { Option("$i", it.label, it.note) } ?: Option("$i", view.adapter.getItem(i).toString()) }
        Setting.Choice(key, title, note, options, "${view.selectedItemPosition}") { usable(view); select(view, it.toInt()); after() }
    }

    /** A list that is never drawn does not tell its listener by itself. */
    private fun select(view: Spinner, index: Int) {
        if (index == view.selectedItemPosition) return
        view.setSelection(index, false)
        view.onItemSelectedListener?.onItemSelected(view, null, index, view.adapter.getItemId(index))
    }

    /** @param per what one step of the old slider is in the row's unit */
    private fun range(id: Int, key: String, title: String, note: String = "", min: Int = 0, max: Int = 100, step: Int = 5, per: Int = 1): Setting? = old<SeekBar>(id)?.let { view ->
        Setting.Range(key, title, note, min, max, step, (view.value * per).roundToInt().coerceIn(min, max), "%") {
            view.value = it / per.toFloat()
            view.onValueChangeListener?.onValueChangeListener(view, view.value, true)
        }
    }

    /** Something that is done over the game: the menu goes away for it. */
    private fun action(id: Int, key: String, title: String, note: String = ""): Setting? = old<View>(id)?.let { view -> action(key, title, note) { view.performClick() } }

    private fun action(key: String, title: String, note: String, run: () -> Unit) = Setting.Action(key, title, note) { menu.close(); run() }

    private fun save(key: String, value: String?) {
        val shortcut = game.shortcut
        if (shortcut != null) { shortcut.putExtra(key, value); shortcut.saveData() } else game.container?.let { it.putExtra(key, value); it.saveData() }
    }

    // ---- picture ----

    private fun screen(): List<Setting> {
        val picture = game.xServerView
        return listOfNotNull(
            if (picture == null) null else Setting.Choice("fullscreenStretched", WineGameSettings.SHAPE_TITLE, "", WineGameSettings.shapes(game.isSidebarSoftStretchSupported), "${game.sidebarDisplayMode}") { v ->
                game.setSidebarDisplayMode(v.toInt())
                saveShape()
            },
            if (picture == null) null else Setting.Choice("aspectFrameMode", "Side bars", "What fills the empty space beside the picture", WineGameSettings.BARS, "${game.aspectFrameMode}") { v ->
                game.setAspectFrameMode(v.toInt())   // a stretched picture gets its shape back
                saveShape()
            },
            action(R.id.BTItemMagnifier, "magnifier", "Magnifier", "Two buttons that make the picture larger"),
            action(R.id.BTItemPipMode, "pip", "Small window", "The game goes on in a corner of the screen"),
        )
    }

    private fun saveShape() {
        if (game.shortcut == null) return
        val shape = game.sidebarDisplayMode
        save("fullscreenStretched", if (shape == 1 || shape == 2) "1" else "0")
        save(SHAPE, if (shape >= 2) "$shape" else null)
    }

    private fun extra(key: String) = (game.shortcut?.getExtra(key)?.ifEmpty { null } ?: game.container?.getExtra(key)).orEmpty()

    private fun nowLimit() = if (extra("nativeFpsLimiterEnabled") == "0") 0 else extra("nativeFpsLimit").toIntOrNull() ?: 0

    private fun hold(frames: Int) {
        val picture = game.xServerView ?: return
        picture.setFpsLimit(frames)
        val fastest = if (SharedDefaults.maxRefresh(game)) WineCool.display(game)?.supportedModes?.maxOf { it.refreshRate } else null
        WineCool.screen(game, WineCool.limit(picture), fastest ?: game.refreshRate)
    }

    private fun setLimit(frames: Int, apply: (Int) -> Unit) {
        save("nativeFpsLimiterEnabled", null)
        save("nativeFpsLimit", "$frames")
        apply(frames)
    }

    private fun limit(apply: (Int) -> Unit) =
        Setting.Choice("nativeFpsLimit", WineGameSettings.LIMIT_TITLE, WineGameSettings.LIMIT_NOTE, WineGameSettings.LIMITS, "${nowLimit()}") { setLimit(it.toInt(), apply) }

    private fun limitOwn(apply: (Int) -> Unit) = Setting.Task("nativeFpsLimitOwn", "Another limit", "", input = WineGameSettings.LIMIT_TITLE,
        inputValue = nowLimit().takeIf { it > 0 }?.toString().orEmpty(), run = { _, input, _ ->
            val frames = input.text.trim().toIntOrNull()
            if (frames == null || frames !in WineGameSettings.OWN_LIMIT) TaskResult.failed(WineGameSettings.LIMIT_WRONG)
            else { main.post { setLimit(frames, apply); menu.refresh() }; TaskResult.done() }
        })

    private fun numbers(): List<Setting> {
        val master = old<CompoundButton>(R.id.SWHudMaster) ?: return emptyList()
        val style = game.findViewById<Spinner>(R.id.SPHudStyle)
        val now = if (!master.isChecked) 0 else style.selectedItemPosition + 1
        return listOfNotNull(
            Setting.Choice("hudMode", "Performance overlay", "Frames per second and more", listOf(Option("0", "Off")) + WineGameSettings.NUMBERS, "$now") { v ->
                val want = v.toInt()
                if (want == 0) master.isChecked = false else { select(style, want - 1); master.isChecked = true }
            },
            if (now == 3) fullLayout() else null,
            if (now < 2) null else Setting.Page("hudShow", "What it shows") { listOf(SettingsSection(Topic.PICTURE, "", if (now == 3) shownInFull() else shownNumbers())) },
            range(R.id.SBHudScale, "hudScale", "Overlay size", min = 20, max = 200, step = 10, per = 2),
            range(R.id.SBHudAlpha, "hudAlpha", "Overlay opacity"),
            if (now < 2) null else old<View>(R.id.BTResetHud)?.let { reset ->
                Setting.Action("hudReset", "Reset the overlay", "Its place, size and contents") { reset.performClick() }
            },
        )
    }

    /** The switches of the full numbers: the engine makes them when these are shown. */
    private fun full(): CompleteHudOptions? = game.findViewById<ViewGroup>(R.id.LLModernHudOptions)?.let { all ->
        (0 until all.childCount).firstNotNullOfOrNull { all.getChildAt(it) as? CompleteHudOptions }
    }?.also { it.syncLayout() }

    private fun fullLayout(): Setting? = full()?.let { all -> (0 until all.childCount).firstNotNullOfOrNull { all.getChildAt(it) as? Spinner } }?.let { view ->
        Setting.Choice("hudLayout", "Overlay layout", "", listOf(Option("0", "Below each other"), Option("1", "Side by side"), Option("2", "Small")), "${view.selectedItemPosition}") {
            select(view, it.toInt())
        }
    }

    private fun shownInFull(): List<Setting> {
        val boxes = ArrayList<CompoundButton>()
        fun look(view: View) { if (view is CompoundButton) boxes += view else if (view is ViewGroup) for (i in 0 until view.childCount) look(view.getChildAt(i)) }
        full()?.let(::look)
        return WinlatorHUD.COMPLETE_LABELS.toList().zip(FULL_NUMBERS).mapIndexedNotNull { i, (label, name) ->
            boxes.firstOrNull { it.text.toString() == UiStrings.get(label) }?.let { box -> Setting.Toggle("hud_full_$i", name, "", box.isChecked) { box.isChecked = it } }
        }
    }

    private fun shownNumbers(): List<Setting> {
        val prefs = game.getSharedPreferences(WinlatorHUD.PREFS, 0)
        return NUMBERS.map { (bit, name) ->
            Setting.Toggle("hud_$bit", name, "", WinlatorHUD.isOptionEnabled(game, bit)) { WinlatorHUD.setOptionPreference(game, bit, it) }
        } + Setting.Toggle("hud_dual", "Two battery cells", "Turn it on when the power shown is half of the real one.", prefs.getBoolean(WinlatorHUD.KEY_DUAL_CELL, false)) {
            prefs.edit().putBoolean(WinlatorHUD.KEY_DUAL_CELL, it).apply()
        }
    }

    private fun sharper(): List<Setting> {
        if (game.isDisplayXEffectComposerActive) {   // drawn by the engine's other way, which has no old switches
            val now = game.displayXUpscalerMode
            return listOfNotNull(
                Setting.Choice("rendererFilterMode", WineGameSettings.FILTER_TITLE, WineGameSettings.FILTER_NOTE,
                    listOf(NO_FILTER) + WineGameSettings.FILTERS.filter { it.value.toInt() in WineGameSettings.DIRECT_FILTERS }, "$now") { game.displayXUpscalerMode = it.toInt() },
                if (now == 0 || now == 4) null else Setting.Range("graphicsSharpness", "Sharpness", "", 0, 100, 5, (game.displayXUpscalerSharpness * 100).roundToInt(), "%") {
                    game.displayXUpscalerSharpness = it / 100f
                },
            )
        }
        val on = old<CompoundButton>(R.id.SWEnableFSR) ?: return emptyList()
        val way = game.findViewById<Spinner>(R.id.SPUpscalerMode)
        return listOfNotNull(
            Setting.Choice("rendererFilterMode", WineGameSettings.FILTER_TITLE, WineGameSettings.FILTER_NOTE,
                listOf(NO_FILTER) + WineGameSettings.FILTERS.drop(2), if (on.isChecked) "${way.selectedItemPosition + 2}" else "0") { v ->
                val want = v.toInt()
                if (want == 0) on.isChecked = false else { select(way, want - 2); on.isChecked = true }
            },
            range(R.id.SBSharpness, "graphicsSharpness", if (on.isChecked) "Sharpness" else "Strength of the effect"),
        )
    }

    /** What the engine's other way can do to the finished picture. */
    private fun directEffects(): List<Setting> {
        fun on() = game.sidebarScreenEffectsCsv.split(';').map(String::trim).filter(String::isNotEmpty)
        return listOf(
            Setting.Page("screenEffects", "Effects", "", on().size.let { if (it == 0) "Off" else "$it on" }) {
                listOf(SettingsSection(Topic.PICTURE, "", DIRECT_EFFECTS.map { (key, mode) ->
                    val effect = EFFECTS.first { it.value == "$mode" }
                    Setting.Toggle("effect_$key", effect.label, effect.note, key in on()) { want ->
                        val now = on()
                        game.sidebarScreenEffectsCsv = DIRECT_EFFECTS.map { it.first }.filter { if (it == key) want else it in now }.joinToString(";")
                    }
                }))
            },
            Setting.Page("colours", "Colours", "The same for every Windows game") { listOf(SettingsSection(Topic.PICTURE, "", colours())) },
        )
    }

    private fun colours(): List<Setting> {
        fun set(curve: Int = game.tonemapCurve, light: Float = game.tonemapBrightness, exposure: Float = game.tonemapExposure, contrast: Float = game.tonemapContrast,
            colour: Float = game.tonemapSaturation, gamma: Float = game.tonemapGamma) = game.applyTonemapValues(curve, light, exposure, contrast, colour, gamma)
        fun part(key: String, title: String, min: Int, max: Int, now: Float, unit: String = "%", per: Int = 100, set: (Float) -> Unit) =
            Setting.Range(key, title, "", min, max, if (per == 100) 5 else 1, (now * per).roundToInt(), unit) { set(it / per.toFloat()) }
        return listOf(
            part("toneBrightness", "Brightness", -50, 50, game.tonemapBrightness) { set(light = it) },
            part("toneExposure", "Exposure", -20, 20, game.tonemapExposure, "", 10) { set(exposure = it) },
            part("toneContrast", "Contrast", 50, 150, game.tonemapContrast) { set(contrast = it) },
            part("toneSaturation", "Saturation", 0, 200, game.tonemapSaturation) { set(colour = it) },
            part("toneGamma", "Gamma", 50, 200, game.tonemapGamma) { set(gamma = it) },
            Setting.Choice("toneCurve", "Softer bright places", "", listOf(Option("0", "Off"), Option("1", "Reinhard"), Option("2", "AgX")), "${game.tonemapCurve}") { set(curve = it.toInt()) },
            Setting.Toggle("toneSwap", "Swap red and blue", "", game.tonemapInvertColors) { game.tonemapInvertColors = it },
            Setting.Action("toneReset", "Reset the colours", "") {
                game.tonemapInvertColors = false
                set(0, 0f, 0f, 1f, 1f, 1f)
                menu.refresh()
            },
        )
    }

    private fun effects(): List<Setting> {
        if (game.isDisplayXEffectComposerActive) return directEffects()
        val look = old<Spinner>(R.id.SPReshadeEffect)
        val strength = game.findViewById<android.widget.SeekBar>(R.id.SBReshadeStrength)
        return listOfNotNull(
            old<Spinner>(R.id.SPPostFXMode)?.let { view ->
                Setting.Choice("graphicsPostFXMode", "Effect", "", EFFECTS, "${view.selectedItemPosition}") { usable(view); select(view, it.toInt()) }
            },
            choice(R.id.SPReshadeEffect, "reshade", "Look", "Until the game is closed. It takes the place of the effect."),
            if (look == null || look.selectedItemPosition <= 0 || strength == null) null
            else Setting.Range("reshadeStrength", "Strength of the look", "", 0, 100, 5, strength.progress, "%") { strength.progress = it },
        )
    }

    private fun frames(): List<Setting> {
        val on = old<CompoundButton>(R.id.SWEnableFrameGen) ?: return emptyList()
        val maker = game.findViewById<Spinner>(R.id.SPFrameGenEngine)
        val makers = WineGameSettings.FRAME_MAKERS.take(maker.adapter.count - 1)   // the first entry is "off"
        val now = if (on.isChecked) makers.getOrNull(maker.selectedItemPosition - 1)?.value ?: makers[0].value else "0"
        return listOfNotNull(
            Setting.Choice("frameGen", WineGameSettings.FRAMES_TITLE, WineGameSettings.FRAMES_NOTE, listOf(Option("0", "Off")) + makers, now) { v ->
                usable(on)
                if (v == "0") on.isChecked = false
                else {
                    WineGameSettings.checkMaker(game, v)
                    save("frameGenEngine", v)
                    select(maker, makers.indexOfFirst { it.value == v } + 1)
                }
            },
            choice(R.id.SPFrameGenMode, "frameGenTargetRate", "How many", "", WineGameSettings.FRAME_COUNTS),
            choice(R.id.SPFrameGenMultiplier, "frameGenMultiplier", "Multiply by", "", WineGameSettings.FRAME_TIMES),
            choice(R.id.SPFrameGenQuality, "frameGenFlowScale", "Accuracy of the added frames", "", WineGameSettings.FRAME_ACCURACY),
        )
    }

    // ---- controls ----

    private fun touch(): List<Setting> {
        val mode = game.touchMode
        val layout = game.touchLayout
        val chosen = layout != null && mode != TouchButtons.NEVER
        return listOfNotNull(
            if (layout == null) null else Setting.Choice(TouchButtons.MODE, TouchButtons.TITLE, "", TouchButtons.MODES, mode) { v ->
                game.setTouchButtons(v, layout)
                save(TouchButtons.MODE, v.takeIf { it != TouchButtons.standard(game.shortcut != null) })
            },
            if (!chosen) null else Setting.Choice(TouchButtons.LAYOUT, "Layout", "", game.touchLayouts.map { Option("${it.id}", it.name) }, "${layout!!.id}") { v ->
                game.setTouchButtons(mode, game.touchLayouts.first { "${it.id}" == v })
                save(TouchButtons.LAYOUT, v)
            },
            if (chosen) toggle(R.id.SWShowTouchscreenControls, "touchShown", "Draw the buttons", "Off: only those for keys and the mouse work, unseen.") else null,
            if (chosen) action(R.id.BTInputControlsSettings, "controlsEdit", "Change these buttons", "Changes them for every game that uses them") else null,
            range(R.id.SBControlsOpacity, "win_overlay_opacity", "How visible the buttons are", min = 10),
            toggle(R.id.SWEnableTouchscreenHaptics, "win_touchscreen_haptics_enabled", "Vibrate when a button is touched"),
            toggle(R.id.SWEnableTouchscreenTimeout, "win_touchscreen_timeout_enabled", WineSettings.HIDE_TITLE, WineSettings.HIDE_NOTE),
            action(R.id.BTSubKeyboard, "keyboard", "Open the keyboard"),
        )
    }

    private fun input(): List<Setting> {
        val pads = game.winHandler
        return listOfNotNull(
            if (old<View>(R.id.BTSubVibration) == null || pads == null) null else Setting.Page("vibration", "Which controllers vibrate", "") {
                listOf(SettingsSection(Topic.CONTROLS, "", (0 until pads.maxControllers).map { i ->
                    Setting.Toggle("vibration$i", "Controller ${i + 1}", "", pads.isVibrationEnabledForSlot(i)) { pads.setVibrationEnabledForSlot(i, it) }
                }))
            },
            toggle(R.id.SWRelativeMouse, "enableRelativeMouse", "Mouse for looking around", "For games where the mouse turns the camera") { save("enableRelativeMouse", if (it) "1" else null) },
            toggle(R.id.SWHideCursor, "hideCursor", "Hide the mouse pointer"),
            toggle(R.id.SWDisableMouse, "disableMouse", "No mouse", "Touches do not move the mouse") { save("disableMouse", if (it) "1" else null) },
        )
    }

    // ---- what runs in Windows ----

    private var programs: List<ProcessInfo>? = null
    private val cores = HashMap<Int, Int>()

    private fun windows(): List<Setting> {
        val windows = game.winHandler ?: return emptyList()
        return listOf(
            Setting.Page("programs", "What is running", "") {
                askPrograms()
                programPage()
            },
            Setting.Task("programNew", "Start a program", "In the same Windows as the game", input = "Program", inputValue = "taskmgr.exe", run = { _, input, _ ->
                main.post { windows.exec(input.text) }
                TaskResult.done()
            }),
        )
    }

    private val ask = Runnable { game.winHandler?.listProcesses() }

    /** Asks Windows once more, a second after its last answer. The answer reads the page again, if it is still open, and that asks again. */
    private fun askPrograms() {
        game.winHandler?.setOnGetProcessInfoListener(object : OnGetProcessInfoListener {
            private val seen = ArrayList<ProcessInfo>()
            override fun onGetProcessInfo(index: Int, count: Int, program: ProcessInfo?) {
                if (index == 0) seen.clear()
                if (program != null) seen += program
                if (index < count - 1) return
                val all = seen.toList()
                main.post { if (menu.isOpen) { programs = all; menu.refresh() } }
            }
        })
        main.removeCallbacks(ask)
        main.postDelayed(ask, if (programs == null) 0 else 1000)
    }

    private fun programPage(): List<SettingsSection> {
        val memory = android.app.ActivityManager.MemoryInfo().also { game.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
        val all = programs
        return listOf(
            SettingsSection(Topic.SYSTEM, "The phone", listOf(
                Setting.Info("processor", "Processor", CPUStatus.getCpuUsagePercent().let { if (it < 0) "Not known" else "$it%" }),
                Setting.Info("memory", "Memory", "${formatBinarySize(memory.totalMem - memory.availMem)} of ${formatBinarySize(memory.totalMem)} in use"),
            )),
            SettingsSection(Topic.SYSTEM, "Programs", all.orEmpty().map { program(it) }, if (all == null) "Windows is being asked." else if (all.isEmpty()) "Windows does not answer." else ""),
        )
    }

    private fun program(p: ProcessInfo) = Setting.Page("program${p.pid}", p.name, if (p.wow64Process) "32-bit" else "", p.formattedMemoryUsage) {
        askPrograms()
        val windows = game.winHandler
        val there = programs.orEmpty().any { it.pid == p.pid }
        if (windows == null || !there) listOf(SettingsSection(Topic.SYSTEM, p.name, emptyList(), "It is not running any more."))
        else listOf(SettingsSection(Topic.SYSTEM, p.name, listOf(
            Setting.Action("programFront", "Bring it to the front") { menu.close(); windows.bringToFront(p.name) },
            Setting.Page("programCores", "Processor cores", "") { listOf(SettingsSection(Topic.SYSTEM, "", coreRows(p))) },
            Setting.Task("programEnd", "End it", danger = true, confirm = "What ${p.name} has not saved is lost.", run = { _, _, _ -> windows.killProcess(p.name); TaskResult.done() }),
        )))
    }

    private fun coreRows(p: ProcessInfo): List<Setting> {
        // what Wine says about it is not right after a change: Linux knows
        val now = cores[p.pid] ?: ProcessHelper.getProcessAffinityMask(p.pid).takeIf { it != 0 } ?: p.affinityMask
        return (0 until Runtime.getRuntime().availableProcessors()).map { i ->
            Setting.Toggle("core$i", "Core ${i + 1}", CPUStatus.getMaxClockSpeed(i).let { if (it > 0) "%.1f GHz".format(java.util.Locale.ENGLISH, it / 1000f) else "" }, now and (1 shl i) != 0) { on ->
                val want = if (on) now or (1 shl i) else now and (1 shl i).inv()
                require(want != 0) { "It needs one core at least." }
                cores[p.pid] = want
                game.winHandler?.setProcessAffinity(p.pid, want)
            }
        }
    }

    // ---- details ----

    private var asked = false

    private fun details(): List<Setting> = listOfNotNull(
        Setting.Page("run", "This run", "") {
            if (!asked) { asked = true; game.requestSidebarRuntimeStatus() }
            listOf(SettingsSection(Topic.ADVANCED, "", game.sidebarRuntimeStatusRows.map { Setting.Info("run_${it[0]}", it[0], it[1]) }))
        },
        action(R.id.BTItemLogs, "log", "Log"),
    )

    companion object {
        /** In a game's settings: 2 or 3, a shape that the engine itself forgets when the game is closed. */
        const val SHAPE = "allulatorShape"

        private val PANELS = setOf(R.id.LLSubGraphics, R.id.LLSubScreen, R.id.LLSubInput, R.id.LLSubFPS, R.id.LLSubTaskManager)
        private val AXES = intArrayOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y,
            MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS)
        private val NO_FILTER = Option("0", "Nothing special")
        /** The number of the renderer's effects, with "none": window_postfx.frag. */
        const val EFFECT_COUNT = 22
        /** Some are the same as another one, and are not in the list. */
        private val EFFECTS = listOf(
            Option("0", "None"), Option("1", "Sharper", "Without adding noise"), Option("10", "Clear", "More detail"), Option("4", "Natural", "Softer colours"),
            Option("5", "Livelier colours"), Option("12", "Vivid", "Strong colours"), Option("21", "Colour boost"), Option("3", "HDR look", "More contrast"),
            Option("6", "Deeper contrast"), Option("9", "Darker blacks"), Option("15", "Film"), Option("11", "Cinema"), Option("8", "Technicolor", "Old colour films"),
            Option("13", "Competition", "Enemies are easier to see"), Option("16", "Arcade"), Option("20", "Drawn edges", "For cartoon games"),
            Option("19", "Clean pixels", "For pixel art"), Option("2", "Old television"), Option("17", "Old television, stronger"),
        )
        /** The same effects under the names of the engine's other way, in its order. */
        private val DIRECT_EFFECTS = listOf("hdr" to 3, "vivid" to 12, "filmic" to 15, "gameclarity" to 10, "anime" to 20, "crt" to 2, "dls" to 1, "natural" to 4,
            "vibrance" to 5, "curves" to 6, "technicolor" to 8, "levels" to 9, "cinematic" to 11, "competitive" to 13, "arcade" to 16)
        /** @return whether the effect with this number can be made weaker and stronger */
        @JvmStatic fun hasStrength(effect: Int) = effect == 1 || effect > 4

        /** In the order of WinlatorHUD.COMPLETE_LABELS. */
        private val FULL_NUMBERS = listOf("Frames per second of the game", "Frames per second with the added ones", "Time for a frame, average", "Time for the slowest frames",
            "How even the frames are", "Graph of the frames", "GPU, load", "Processor, load", "Memory", "Power used", "Processor, temperature", "Battery, temperature",
            "Name of the GPU", "What draws the game", "Processor, speed", "GPU, speed", "Battery, charge", "Battery, time left")
        private val NUMBERS = listOf(
            WinlatorHUD.SHOW_FPS to "Frames per second", WinlatorHUD.SHOW_GPU_USAGE to "GPU, load", WinlatorHUD.SHOW_CPU_USAGE to "Processor, load",
            WinlatorHUD.SHOW_CPU_TEMP to "Processor, temperature", WinlatorHUD.SHOW_RAM to "Memory", WinlatorHUD.SHOW_BATTERY_TEMP to "Battery, temperature",
            WinlatorHUD.SHOW_POWER to "Power used", WinlatorHUD.SHOW_CHARGE_STATE to "Charging", WinlatorHUD.SHOW_RENDERER to "What draws the game",
            WinlatorHUD.SHOW_GPU_NAME to "Name of the GPU",
        )

        /** Puts the menu into the game's window. Of the old one only the switches stay, out of sight. */
        @JvmStatic fun attach(game: XServerDisplayActivity): WineMenu {
            game.findViewById<ViewGroup>(R.id.IngameSidebarRoot)?.let { root -> for (i in 0 until root.childCount) root.getChildAt(i).visibility = View.GONE }
            return WineMenu(game)
        }
    }
}
