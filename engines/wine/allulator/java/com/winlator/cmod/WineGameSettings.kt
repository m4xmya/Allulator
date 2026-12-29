package com.winlator.cmod

import android.content.Context
import android.content.Intent
import com.allulator.core.FilePick
import com.allulator.core.GameRef
import com.allulator.core.GpuDrivers
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.box64.Box64PresetManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.container.ShortcutPresetManager
import com.winlator.cmod.contents.ContentProfile.ContentType
import com.winlator.cmod.contents.D7VKManager
import com.winlator.cmod.contents.GladioPackageManager
import com.winlator.cmod.contents.OpenGLDriverManager
import com.winlator.cmod.core.AudioOutputSettings
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.GameProcess
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.core.OpenGLDriverDefaults
import com.winlator.cmod.core.StringUtils
import com.winlator.cmod.core.VulkanPacer
import com.winlator.cmod.fexcore.FEXCorePresetManager
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.midi.MidiManager
import com.winlator.cmod.ui.library.GameStatsLoader
import com.winlator.cmod.ui.settings.DxvkAsyncMode
import com.winlator.cmod.ui.settings.dxvkAsyncMode
import com.winlator.cmod.ui.settings.envPut
import com.winlator.cmod.ui.settings.envValue
import com.winlator.cmod.ui.settings.isDxvkCompatibleWithVkd3d
import com.winlator.cmod.ui.settings.isTurnipDriver
import com.winlator.cmod.ui.settings.isVkd3dEnabled
import com.winlator.cmod.ui.settings.localeDisplayValue
import com.winlator.cmod.ui.settings.normalizeLocaleValue
import com.winlator.cmod.ui.settings.normalizeResolution
import com.winlator.cmod.ui.settings.readConfig
import com.winlator.cmod.ui.settings.writeConfig
import com.winlator.cmod.winhandler.WinHandler
import org.json.JSONArray
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * One game's settings. They are in its .desktop file, with a value for nearly everything: the file takes its environment's values when
 * it is first read. Every setter reads the file again, because the game writes to it too.
 */
internal class WineGameSettings private constructor(private val ctx: Context, private val key: String, private val s: Shortcut) {
    companion object {
        private const val SAME = "same"
        private const val OFF = "off"

        fun read(ctx: Context, game: GameRef): List<SettingsSection> = open(ctx, game.key)?.sections().orEmpty()
        fun speed(ctx: Context, game: GameRef): Setting.Choice? = open(ctx, game.key)?.care()

        private fun open(ctx: Context, key: String): WineGameSettings? {
            val app = ctx.applicationContext
            val shortcut = WineLibrary.open(app, key) ?: return null
            if (!WineLaunch.isRunning(key)) {
                OpenGLDriverDefaults.initialize(app, shortcut.container)
                OpenGLDriverDefaults.migrateAutomaticMesaOverride(shortcut)
            }
            return WineGameSettings(app, key, shortcut)
        }

        /** The file has one value a line. */
        fun line(text: String): String {
            val one = text.replace(Regex("[\\r\\n\\t]+"), " ").trim()
            require("[Extra Data]" !in one && "[Desktop Entry]" !in one) { "This text can't be saved." }
            return one
        }

        /** "A=1\nB=2" as the engine keeps it: "A=1 B=2". It stops at anything else. */
        fun environment(text: String): String {
            val items = text.split(Regex("\\s+")).filter(String::isNotEmpty)
            items.firstOrNull { !Regex("[A-Za-z_][A-Za-z0-9_]*=.*").matches(it) }?.let {
                throw IllegalArgumentException("\"$it\" is not a variable. Write one on each line as NAME=value, without spaces.")
            }
            return line(items.joinToString(" "))
        }

        /** @return "1280x720", or null when it is not a size a game can run at */
        fun resolution(text: String): String? {
            val (w, h) = Regex("\\s*(\\d{3,4})\\s*[xX×*]\\s*(\\d{3,4})\\s*").matchEntire(text)?.destructured ?: return null
            if (w.toInt() !in 320..7680 || h.toInt() !in 200..4320) return null
            return "${w.toInt() / 2 * 2}x${h.toInt() / 2 * 2}"
        }

        // the same words here and in the menu over the running game (WineMenu)
        const val SHAPE_TITLE = "Picture on the screen"
        /** The numbers of XServerDisplayActivity.setSidebarDisplayMode. */
        fun shapes(all: Boolean) = listOf(
            Option("0", "Keep its shape", "With bars at the sides"), Option("1", "Fill the screen", "The picture gets wider"),
            Option("2", "Fill it softly", "The middle keeps its shape, the sides get wider"), Option("3", "Whole steps", "Every pixel the same size, for old games"),
        ).take(if (all) 4 else 2)
        val BARS = listOf(Option("0", "Black"), Option("1", "Pattern"), Option("2", "Button guide"), Option("3", "Live numbers", "Speed, heat and battery"))
        const val LIMIT_TITLE = "FPS limit"
        const val LIMIT_NOTE = "A limit keeps the phone cooler and the speed steadier."
        const val LIMIT_WRONG = "Enter a number from 10 to 500."
        val OWN_LIMIT = 10..500
        val LIMITS = listOf(Option("0", "No limit")) + ((20..120 step 5) + listOf(144, 165)).map { Option("$it", "$it") }
        val FILTERS = listOf(
            Option("0", "Smooth"), Option("1", "Sharp pixels", "For pixel art"), Option("2", "Snapdragon Super Resolution", "Sharper, light"),
            Option("3", "AMD FidelityFX Super Resolution", "Sharper"), Option("4", "Lanczos", "Fine detail"), Option("5", "Stronger colours"), Option("6", "LSR", "Clean edges"),
        )
        const val FILTER_TITLE = "Enlarge the picture with"
        const val FILTER_NOTE = "Counts when the resolution is below the screen's."
        /** Those that OpenGL ES and Direct have too. */
        val DIRECT_FILTERS = setOf(2, 3, 4, 6)
        val NUMBERS = listOf(Option("1", "Simple"), Option("2", "Detailed"), Option("3", "Full", "With frame times and a graph"))
        const val FRAMES_TITLE = "Added frames"
        const val FRAMES_NOTE = "Smoother, with a little more delay"
        /** In the order of the engine's list. Direct only has the first. */
        val FRAME_MAKERS = listOf(Option("zerofg", "ZeroFG", "Needs a GPU driver with Vulkan 1.3"), Option("lsfg", "Lossless Scaling", "Needs the file from your own copy"), Option("wfg", "WFG"))
        fun checkMaker(ctx: Context, maker: String) =
            require(maker != "lsfg" || WineLossless.added(ctx)) { "Add the file Lossless.dll first: in Settings, under Performance." }
        /** Before there was a choice of three, a game that has none written down used Lossless Scaling. */
        fun maker(s: Shortcut) = s.getExtra("frameGenEngine").ifEmpty { if (s.getExtra("frameGen") == "1") "lsfg" else "zerofg" }
        val FRAME_COUNTS = listOf(Option("-1", "As the screen needs"), Option("0", "A fixed number")) + listOf(60, 90, 120, 144, 165).map { Option("$it", "Up to $it per second") }
        val FRAME_TIMES = listOf("2", "3", "4").map { Option(it, "×$it") }
        val FRAME_ACCURACY = listOf(Option("40", "Lowest", "Fastest"), Option("50", "Low"), Option("70", "Medium"), Option("100", "High", "Slowest"))

        fun languages(ctx: Context): List<Option> = listOf(Option("", "Not set")) + ctx.resources.getStringArray(R.array.some_lc_all).map { code ->
            val parts = code.split('_')
            Option(normalizeLocaleValue(code), Locale.Builder().setLanguage(parts[0]).setRegion(parts.getOrElse(1) { "" }).build().getDisplayName(Locale.ENGLISH))
        }

        fun sizes(ctx: Context): List<Option> = ctx.resources.getStringArray(R.array.screen_size_entries).filter { it.first().isDigit() }
            .map { Option(normalizeResolution(it), normalizeResolution(it).replace("x", " × "), it.substringAfter('(', "").trimEnd(')')) }
    }

