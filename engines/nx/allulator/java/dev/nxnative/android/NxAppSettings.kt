package dev.nxnative.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.allulator.core.FilePick
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException

/** What holds for every Switch 2 game: nx's Settings page, sorted into Allulator's. */
internal object NxAppSettings {
    private const val FOR = "For Switch 2 games"

    val SIDE_BARS = arrayOf("Black", "Pattern", "Button guide", "Live numbers")
    val TOUCH = arrayOf("When no controller is connected", "Always", "Never")
    val PAD_OPEN = arrayOf("Home, or − and + held", "Home", "− and + held", "Off")
    val XBOX = arrayOf("Off", "Swap the labels", "Swap X and Y labels, and the A and B buttons")

    fun sections(ctx: Context): List<SettingsSection> = listOfNotNull(
        overlay(ctx),
        sharper(ctx),
        performance(ctx),
        touch(ctx),
        controller(ctx),
        NxSaves.section(ctx),
        SettingsSection(Topic.STORAGE, "Clean up", listOf(Setting.Page("nx.storage", "Files of Switch 2 games", "Old shaders, logs and leftovers. Never saves or your own game files") { NxStorage.sections(it) })),
        checks(),
        advanced(ctx),
    )

    // ---- Picture ----

    private fun overlay(ctx: Context): SettingsSection {
        val p = Prefs.of(ctx)
        val rows = mutableListOf<Setting>()
        rows += NxRows.switch(
            "nx.overlay", "Numbers over the game", "$FOR. The menu in the game changes it too", NxRows.shared(NxRows.onOff(SharedDefaults.overlay(ctx))), if (p.contains("overlay")) Prefs.overlay(ctx) else null,
        ) { if (it == null) p.edit().remove("overlay").commit() else Prefs.overlay(ctx, it) }
        if (Prefs.overlay(ctx)) {
            rows += Setting.Choice("nx.hud", "What they show", FOR, listOf(Option("0", "Frame rate"), Option("1", "A bit more"), Option("2", "Everything")), Overlay.style(p).toString()) { p.edit().putInt("hud_style", it.toInt()).commit() }
            rows += Setting.Range("nx.hud.size", "Size of the numbers", FOR, 50, 150, 10, p.getInt("hud_size_pct", 70), "%") { p.edit().putInt("hud_size_pct", it).commit() }
            rows += Setting.Range("nx.hud.opacity", "Strength of the numbers", "$FOR. Lower lets the game shine through", 10, 100, 10, Overlay.opacity(p), "%") { p.edit().putInt("hud_opacity_pct", it).commit() }
        }
        rows += Setting.Choice(
            "nx.hud.shaders", "Shaders being built", "$FOR. A small count at the top while a game makes shaders it lacks",
            listOf(Option("0", "Off"), Option("1", "Only the number"), Option("2", "Number and text")), Prefs.layerLabel(ctx).toString(),
        ) { Prefs.layerLabel(ctx, it.toInt()) }
        return SettingsSection(Topic.PICTURE, "Numbers over the game", rows)
    }

    private fun sharper(ctx: Context): SettingsSection {
        val rows = mutableListOf<Setting>()
        val names = Tx.arr(R.array.arr_upscaler_modes)
        rows += Setting.Choice("nx.upscaler.all", "Upscaling", "$FOR without their own choice", names.mapIndexed { i, n -> NxRows.named(i.toString(), n) }, GameUpscaler.mode(ctx).toString()) { GameUpscaler.modeDefault(ctx, it.toInt()) }
        if (GameUpscaler.mode(ctx) == GameUpscaler.MODE_FSR) {
            val sharps = Tx.arr(R.array.arr_fsr_sharp)
            rows += Setting.Choice("nx.sharp.all", "Sharpness", FOR, sharps.mapIndexed { i, n -> Option(i.toString(), n) }, GameUpscaler.sharpIndex(GameUpscaler.sharp(ctx)).toString()) { GameUpscaler.sharpDefault(ctx, GameUpscaler.SHARPS[it.toInt()]) }
        }
        return SettingsSection(Topic.PICTURE, "Sharper picture", rows)
    }

    // ---- Performance ----

    private fun performance(ctx: Context) = SettingsSection(Topic.PERFORMANCE, "Speed", listOfNotNull(
        frameGeneration(ctx, FOR),
        Setting.Toggle("nx.pin.all", "Only the fast processor cores", "$FOR. Can make them more even. The phone gets warmer", Prefs.pinThreads(ctx)) { Prefs.pinThreadsDefault(ctx, it) },
    ))