    // ---- rows ----

    private fun edit(change: Shortcut.() -> Unit) = WineLibrary.edit(ctx, key, change)

    private fun toggle(extra: String, title: String, note: String = "", default: Boolean = false, off: String? = "0") =
        Setting.Toggle(extra, title, note, s.getExtra(extra, if (default) "1" else "0") == "1") { on -> edit { putExtra(extra, if (on) "1" else off) } }

    private fun choice(extra: String, title: String, note: String, options: List<Option>, default: String) =
        Setting.Choice(extra, title, note, options, s.getExtra(extra, default)) { v -> edit { putExtra(extra, line(v)) } }

    private fun percent(extra: String, title: String, note: String = "") =
        Setting.Range(extra, title, note, 0, 100, 5, s.getExtra(extra, "100").toFloatOrNull()?.toInt()?.coerceIn(0, 100) ?: 100, "%") { v -> edit { putExtra(extra, "$v") } }

    /** A list of name=value in one extra. */
    private inner class Config(val extra: String, val separator: Char, val base: String) {
        operator fun get(name: String): String = readConfig(s.getExtra(extra, base), name, separator)

        fun write(to: Shortcut, name: String, value: String) = to.putExtra(extra, writeConfig(to.getExtra(extra, base), name, value, separator))

        fun choice(name: String, title: String, note: String, options: List<Option>, default: String) =
            Setting.Choice("$extra.$name", title, note, options, get(name).ifBlank { default }) { v -> edit { write(this, name, v) } }

        fun toggle(name: String, title: String, note: String = "", on: String = "1", default: Boolean = false) =
            Setting.Toggle("$extra.$name", title, note, get(name).let { if (it.isBlank()) default else it != "0" }) { v -> edit { write(this, name, if (v) on else "0") } }
    }

    private val graphics = Config("graphicsDriverConfig", ';', s.container.graphicsDriverConfig.orEmpty())
    private val directx = Config("dxwrapperConfig", ',', s.container.dxWrapperConfig.orEmpty())
    private val arm64 = s.container.wineVersion.orEmpty().contains("arm64ec", ignoreCase = true)

    /** "Vulkan", "EGL" or "DisplayX": the engine's words for how the finished picture gets to the screen. */
    private val output: String get() = if (s.useDisplayX) "DisplayX" else if (s.rendererNative) "EGL" else "Vulkan"

    private fun page(key: String, title: String, note: String = "", value: String = "", rows: WineGameSettings.() -> List<SettingsSection>) =
        Setting.Page(key, title, note, value) { c -> open(c, this.key)?.rows().orEmpty() }

    private fun advanced(title: String, items: List<Setting?>, note: String = "") = SettingsSection(Topic.ADVANCED, title, items.filterNotNull(), note)

    fun sections(): List<SettingsSection> = listOf(
        SettingsSection(Topic.PICTURE, "Screen", screen()),
        SettingsSection(Topic.PICTURE, "Sharper picture", sharper()),
        SettingsSection(Topic.PICTURE, "Frame generation", frames()),
        SettingsSection(Topic.PERFORMANCE, "Speed", speed()),
        SettingsSection(Topic.CONTROLS, "Touch controls", touch()),
        SettingsSection(Topic.CONTROLS, "Controller and mouse", input()),
        SettingsSection(Topic.SOUND, "Sound", sound()),
        SettingsSection(Topic.SAVES, "Saves", saves()),
        SettingsSection(Topic.SYSTEM, "Game", game()),
        SettingsSection(Topic.ADVANCED, "Details", details()),
    ).filter { it.items.isNotEmpty() }

    // ---- picture ----

    private fun screen(): List<Setting> {
        val bars = s.getExtra("aspectFrameMode")
        val hud = s.getExtra("hudMode")
        return listOf(
            Setting.Choice("screenSize", "Resolution", "The size of the Windows screen. Lower is faster.", sizes(ctx), normalizeResolution(s.getExtra("screenSize", s.container.screenSize))) { v ->
                edit { putExtra("screenSize", v) }
            },
            Setting.Choice("fullscreenStretched", SHAPE_TITLE, "", shapes(output == "Vulkan"),
                s.getExtra(WineMenu.SHAPE).ifEmpty { s.getExtra("fullscreenStretched", if (s.container.isFullscreenStretched) "1" else "0") }) { v ->
                edit { putExtra("fullscreenStretched", if (v == "1" || v == "2") "1" else "0"); putExtra(WineMenu.SHAPE, v.takeIf { it > "1" }) }
            },
            Setting.Choice(
                "aspectFrameMode", "Side bars", "What fills the empty space beside the picture",
                listOf(Option(SAME, "Same as Allulator's setting", BARS[SharedDefaults.sideBars(ctx).coerceIn(0, 3)].label)) + BARS, bars.ifEmpty { SAME },
            ) { v -> edit { putExtra("aspectFrameMode", v.takeIf { it != SAME }) } },
            Setting.Choice(
                "hudMode", "Performance overlay", "Frames per second and more",
                listOf(
                    Option(SAME, "Same as Allulator's setting", if (SharedDefaults.overlay(ctx)) "On" else "Off"),
                    Option("0", "Off"),
                ) + NUMBERS, hud.ifEmpty { SAME },
            ) { v -> edit { putExtra("hudMode", v.takeIf { it != SAME }) } },
        )
    }