    fun frameGeneration(ctx: Context, note: String): Setting? = if (!BuildConfig.NX_LSFG) null else Setting.Page(
        "nx.fg", "Frame generation", "Adds frames between the game's own. $note", if (!Lsfg.on(ctx)) "Off" else if (Lsfg.zero(ctx) || Lsfg.available(ctx)) "On" else "Needs Lossless.dll",
    ) { frameGenerationPage(it) }

    /** Lsfg.rows, with the same conditions */
    private fun frameGenerationPage(ctx: Context): List<SettingsSection> {
        val p = Prefs.of(ctx)
        val zero = Lsfg.zero(ctx)
        val on = Lsfg.on(ctx)
        val dll = Lsfg.find(ctx) != null
        val main = mutableListOf<Setting>()
        main += Setting.Toggle("nx.fg.on", "Frame generation", "Smoother movement, a little more delay and heat", on) { p.edit().putBoolean("lsfg", it).commit() }
        main += Setting.Choice(
            "nx.fg.engine", "Made by", "", listOf(Option("lsfg", "Lossless Scaling", "Needs your own Lossless.dll"), Option("zero", "ZeroFG", "Needs no other file")), if (zero) "zero" else "lsfg",
        ) { p.edit().putBoolean("zerofg", it == "zero").commit() }
        if (!zero) main += Setting.Task(
            "nx.fg.dll", if (dll) "Replace Lossless.dll" else "Add Lossless.dll", "Your own file from the program Lossless Scaling", if (dll) "Added" else "Missing", pick = FilePick("Pick Lossless.dll", false, listOf(".dll")),
        ) { c, input, _ ->
            val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
            if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            if (!from.name.equals("Lossless.dll", true)) return@Task TaskResult.failed("Pick the file named Lossless.dll.")   // a wrong pick would replace a good copy
            val why = Lsfg.install(c, Uri.fromFile(from))
            if (why == null) TaskResult.done("Lossless.dll is added.") else TaskResult.failed("This file cannot be used: $why")
        }
        val out = mutableListOf(SettingsSection(Topic.PERFORMANCE, "Frame generation", main, "The same for every Switch 2 game. It can also be changed in the menu of a running game."))
        if (!on || !zero && !dll) return out

        val rows = mutableListOf<Setting>()
        val target = Lsfg.target(ctx)
        val hz = Lsfg.maxHz(ctx)
        val screen = if (hz > 0) "Your screen shows up to $hz" else ""
        if (!zero) rows += Setting.Choice("nx.fg.target", "Aim for", screen, Lsfg.targets(ctx).map { if (it == 0) Option("0", "A fixed number of frames") else Option(it.toString(), "$it fps") }, target.toString()) { p.edit().putInt("lsfg_target", it.toInt()).commit() }
        if (zero || target == 0) rows += Setting.Choice(
            "nx.fg.mult", "Frames shown for each frame of the game", if (zero) screen else "", Lsfg.multipliers(ctx).map { Option(it.toString(), it.toString()) }, Lsfg.multiplier(ctx).toString(),
        ) { p.edit().putInt(if (zero) "zero_mult" else "lsfg_mult", it.toInt()).commit() }
        if (zero) {
            rows += Setting.Toggle("nx.fg.pacer", "Even timing", "Shows the added frames in step with the screen. Can add delay", Lsfg.pacer(ctx)) { p.edit().putBoolean("zeropacer", it).commit() }
        } else {
            rows += Setting.Choice("nx.fg.quality", "Quality", "", listOf(Option("fast", "Fast"), Option("best", "Better", "Takes about four times as much of the graphics chip")), if (Lsfg.quality(ctx)) "best" else "fast") { p.edit().putBoolean("lsfg_quality", it == "best").commit() }
            rows += Setting.Choice("nx.fg.flow", "Accuracy", "Higher has fewer errors around things that move, and is slower", Lsfg.FLOWS.map { Option(it.toString(), "$it%") }, Lsfg.flow(ctx).toString()) { p.edit().putInt("lsfg_flow", it.toInt()).commit() }
            if (hasNpu(ctx)) {
                val npu = p.getBoolean("lsfg_npu", false)
                rows += Setting.Toggle("nx.fg.npu", "Use the AI processor", "Only with 2 frames and Fast. Still being tested, can add delay", npu) { p.edit().putBoolean("lsfg_npu", it).commit() }
                if (npu && target == 0 && Lsfg.multiplier(ctx) == 2 && !Lsfg.quality(ctx)) rows += Setting.Toggle("nx.fg.hud", "Keep text and bars steady", "", p.getBoolean("lsfg_bacteria", false)) { p.edit().putBoolean("lsfg_bacteria", it).commit() }
            }
        }
        out += SettingsSection(Topic.PERFORMANCE, "Quality and timing", rows)
        return out
    }