    private fun sharper(): List<Setting> {
        val effect = s.getExtra("sharpnessEffect", "None")
        return listOfNotNull(
            Setting.Choice(
                "rendererFilterMode", FILTER_TITLE, FILTER_NOTE, FILTERS.filter { filters(output, it.value.toInt()) }, "${s.rendererFilterMode.takeIf { filters(output, it) } ?: 0}",
            ) { v -> edit { rendererFilterMode = v.toInt() } },
            choice("sharpnessEffect", "Sharpen", "Costs a little speed. For games drawn with Vulkan or DXVK.", listOf(
                Option("None", "Off"), Option("CAS", "AMD CAS", "Light"), Option("DLS", "Denoised", "Sharpens without adding noise")), "None"),
            if (effect == "None") null else percent("sharpnessLevel", "Sharpness"),
            if (effect == "DLS") percent("sharpnessDenoise", "Noise removal") else null,
        )
    }

    private fun filters(output: String, filter: Int) = output == "Vulkan" || filter == 0 || filter in DIRECT_FILTERS || output == "EGL" && filter == 1

    private fun frames(): List<Setting> {
        if (output == "EGL") return emptyList()
        val makers = if (output == "Vulkan") FRAME_MAKERS else FRAME_MAKERS.take(1)
        val maker = if (output == "Vulkan") maker(s) else makers[0].value
        val on = s.getExtra("frameGen", "0") == "1" && (maker != "lsfg" || WineLossless.added(ctx))
        val target = s.getExtra("frameGenTargetRate", "-1")
        val flow = s.getExtra("frameGenFlowScale", "70").toIntOrNull() ?: 70
        return listOfNotNull(
            Setting.Choice("frameGen", FRAMES_TITLE, FRAMES_NOTE, listOf(Option("0", "Off")) + makers, if (on) maker else "0") { v ->
                checkMaker(ctx, v)
                edit { putExtra("frameGen", if (v == "0") "0" else "1"); if (v != "0") putExtra("frameGenEngine", v) }
            },
            if (on) choice("frameGenTargetRate", "How many", "", FRAME_COUNTS, "-1") else null,
            if (on && target == "0") choice("frameGenMultiplier", "Multiply by", "", FRAME_TIMES, "2") else null,
            if (on) Setting.Choice("frameGenFlowScale", "Accuracy of the added frames", "", FRAME_ACCURACY,
                FRAME_ACCURACY.minBy { kotlin.math.abs(it.value.toInt() - flow) }.value) { v -> edit { putExtra("frameGenFlowScale", v) } } else null,
        )
    }

    // ---- performance ----

    private fun speed(): List<Setting> {
        val limit = if (s.getExtra("nativeFpsLimiterEnabled") == "0") 0 else s.getExtra("nativeFpsLimit").toIntOrNull() ?: 0
        val cool = "At most 30 frames per second, a smaller picture that is enlarged again, simpler textures and a calmer screen."
        return listOfNotNull(
            Setting.Choice(
                "nativeFpsLimit", LIMIT_TITLE, LIMIT_NOTE, LIMITS, "$limit",
            ) { v -> edit { putExtra("nativeFpsLimit", v); putExtra("nativeFpsLimiterEnabled", null) } },
            Setting.Task("nativeFpsLimitOwn", "Another limit", "", input = LIMIT_TITLE, inputValue = if (limit > 0) "$limit" else "", run = { c, input, _ ->
                val frames = input.text.trim().toIntOrNull()
                if (frames == null || frames !in OWN_LIMIT) TaskResult.failed(LIMIT_WRONG)
                else { WineLibrary.edit(c, key) { putExtra("nativeFpsLimit", "$frames"); putExtra("nativeFpsLimiterEnabled", null) }; TaskResult.done() }
            }),
            Setting.Choice("cool", "Keep the phone cooler", cool, listOf(
                Option(SAME, "Same as Allulator's setting", if (WineCool.forAll(ctx)) "On" else "Off"), Option("1", "On"), Option("0", "Off")), s.getExtra(WineCool.CHOICE).ifEmpty { SAME },
            ) { v -> edit { WineCool.choose(ctx, this, if (v == SAME) null else v == "1") } },
            care(),
            if (output == "DisplayX" || WineCool.isOn(s)) null
            else Setting.Toggle("performanceBoost", "Performance mode", "Asks the phone for more speed when the game falls behind", s.performanceBoost) { on -> edit { performanceBoost = on } },
            driver(),
            Setting.Choice("dxwrapper", "DirectX is drawn with", "", listOf(
                Option("dxvk+vkd3d", "DXVK and VKD3D", "Fast. For most games"), Option("wined3d", "WineD3D", "Slower. For old games that show errors")),
                StringUtils.parseIdentifier(s.getExtra("dxwrapper", s.container.dxWrapper))) { v -> edit { putExtra("dxwrapper", v) } },
            WineShaders.page(key, ::saveWork),
            WineRuns.page(ctx, s),
            choice("startupSelection", "Windows services", "Fewer leave more memory for the game. Some games need them.", listOf(
                Option("0", "All"), Option("1", "Only the needed ones"), Option("2", "As few as possible")), "${s.container.startupSelection}"),
        )
    }

    /** The same row in the game's own sheet. */
    private fun care(): Setting.Choice {
        val fex = emulator() == "FEXCore"
        val presets = if (fex) FEXCorePresetManager.getPresets(ctx).map { Option(it.id, it.name) } else Box64PresetManager.getPresets("box64", ctx).map { Option(it.id, it.name) }
        return choice(if (fex) "fexcorePreset" else "box64Preset", "Speed or stability", "Faster can make a game freeze or crash. Choose Compatibility when it does.", presets,
            if (fex) s.container.fexCorePreset.orEmpty() else s.container.box64Preset.orEmpty())
    }

    private fun driver(): Setting {
        val drivers = WineDrivers.list(ctx)
        val shared = WineDrivers.default(ctx)
        val sharedName = drivers.firstOrNull { it.id.equals(shared, true) }?.name ?: if (shared == GpuDrivers.SYSTEM) "The phone's own driver" else shared
        val now = WineDrivers.toId(WineDrivers.versionOf(ctx, s.getExtra("graphicsDriverConfig")))
        return Setting.Choice(
            "gpuDriver", "GPU driver", "Another one can fix a game's picture or make it faster.",
            listOf(Option(SAME, "Same as Allulator's setting", sharedName), Option(GpuDrivers.SYSTEM, "The phone's own driver")) + drivers.map { Option(it.id, it.name, it.version) },
            if (WineDrivers.hasOwn(s)) drivers.firstOrNull { it.id.equals(now, true) }?.id ?: now else SAME,
        ) { v -> edit { WineDrivers.choose(ctx, this, v.takeIf { it != SAME }) } }
    }

    /** "FEXCore" or "Box64". Only an ARM build of Wine can use the first. */
    private fun emulator(of: Shortcut = s): String =
        if (arm64 && StringUtils.parseIdentifier(of.getExtra("emulator", of.container.emulator)).equals("FEXCore", true)) "FEXCore" else "Box64"

    private fun fexVersion(of: Shortcut = s): String = of.getExtra("fexcoreVersion", of.container.fexCoreVersion.orEmpty())
    private fun cross86() = emulator() == "FEXCore" && WineCross86.isIt(fexVersion())

    /** Cross86 stands in FEXCore's place, so going to another one also means another version of it. */
    private fun runWith(game: Shortcut, name: String) {
        game.putExtra("emulator", if (name == "Box64") "Box64" else "FEXCore")
        val own = game.container.fexCoreVersion.orEmpty()
        if (name == "Cross86") { if (!WineCross86.isIt(fexVersion(game))) game.putExtra("fexcoreVersion", WineCross86.VERSION) }
        else if (WineCross86.isIt(fexVersion(game))) game.putExtra("fexcoreVersion", own.takeIf { it.isNotEmpty() && !WineCross86.isIt(it) } ?: DefaultVersion.FEXCORE)
    }

    // ---- controls ----

    private fun touch(): List<Setting> {
        val layouts = InputControlsManager(ctx).getProfiles(true)
        val mode = TouchButtons.mode(s.getExtra(TouchButtons.MODE), true)
        val chosen = TouchButtons.layout(GameProcess.fresh(ctx), layouts, s.getExtra(TouchButtons.LAYOUT)).takeIf { mode != TouchButtons.NEVER }
        return listOfNotNull(
            Setting.Choice(TouchButtons.MODE, TouchButtons.TITLE, "", TouchButtons.MODES, mode) { v -> edit { putExtra(TouchButtons.MODE, v.takeIf { it != TouchButtons.standard(true) }) } },
            chosen?.let { Setting.Choice(TouchButtons.LAYOUT, "Layout", "", layouts.map { l -> Option("${l.id}", l.name) }, "${it.id}") { v -> edit { putExtra(TouchButtons.LAYOUT, v) } } },
            chosen?.let { layout -> Setting.Action("controlsEdit", "Change these buttons", "Changes them for every game that uses \"${layout.name}\"") { a ->
                a.startActivity(Intent(a, ControlsEditorActivity::class.java).putExtra("profile_id", layout.id))
            } },
            toggle("simTouchScreen", "Send touches as touches", "For games made for touch screens. Off: touches move the mouse.", off = "0"),
        )
    }

    private fun input(): List<Setting> {
        val x = WinHandler.FLAG_INPUT_TYPE_XINPUT.toInt()
        val d = WinHandler.FLAG_INPUT_TYPE_DINPUT.toInt()
        val type = s.getExtra("inputType").toIntOrNull() ?: s.container.inputType
        val exclusive = s.getExtra("exclusiveXInput").let { if (it.isBlank()) s.container.isExclusiveXInput else it == "1" }
        val now = if (!exclusive || type and (x or d) == x or d) "both" else if (type and d != 0) "dinput" else "xinput"
        return listOf(
            Setting.Choice("controllerType", "The game sees the controller as", "Change it when a game does not react, or reacts twice.", listOf(
                Option("both", "Both kinds"), Option("xinput", "Xbox controller", "Newer games"), Option("dinput", "Classic controller", "Older games")), now) { v ->
                edit {
                    putExtra("inputType", "${when (v) { "xinput" -> x; "dinput" -> d; else -> x or d }}")
                    putExtra("exclusiveXInput", if (v == "both") "0" else "1")
                }
            },
            toggle("enableRelativeMouse", "Mouse for looking around", "For games where the mouse turns the camera", off = null),
            toggle("hideCursor", "Hide the mouse pointer", off = null),
            toggle("disableMouse", "No mouse", "Touches do not move the mouse", off = null),
        )
    }

    // ---- sound ----

    private fun sound(): List<Setting> {
        val alsa = s.audioDriver == "alsa-oboe"
        val buffers = listOf(Option(AudioOutputSettings.AUTO, "Automatic")) + listOf(1024, 2048, 4096, 8192, 16384, 32768).map { Option("$it", "${it / 1024} KB") }
        val delays = listOf(Option(AudioOutputSettings.AUTO, "Automatic")) + listOf(10, 20, 40, 60, 80, 100, 120).map { Option("$it", "$it ms") }
        val fonts = MidiManager.getSoundFontDir(ctx).listFiles().orEmpty().filter { it.isFile }.map { it.name }.sorted()
        return listOf(
            choice("audioDriver", "Sound system", "Try the other one when the sound is missing or crackles.", listOf(Option("alsa-oboe", "ALSA"), Option("pulse-audio-gn", "PulseAudio")), s.audioDriver),
            choice(AudioOutputSettings.API, "Android sound output", "", listOf(
                Option(AudioOutputSettings.AUTO, "Automatic"), Option(AudioOutputSettings.AAUDIO, "AAudio", "Less delay"), Option(AudioOutputSettings.OPENSL_ES, "OpenSL ES", "Older, steadier")), AudioOutputSettings.AUTO),
            if (alsa) choice(AudioOutputSettings.BUFFER, "Sound buffer", "Larger stops crackling, but the sound comes later.", buffers, AudioOutputSettings.AUTO)
            else choice(AudioOutputSettings.LATENCY, "Sound delay", "Longer stops crackling.", delays, AudioOutputSettings.AUTO),
            choice("midiSoundFont", "Instruments for MIDI music", "For the music of old games", listOf(Option("", "Off"), Option(MidiManager.DEFAULT_SF2_FILE, "Built in")) +
                fonts.filter { it != MidiManager.DEFAULT_SF2_FILE }.map { Option(it, it.substringBeforeLast('.')) }, s.container.midiSoundFont.orEmpty()),
        )
    }

    // ---- saves ----