    private fun hasNpu(ctx: Context) = try {
        ctx.assets.open("lsfg/libthorflow_skel.so").close()
        true
    } catch (e: IOException) {
        false
    }

    // ---- Controls ----

    private fun touch(ctx: Context) = SettingsSection(Topic.CONTROLS, "Touch controls", listOf(
        Setting.Choice("nx.touch.all", "On-screen controls", FOR, TOUCH.mapIndexed { i, n -> Option(i.toString(), n) }, TouchControls.mode(ctx).toString()) { TouchControls.mode(ctx, it.toInt()) },
        Setting.Choice(
            "nx.touch.kind", "Kind of on-screen controls", FOR, listOf(Option("mobile", "Like a phone game", "Swipe beside the buttons to look around"), Option("pad", "Like a controller", "With two sticks")),
            if (TouchControls.mobile(ctx)) "mobile" else "pad",
        ) { TouchControls.mobile(ctx, it == "mobile") },
        Setting.Toggle("nx.touch.button", "Button to hide them", "$FOR. A small one at the top of the screen", TouchControls.toggleButton(ctx)) { TouchControls.toggleButton(ctx, it) },
        Setting.Choice("nx.rotation.all", "Screen rotation", FOR, listOf(Option("fixed", NxGameSettings.rotation(false)), Option("auto", NxGameSettings.rotation(true))), if (Prefs.rotationAuto(ctx)) "auto" else "fixed") { Prefs.rotationAuto(ctx, it == "auto") },
    ))

    private fun controller(ctx: Context) = SettingsSection(Topic.CONTROLS, "Controller", listOf(
        Setting.Action("nx.padmap.all", "Buttons", "$FOR. Which button of the controller is which button in the game", PadMap.summary(Prefs.padMap(ctx))) { PadMapUi.forDefault(it) {} },
        Setting.Choice("nx.xbox.all", "Xbox buttons", "$FOR. For controllers with A and B, X and Y the other way round", XBOX.mapIndexed { i, n -> Option(i.toString(), n) }, Prefs.xboxButtons(ctx).toString()) { Prefs.xboxButtonsDefault(ctx, it.toInt()) },
        Setting.Toggle("nx.rumble.all", "Vibration", "$FOR. On the controller, or on the phone without one", Prefs.rumble(ctx)) { Prefs.rumbleDefault(ctx, it) },
        Setting.Choice("nx.panelpad.all", "Open the menu in a game", "$FOR, with a controller", PAD_OPEN.mapIndexed { i, n -> Option(i.toString(), n) }, Prefs.panelPad(ctx).toString()) { Prefs.panelPad(ctx, it.toInt()) },
    ))

    // ---- System ----

    private fun checks() = SettingsSection(Topic.SYSTEM, "Checks", listOf(
        Setting.Action("nx.readiness", "Can this phone run Switch 2 games?", "Looks at the graphics chip, its driver, the memory and the free space") { it.startActivity(Intent(it, ReadinessActivity::class.java)) },
        Setting.Action("nx.selftest", "Test the graphics chip", "Colours for ten seconds, then the result. Needs no game") { it.startActivity(Intent(it, SelftestActivity::class.java)) },
    ))

    private fun advanced(ctx: Context) = SettingsSection(Topic.ADVANCED, "For testing", listOfNotNull(
        Setting.Toggle("nx.startlog", "Show the start log", "$FOR. Text over the black screen until the game draws. It is always kept in a file too", Prefs.startupLog(ctx)) { Prefs.startupLog(ctx, it) },
        NxGameSettings.switchesPage(ctx, null),
        shareLog(ctx, null, "nx.log.all", "Share the last log", "What the last Switch 2 game wrote, to send with a report"),
    ))

    /** null while there is no log yet */
    fun shareLog(ctx: Context, id: String?, key: String, title: String, note: String): Setting? {
        val log = LogProvider.newest(ctx, id) ?: return null
        return Setting.Action(key, title, note) {
            val uri = LogProvider.uri(it, log)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, log.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(null, uri)   // the grant reaches the app that is picked
            it.startActivity(Intent.createChooser(send, title))
        }
    }
}