    private fun saves(): List<Setting> {
        val all = GameSaveManager.isGlobalAutoBackupEnabled(ctx)
        val latest = GameSaveManager.getLatestBackup(s)
        val folder = GameSaveManager.getSaveFolder(s)
        val place = GameSaveManager.getBackupLocation(s)
        return listOfNotNull(
            if (all) Setting.Info("saveAuto", "Back up after every game", "On for all Windows games, in Settings under Saves")
            else Setting.Toggle("saveAuto", "Back up after every game", "Keeps a copy of the saves when the game closes", GameSaveManager.isEnabled(s) && GameSaveManager.isAutoBackupEnabled(s)) { on ->
                edit { GameSaveManager.setAutoBackupEnabled(this, on); GameSaveManager.setEnabled(this, on) }
            },
            Setting.Task("saveBackup", "Back up now", value = latest?.let { "Last: " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.ENGLISH).format(Date(it.lastModified())) }.orEmpty(), run = { c, _, progress ->
                saveWork(c) { game ->
                    progress.step("Copying the saves", -1)
                    val r = GameSaveManager.backup(game, false)
                    when {
                        !r.ok -> TaskResult.failed(plain(r.error, "The saves could not be backed up."))
                        r.wholeProfile -> TaskResult.done("No folder with saves of this game was found, so all the documents of the environment were copied (${r.fileCount} files).")
                        else -> TaskResult.done("${r.fileCount} files were copied.")
                    }
                }
            }),
            if (latest == null) null else Setting.Task("saveRestore", "Put the last copy back", danger = true, confirm = "The game's saves of now are replaced with the copy.", run = { c, _, progress ->
                saveWork(c) { game ->
                    progress.step("Putting the saves back", -1)
                    val r = GameSaveManager.restoreLatest(game)
                    if (r.ok) TaskResult.done("${r.fileCount} files were put back.") else TaskResult.failed(plain(r.error, "The copy could not be put back."))
                }
            }),
            WineSaves.importing(ctx, key, false, ::saveWork), WineSaves.importing(ctx, key, true, ::saveWork),
            WineSaves.page(key, ::saveWork),
            Setting.Text("saveFolder", "Folder of the saves", "On the C: drive, like C:\\users\\xuser\\Documents\\My Game. Empty: it is looked for.", folder) { v ->
                edit { locations(this, line(v), GameSaveManager.getBackupLocation(this)) }
            },
            Setting.Task("saveTo", "Folder for the copies", if (place.isEmpty()) "In the phone's storage" else WineFiles.words(File(place), s.container), pick = FilePick("Pick a folder for the copies", true), run = { c, picked, _ ->
                saveWork(c) { game ->
                    try { locations(game, GameSaveManager.getSaveFolder(game), picked.path.orEmpty()); TaskResult.done() } catch (e: IllegalArgumentException) { TaskResult.failed(e.message!!) }
                }
            }),
        )
    }

    private fun locations(game: Shortcut, folder: String, place: String) = try {
        GameSaveManager.setLocations(game, folder, place)
    } catch (e: java.io.IOException) {
        throw IllegalArgumentException(plain(e.message, "This folder can't be used."))
    }

    private fun saveWork(c: Context, work: (Shortcut) -> TaskResult): TaskResult = WineLibrary.work(c, key, work)

    /** The engine's messages, where a person can do something with them. */
    private fun plain(error: String?, other: String) = when (error) {
        "No save files to back up" -> "No saves were found. Play the game first, or enter the folder of its saves."
        "The configured save folder does not exist", "The save path is not a folder" -> "The folder of the saves is not there. Check it and try again."
        "Enter a folder inside the C: drive", "The save folder points outside the C: drive" -> "The folder must be on the C: drive, like C:\\users\\xuser\\Documents\\My Game."
        "The backup folder is not writable" -> "Nothing can be saved in this folder. Pick another one."
        "The backup folder is inside the save folder" -> "The folder for the copies is inside the folder of the saves. Pick another one."
        "Set the save folder before restoring this backup" -> "Enter the folder of the saves first."
        else -> other
    }

    // ---- system ----

    private fun game(): List<Setting> {
        val program = WineFiles.program(s)
        val environments = WineLibrary.containers(ctx)
        GameProcess.fresh(ctx, "playtime_stats")   // the game's process writes it
        val stats = GameStatsLoader.load(ctx, s)
        val minutes = stats.playtimeMillis / 60_000
        return listOfNotNull(
            Setting.Text("title", "Name", "", WineLibrary.title(s)) { v ->
                WineLibrary.rename(ctx, key, line(v))
            },
            Setting.Task("program", "Program", program?.let { "${it.name} in ${WineFiles.words(it.parentFile ?: it, s.container)}" } ?: "Not found",
                pick = WineLaunch.locate(key).pick, run = { c, picked, progress -> WineLaunch.locate(key).run.run(c, picked, progress) }),
            Setting.Text("execArgs", "Start with", "Words added to the game's command, like -windowed", s.getExtra("execArgs")) { v -> edit { putExtra("execArgs", line(v).ifEmpty { null }) } },
            choice("lc_all", "Language", "What Windows tells the game. Many games have their own setting too.", languages(ctx), s.container.getLC_ALL().orEmpty()),
            WineSteam.row(ctx, key, s),
            if (environments.size < 2) null else Setting.Choice("environment", "Environment", "The Windows this game runs in. Saves stay in the old one.", environments.map { Option("${it.id}", it.name) }, "${s.container.id}") { v ->
                check(!WineLaunch.isRunning(key)) { "Close the game first." }
                WineLibrary.move(ctx, key, v.toInt())?.let { throw IllegalStateException(it) }
            },
            if (stats.playCount == 0) null else Setting.Info("played", "Time played", "${if (minutes >= 60) "${minutes / 60} h " else ""}${minutes % 60} min, started ${stats.playCount} times"),
        )
    }

    // ---- advanced ----

    private fun details(): List<Setting> = listOfNotNull(
        page("page_directx", "DirectX", "") { directxPage() },
        page("page_graphics", "GPU driver options", "For games with a wrong picture") { graphicsPage() },
        page("page_processor", "Processor", "", if (cross86()) "Cross86" else emulator()) { processorPage() },
        page("page_output", "Picture output", "") { outputPage() },
        page("page_libraries", "Windows libraries", "") { librariesPage() },
        WineAddOns.page(s.container),
        page("page_video", "Videos in games", "") { videoPage() },
        Setting.Text("envVars", "Environment variables", "One on each line, as NAME=value", s.effectiveEnvVars.trim().split(Regex("\\s+")).joinToString("\n"), multiline = true) { v ->
            val text = environment(v)
            edit { variables(this, text) }
        },
        copyPage(),
        Setting.Task("reset", "Back to the standard settings", "The game's name, saves and files stay.", danger = true, confirm = "All settings of this game go back to those of its environment.", run = { c, _, _ ->
            if (WineLaunch.isRunning(key)) TaskResult.failed("Close the game first.") else {
                WineLibrary.edit(c, key) { reset(this) }
                TaskResult.done("Done.")
            }
        }),
    )

    private fun variables(game: Shortcut, text: String) {
        game.putExtra("envVars", text)
        game.putExtra("autoMesaGlVersionOverride", "0")
    }

    private fun variable(game: Shortcut, vararg values: Pair<String, String?>) = variables(game, values.fold(game.effectiveEnvVars) { all, (k, v) -> envPut(all, k, v) })

    /** Without its values the file takes those of its environment when it is read the next time. */
    private fun reset(game: Shortcut) = SETTINGS.forEach { game.putExtra(it, null) }

    private fun copyPage(): Setting? {
        val others = WineLibrary.containers(ctx).flatMap { WineLibrary.shortcuts(ctx, it) }.filter { WineLibrary.key(it) != key }
        if (others.isEmpty()) return null
        return Setting.Page("page_copy", "Copy settings from another game") {
            listOf(advanced("Games", others.map { other ->
                val from = WineLibrary.key(other)
                Setting.Task("copy_$from", WineLibrary.title(other), confirm = "This game gets the picture, speed and control settings of \"${WineLibrary.title(other)}\".", run = { c, _, _ ->
                    val source = WineLibrary.open(c, from)
                    if (source == null) TaskResult.failed("This game is not in the library any more.")
                    else if (WineLaunch.isRunning(key)) TaskResult.failed("Close the game first.")
                    else {
                        WineLibrary.edit(c, key) {
                            ShortcutPresetManager.apply(this, ShortcutPresetManager.effectiveSettings(source), ShortcutPresetManager.allGroups())
                            putExtra(WineDrivers.OWN, source.getExtra(WineDrivers.OWN).ifEmpty { null })
                        }
                        TaskResult.done("Done.")
                    }
                })
            }))
        }
    }

    private fun directxPage(): List<SettingsSection> {
        val dxvk = StringUtils.parseIdentifier(s.getExtra("dxwrapper", s.container.dxWrapper)).contains("dxvk", true)
        val old = directx.choice("ddrawrapper", "DirectX 7 and older", "For games from before about 2001", D7VKManager.getWrapperEntries(ctx).map { Option(it, when (it) {
            "none" -> "Nothing"; "wined3d" -> "WineD3D"; "cnc-ddraw" -> "cnc-ddraw"; "dd7to9" -> "DirectX 7 as 9"; else -> D7VKManager.getWrapperLabel(it) }) }, "wined3d")
        if (!dxvk) return listOf(advanced("WineD3D", listOf(
            directx.choice("renderer", "Draws with", "", listOf(Option("vulkan", "Vulkan"), Option("gl", "OpenGL")), "vulkan"),
            directx.toggle("csmt", "Draw on a thread of its own", "Faster", on = "3", default = true),
            directx.toggle("strict_shader_math", "Exact shader maths", "Slower. Fixes wrong colours in some games"),
            directx.choice("OffscreenRenderingMode", "Hidden pictures are drawn in", "", listOf(Option("fbo", "Memory of their own"), Option("backbuffer", "The screen's memory")), "fbo"),
            directx.choice("videoMemorySize", "Graphics memory the game sees", "", listOf(512, 1024, 2048, 4096, 8192).map { Option("$it", "${if (it < 1024) "$it MB" else "${it / 1024} GB"}") }, "2048"),
            old,
        )))
        val version = directx["version"].ifBlank { DefaultVersion.DXVK }
        val vkd3d = directx["vkd3dVersion"].ifBlank { DefaultVersion.VKD3D }
        val versions = WineComponents.versions(ctx, ContentType.CONTENT_TYPE_DXVK)
        val usable = if (isVkd3dEnabled(vkd3d)) versions.filter(::isDxvkCompatibleWithVkd3d) else versions
        val async = dxvkAsyncMode(version)
        return listOf(
            advanced("DirectX 8 to 11", listOf(
                Setting.Choice("dxvkVersion", "DXVK version", if (usable.size < versions.size) "DirectX 12 needs version 2 or newer. Turn it off to choose an older one." else "Older versions run on older phones.", usable.map { Option(it, it) }, version) { v ->
                    edit { useDxvk(this, v) }
                },
                if (async == DxvkAsyncMode.NONE) null else directx.toggle("async", "Prepare shaders while the game runs", "Less stutter. Things can appear a moment late."),
                if (async == DxvkAsyncMode.GPL_ASYNC) directx.toggle("asyncCache", "Keep the prepared shaders") else null,
                directx.toggle("maxFrameLatency", "Shortest delay", "Fewer frames wait. Can be a little slower."),
                Setting.Toggle("dxvkHud", "Show DXVK's own numbers", "", !envValue(s.effectiveEnvVars, "DXVK_HUD").isNullOrBlank()) { on ->
                    edit { variable(this, "DXVK_HUD" to if (on) "fps,devinfo,gpuload,version" else null) }
                },
            )),
            advanced("DirectX 12", listOf(
                Setting.Choice("vkd3dVersion", "VKD3D version", "", WineComponents.versions(ctx, ContentType.CONTENT_TYPE_VKD3D).map { Option(it, if (it == "None") "Off" else it) }, vkd3d) { v ->
                    val newer = if (isVkd3dEnabled(v) && !isDxvkCompatibleWithVkd3d(version)) versions.firstOrNull(::isDxvkCompatibleWithVkd3d) else null
                    edit {
                        directx.write(this, "vkd3dVersion", v)
                        if (newer != null) useDxvk(this, newer)
                    }
                },
                if (isVkd3dEnabled(vkd3d)) directx.choice("vkd3dLevel", "Feature level", "What the game is told the graphics can do",
                    listOf("12_2", "12_1", "12_0", "11_1", "11_0", "10_1", "10_0", "9_3", "9_2", "9_1").map { Option(it, it.replace('_', '.')) }, "12_1") else null,
            )),
            advanced("Older games", listOf(old)),
        )
    }

    private fun useDxvk(game: Shortcut, version: String) {
        val mode = dxvkAsyncMode(version)
        directx.write(game, "version", version)
        directx.write(game, "async", if (mode == DxvkAsyncMode.NONE) "0" else "1")
        directx.write(game, "asyncCache", if (mode == DxvkAsyncMode.GPL_ASYNC) "1" else "0")
    }

    private fun graphicsPage(): List<SettingsSection> {
        val gl = StringUtils.parseIdentifier(s.getExtra("graphicsDriver", s.container.graphicsDriver)).lowercase(Locale.ROOT)
        val glVersion = s.getExtra("freedrenoVersion", "Bundled").ifEmpty { "Bundled" }
        val turnip = isTurnipDriver(WineDrivers.versionOf(ctx, s.getExtra("graphicsDriverConfig")))
        val vars = s.effectiveEnvVars
        val debug = envValue(vars, "TU_DEBUG").orEmpty().split(',').map { it.lowercase(Locale.ROOT) }
        val mode = when {
            envValue(vars, "TU_AUTOTUNE_ALGO").equals("profiled", true) -> "profiled"
            "gmem" in debug -> "gmem"
            "sysmem" in debug -> "sysmem"
            else -> OFF
        }
        val cards = runCatching {
            val all = JSONArray(FileUtils.readString(ctx, "gpu_cards.json"))
            (0 until all.length()).mapNotNull { all.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }.distinct()
        }.getOrDefault(emptyList())
        return listOf(
            advanced("Vulkan", listOf(
                graphics.choice("vulkanVersion", "Vulkan version", "", listOf("1.3", "1.2", "1.1").map { Option(it, it) }, "1.3"),
                graphics.choice("gpuName", "GPU the game sees", "Some games want to see a known card.", listOf(Option("Device", "The phone's own")) + cards.map { Option(it, it) }, "Device"),
                graphics.choice("maxDeviceMemory", "Graphics memory the game sees", "", listOf(Option("0", "Automatic")) +
                    listOf(512, 1024, 2048, 4096, 8192, 12288, 16384).map { Option("$it", if (it < 1024) "$it MB" else "${it / 1024} GB") }, "0"),
                graphics.choice("presentMode", "Order of the frames", "", listOf(Option("mailbox", "Newest first", "Least delay"), Option("fifo", "One after the other", "Steadiest"),
                    Option("immediate", "At once", "Can tear"), Option("relaxed", "One after the other, late ones at once")), "mailbox"),
                graphics.toggle("syncFrame", "Wait for each frame", "Fixes flicker in some games. Slower"),
                graphics.toggle("disablePresentWait", "Do not wait for the screen"),
                if (turnip) Setting.Choice("renderingMode", "Turnip draws in", "", listOf(Option(OFF, "Automatic"), Option("sysmem", "The phone's memory"), Option("gmem", "The GPU's memory"), Option("profiled", "What it measures to be faster")), mode) { v ->
                    val flags = debug.filter { it.isNotEmpty() && it != "sysmem" && it != "gmem" } + listOfNotNull(v.takeIf { it == "sysmem" || it == "gmem" })
                    edit { variable(this, "TU_DEBUG" to flags.joinToString(","), "TU_AUTOTUNE_ALGO" to v.takeIf { it == "profiled" }) }
                } else null,
                Setting.Text("blacklistedExtensions", "Vulkan extensions to hide", "Names with a comma between them", graphics["blacklistedExtensions"].replace(",", ", ")) { v ->
                    val names = line(v).split(Regex("[,\\s]+")).filter(String::isNotEmpty)
                    require(names.all { Regex("\\w+").matches(it) }) { "Write the names with a comma between them, like VK_KHR_maintenance4." }
                    edit { graphics.write(this, "blacklistedExtensions", names.joinToString(",")) }
                },
            )),
            advanced("Textures", listOf(
                graphics.choice("bcnEmulation", "PC textures are converted", "Phones often can't read them.", listOf(Option("auto", "Automatic"), Option("none", "Never"), Option("partial", "Only what the phone lacks"), Option("full", "Always")), "auto"),
                graphics.choice("bcnEmulationType", "Converted by", "", listOf(Option("compute", "The GPU", "Faster"), Option("software", "The processor", "Slower, exact")), "compute"),
                graphics.toggle("bcnEmulationCache", "Keep converted textures", "Loads faster. Needs storage"),
                graphics.choice("resourceType", "Memory for pictures", "", listOf(Option("auto", "Automatic"), Option("dmabuf", "dma-buf"), Option("ahb", "Android buffers"), Option("opaque", "Opaque")), "auto"),
            )),
            advanced("OpenGL", listOf(
                Setting.Choice("graphicsDriver", "OpenGL driver", "", listOf(Option("wrapper", "Zink", "Draws through Vulkan"), Option("freedreno", "Freedreno", "For Adreno graphics"), Option("gladio", "Gladio", "Draws with the phone's own OpenGL ES")), gl) { v -> edit { putExtra("graphicsDriver", v) } },
                if (gl == "freedreno") choice("freedrenoVersion", "Freedreno version", "", OpenGLDriverManager(ctx).versionLabels(glVersion).map { Option(it.key, it.value) }, "Bundled") else null,
                if (gl == "gladio") s.getExtra("gladioVersion", "Bundled").ifEmpty { "Bundled" }.let { now ->
                    choice("gladioVersion", "Gladio version", "", GladioPackageManager(ctx).versionLabels(now).map { Option(it.key, if (it.key == "Bundled") "Comes with the app" else it.value) }, "Bundled")
                } else null,
            )),
        )
    }

    private fun processorPage(): List<SettingsSection> {
        val now = if (cross86()) "Cross86" else emulator()
        val fexVersions = WineComponents.versions(ctx, ContentType.CONTENT_TYPE_FEXCORE).filter { WineCross86.isIt(it) == (now == "Cross86") }.map { Option(it, it) }
        val boxVersions = WineComponents.versions(ctx, if (arm64) ContentType.CONTENT_TYPE_WOWBOX64 else ContentType.CONTENT_TYPE_BOX64).map { Option(it, it) }
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val used = s.getExtra("cpuList", s.container.getCPUList(true)).split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
        return listOf(
            advanced("Program code", listOf(
                if (arm64) Setting.Choice("emulator", "Runs with", "Try another one when a game does not start.",
                    listOf(Option("FEXCore", "FEXCore"), Option("Box64", "Box64"), Option("Cross86", "Cross86", "New. Slower in the first minutes of a game")), now) { v -> edit { runWith(this, v) } } else null,
                if (!arm64) null else if (now == "Cross86") { if (fexVersions.size < 2) null else choice("fexcoreVersion", "Cross86 version", "", fexVersions, WineCross86.VERSION) }
                else choice("fexcoreVersion", "FEXCore version", "Runs 64-bit programs in any case", fexVersions, s.container.fexCoreVersion.orEmpty()),
                if (now == "Box64") choice("box64Version", "Box64 version", "", boxVersions, s.container.box64Version.orEmpty()) else null,
                if (arm64) Setting.Choice("forceSsbs", "Memory order fix for new processors", "Faster on some of them", listOf(Option("", "As its environment", if (s.container.isForceSsbs) "On" else "Off"), Option("1", "On"), Option("0", "Off")), s.getExtra("forceSsbs")) { v ->
                    edit { putExtra("forceSsbs", v.ifEmpty { null }) }
                } else null,
            )),
            advanced("Processor cores for the game", (0 until cores).map { core ->
                Setting.Toggle("core_$core", "Core ${core + 1}", "", core in used) { on ->
                    val next = if (on) used + core else used - core
                    check(next.isNotEmpty()) { "The game needs at least one core." }
                    edit { putExtra("cpuList", next.sorted().joinToString(",")) }
                }
            } + toggle("syncCpuTopology", "Tell Windows only about these cores", "", s.container.isSyncCpuTopology), "The last ones are usually the fastest."),
            advanced("Heat", listOf(
                Setting.Toggle(WineThreads.ALWAYS, "Fastest cores only when needed", "May keep the phone cooler in a heavy game that holds its frame limit without them. Try it: not every game shows a difference.", WineThreads.wanted(s)) { on ->
                    edit { putExtra(WineThreads.ALWAYS, if (on) "0" else null) }
                },
            )),
        )
    }

    private fun outputPage(): List<SettingsSection> = listOf(
        advanced("Picture output", listOf(
            Setting.Choice("output", "Drawn with", "", listOf(Option("Vulkan", "Vulkan", "Has the most choices"), Option("EGL", "OpenGL ES", "Simple. For older phones"), Option("DisplayX", "Direct", "Straight to the phone's screen")), output) { v ->
                edit {
                    rendererNative = v == "EGL"
                    useDisplayX = v == "DisplayX"
                    surfaceFormat = if (v == "DisplayX") "rgba8" else "bgra8"
                    if (!filters(v, rendererFilterMode)) rendererFilterMode = 0
                }
            },
            Setting.Choice("surfaceFormat", "Order of the colours", "Change it when red and blue are swapped.", listOf(Option("rgba8", "Red, green, blue"), Option("bgra8", "Blue, green, red")), s.surfaceFormat) { v -> edit { surfaceFormat = v } },
            Setting.Text("customSize", "Another resolution", "Width and height, like 1600x720", normalizeResolution(s.getExtra("screenSize", s.container.screenSize))) { v ->
                val size = requireNotNull(resolution(v)) { "Write the width and height in pixels, like 1600x720." }
                edit { putExtra("screenSize", size) }
            },
            choice("displayServer", "Window system", "", listOf(Option("native", "Fast"), Option("java", "Compatible", "Slower. For games that show nothing")), "native"),
        )),
        if (output == "DisplayX") advanced("Direct output", listOf(
            Setting.Toggle("trueDisplayX", "Straight to the screen", "Skips one more step", s.trueDisplayX) { on -> edit { trueDisplayX = on } },
            Setting.Toggle("displayXPerformanceMode", "Performance mode", "", s.displayXPerformanceMode) { on -> edit { displayXPerformanceMode = on } },
            Setting.Toggle("displayXPresentAtRefreshRate", "Keep to the screen's rhythm", "", s.displayXPresentAtRefreshRate) { on -> edit { displayXPresentAtRefreshRate = on } },
            Setting.Choice("displayXPresentMode", "Order of the frames", "", listOf(Option("auto", "Automatic"), Option("mailbox", "Newest first"), Option("fifo", "One after the other")), s.displayXPresentMode) { v -> edit { displayXPresentMode = v } },
            if (s.trueDisplayX) Setting.Choice("displayXDynamicRange", "Brightness range", "", listOf(Option("sdr", "Standard"), Option("hdr", "HDR")), s.displayXDynamicRange) { v -> edit { displayXDynamicRange = v } } else null,
        )) else advanced("Frames", listOf(
            if (output == "Vulkan" && s.getExtra("displayServer", "native") != "java") toggle(VulkanPacer.EXTRA_ENABLED, "Even spacing", "Keeps the frames of a game with a limit equally far apart", off = "0") else null,
            if (output == "EGL") null else Setting.Choice("rendererPresentMode", "Order of the frames", "", listOf(Option("mailbox", "Newest first", "Least delay"), Option("fifo", "One after the other", "Steadiest"), Option("immediate", "At once", "Can tear")), s.rendererPresentMode) { v -> edit { rendererPresentMode = v } },
            if (output == "EGL") null else Setting.Choice("rendererDriverId", "Driver for the output", "", listOf(Option("", "Automatic"), Option("system", "The phone's own driver")) + WineDrivers.list(ctx).map { Option(it.id, it.name, it.version) }, s.rendererDriverId) { v -> edit { rendererDriverId = v } },
        )),
    ).filter { it.items.isNotEmpty() }

    private fun librariesPage(): List<SettingsSection> {
        val raw = s.getExtra("wincomponents", s.container.winComponents)
        val now = LIBRARIES.keys.associateWith { readConfig(raw, it, ',').ifEmpty { "0" } }
        return listOf(advanced("Windows libraries", LIBRARIES.map { (name, title) ->
            Setting.Choice("wincomponents.$name", title, "", listOf(Option("0", "Wine's own"), Option("1", "Microsoft's")), now.getValue(name)) { v ->
                edit { putExtra("wincomponents", LIBRARIES.keys.joinToString(",") { "$it=${if (it == name) v else now.getValue(it)}" }) }
            }
        }))
    }

    private fun videoPage(): List<SettingsSection> = listOf(advanced("Videos in games", listOf(
        Setting.Choice("builtinDecoder", "Videos are played by", "Try the other one when a game stops at a video.", listOf(Option("gstreamer", "GStreamer"), Option("ffmpeg", "FFmpeg")), s.builtinDecoder) { v -> edit { builtinDecoder = v } },
        Setting.Toggle("softwareDecoding", "Decode with the processor", "Slower. Fixes green or black videos", s.softwareDecoding) { on -> edit { softwareDecoding = on } },
    )))
}

private val LIBRARIES = linkedMapOf(
    "direct3d" to "Direct3D", "directsound" to "DirectSound", "directmusic" to "DirectMusic", "directshow" to "DirectShow",
    "directplay" to "DirectPlay", "xaudio" to "XAudio", "vcrun2010" to "Visual C++ 2010",
)

/** Everything in a game's file that is a setting: not its name, picture, saves or times. */
private val SETTINGS = listOf(
    "gameSettingsSnapshot", WineDrivers.OWN, "screenSize", "graphicsDriver", "graphicsDriverConfig", "dxwrapper", "dxwrapperConfig", "emulator", "fexcoreVersion",
    "fexcorePreset", "box64Version", "box64Preset", "audioDriver", "builtinDecoder", "softwareDecoding", "wincomponents", "lc_all", "midiSoundFont", "cpuList",
    "syncCpuTopology", "inputType", "exclusiveXInput", "disableXinput", "startupSelection", "fullscreenStretched", "hudMode", "aspectFrameMode", "displayServer",
    "freedrenoVersion", "renderer", "rendererNative", "useDisplayX", "surfaceFormat", "trueDisplayX", "displayXPerformanceMode", "displayXPresentAtRefreshRate",
    "displayXPresentMode", "displayXDynamicRange", "displayXPrecisePresentation", "rendererPresentMode", "rendererDriverId", "rendererDriver", "rendererFilterMode",
    "graphicsFilterMode", "rendererSwapRB", "graphicsSharpness", "graphicsPostFXMode", "graphicsColorMode", "frameGenEngine", "frameGen", "frameGenMultiplier",
    "frameGenTargetRate", "frameGenFlowScale", "alsaAudioApi", "alsaBufferSize", "pulseLatencyMs", "nativeFpsLimit", "nativeFpsLimiterEnabled", "graphicsFpsPreset",
    "envVars", "autoMesaGlVersionOverride", "forceSsbs", "sharpnessEffect", "sharpnessLevel", "sharpnessDenoise", TouchButtons.MODE, TouchButtons.LAYOUT, "enableRelativeMouse",
    "gladioVersion", "performanceBoost", VulkanPacer.EXTRA_ENABLED, "screenEffects", "disableMouse", "hideCursor", "simTouchScreen", "execArgs", "blacklistedExtensions", WineCool.CHOICE, WineCool.BEFORE, WineThreads.ALWAYS,
)
