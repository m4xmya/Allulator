package dev.nxnative.android

import android.content.ClipData
import android.content.Context
import android.content.Intent
import com.allulator.core.ActivityAction
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.core.oneForEachTopic
import java.io.File
import java.io.IOException

/** What holds for every Switch 2 game: nx's Settings page, sorted into Allulator's. */
internal object NxAppSettings {

    val SIDE_BARS = arrayOf("Black", "Pattern", "Button guide", "Live numbers")
    val TOUCH = arrayOf("Auto", "Always", "Never")
    const val TOUCH_NOTE = "Auto: when no controller is connected."
    const val CAP = "FPS limit"
    const val ADDED = "Added frames"
    const val ENLARGE = "Enlarge the picture with"
    const val TOUCH_TITLE = "Buttons on the screen"
    private val KINDS = listOf("auto", "pad", "mobile")   // TouchControls.KIND_*

    /** The first row of the controller's section, here and on a game's page. @param shared the option to follow the setting for all games. @param map the button map in use */
    fun buttons(key: String, about: String, map: String, shared: Option?, value: Int?, set: (Int?) -> Unit) = Setting.Choice(
        key, PadButtons.TITLE,
        about + (if (map.isEmpty()) "Which button is A, B, X and Y." else PadButtons.MAPPED) + (if (PadButtons.xboxConnected()) " " + PadButtons.XBOX else ""),
        listOfNotNull(shared) + PadButtons.ORDER.map { Option(it.toString(), PadButtons.name(it), PadButtons.note(it)) }, value?.toString() ?: "",
    ) { set(it.toIntOrNull()) }

    fun clearMap(key: String, clear: (Context) -> Unit) = Setting.Task(key, "Clear your button map", "Then \"${PadButtons.TITLE}\" decides again") { c, _, _ ->
        clear(c)
        TaskResult.done("Your button map is cleared.")
    }

    fun sections(ctx: Context): List<SettingsSection> = listOfNotNull(
        overlay(ctx),
        sharper(ctx),
        performance(ctx),
        preparing(ctx),
        controller(ctx),
        touch(ctx),
        sound(ctx),
        NxSaves.section(ctx),
        NxPlayers.section(ctx),
        SettingsSection(Topic.STORAGE, "", listOf(NxFolders.page(ctx))),
        SettingsSection(Topic.STORAGE, "", listOf(Setting.Page("nx.storage", "Old shaders, logs and leftovers") { NxStorage.sections(it) })),
        checks(),
        advanced(ctx),
    ).oneForEachTopic("Switch 2 games")

    /** The rows that the menu of the running game [id] has too (NxMenu), by their keys: the ones a game has no own values for */
    fun inGame(ctx: Context, id: String): Map<String, Setting> = (look(ctx, id) + touch(ctx).items).associateBy { it.key }

    // ---- Picture ----

    val HUD = arrayOf("Frame rate", "A bit more", "Everything")
    val BUILDING = arrayOf("Off", "Only the number", "Number and text")

    /** Size and strength of the numbers, the same in every game. @param id the game whose numbers show, null: the setting for all */
    private fun look(ctx: Context, id: String?): List<Setting> {
        if (!Prefs.overlay(ctx, id) && !Prefs.showBuildVersion(ctx, id)) return emptyList()   // the label has the same size and strength
        val p = Prefs.of(ctx)
        return listOf(
            Setting.Range("nx.hud.size", "Overlay size", "", 50, 150, 10, p.getInt("hud_size_pct", 70), "%") { p.edit().putInt("hud_size_pct", it).commit() },
            Setting.Range("nx.hud.opacity", "Overlay opacity", "", 10, 100, 10, Overlay.opacity(p), "%") { p.edit().putInt("hud_opacity_pct", it).commit() },
        )
    }

    private fun overlay(ctx: Context): SettingsSection {
        val p = Prefs.of(ctx)
        val rows = mutableListOf<Setting>()
        // The row for every game stands on the same page, and each game has its own. This one is only for who had set it apart for the Switch
        if (p.contains("overlay")) rows += NxRows.switch(
            "nx.overlay", "Performance overlay", "", NxRows.shared(NxRows.onOff(SharedDefaults.overlay(ctx))), Prefs.overlay(ctx),
        ) { if (it == null) p.edit().remove("overlay").commit() else Prefs.overlay(ctx, it) }
        if (Prefs.overlay(ctx)) {
            rows += Setting.Choice("nx.hud", "What it shows", "", HUD.mapIndexed { i, n -> Option("$i", n) }, Overlay.style(p).toString()) { p.edit().putInt("hud_style", it.toInt()).commit() }
        }
        rows += look(ctx, null)
        rows += Setting.Toggle("nx.hud.tag", "The words SWITCH 2 at the top", "", Prefs.showBuildVersion(ctx)) { p.edit().putBoolean("overlay_tag", it).commit() }
        rows += Setting.Choice(
            "nx.hud.shaders", "Shaders being built", "A small count at the top while a game makes shaders it lacks",
            BUILDING.mapIndexed { i, n -> Option("$i", n) }, Prefs.layerLabel(ctx).toString(),
        ) { Prefs.layerLabel(ctx, it.toInt()) }
        return SettingsSection(Topic.PICTURE, "", rows)
    }

    private fun sharper(ctx: Context): SettingsSection {
        val rows = mutableListOf<Setting>()
        val names = Tx.arr(R.array.arr_upscaler_modes)
        rows += Setting.Choice("nx.upscaler.all", ENLARGE, "", names.mapIndexed { i, n -> NxRows.named(i.toString(), n) }, GameUpscaler.mode(ctx).toString()) { GameUpscaler.modeDefault(ctx, it.toInt()) }
        if (GameUpscaler.mode(ctx) == GameUpscaler.MODE_FSR) {
            val sharps = Tx.arr(R.array.arr_fsr_sharp)
            rows += Setting.Choice("nx.sharp.all", "Sharpness", "", sharps.mapIndexed { i, n -> Option(i.toString(), n) }, GameUpscaler.sharpIndex(GameUpscaler.sharp(ctx)).toString()) { GameUpscaler.sharpDefault(ctx, GameUpscaler.SHARPS[it.toInt()]) }
        }
        return SettingsSection(Topic.PICTURE, "", rows)
    }

    // ---- Performance ----

    private fun performance(ctx: Context) = SettingsSection(Topic.PERFORMANCE, "", listOfNotNull(
        frameGeneration(ctx, null),
        Setting.Toggle("nx.pin.all", "Only the fast processor cores", "Can make games more even. The phone gets warmer", Prefs.pinThreads(ctx)) { Prefs.pinThreadsDefault(ctx, it) },
    ))

    private fun preparing(ctx: Context) = SettingsSection(Topic.PERFORMANCE, "", listOf(
        Setting.Toggle(
            "nx.prepare.auto", "Prepare by itself",
            "Goes on where it was cut off, and makes shaders that are missing after an update. Only while Allulator is open", NxAuto.on(ctx),
        ) { NxAuto.on(ctx, it) },
    ))

    /** @param id the game whose page it is, null: the setting for all */
    fun frameGeneration(ctx: Context, id: String?): Setting? = if (!BuildConfig.NX_LSFG) null else Setting.Page(
        "nx.fg", ADDED, if (id == null) "" else if (Lsfg.own(ctx, id)) "Only for this game" else "The same as in every Switch 2 game",
        if (!Lsfg.on(ctx, id)) "Off" else if (Lsfg.zero(ctx, id) || Lsfg.nativeFg(ctx, id) || Lsfg.available(ctx)) "On" else "Needs Lossless.dll",
    ) { frameGenerationPage(it, id) }

    /** The game starts with the values it has now, all of them, so that a change of the setting for all does not reach it */
    private fun ownFrames(ctx: Context, id: String) {
        val p = Prefs.of(ctx)
        val e = p.edit()
        for ((k, v) in p.all) if (k in Lsfg.KEYS) when (v) {
            is Boolean -> e.putBoolean(OwnSetting.key(k, id), v)
            is Int -> e.putInt(OwnSetting.key(k, id), v)
        }
        e.putBoolean(OwnSetting.key("lsfg", id), Lsfg.on(ctx)).commit()
    }

    /** Lsfg.rows, with the same conditions. While a game has no values of its own, its page changes the ones for all */
    private fun frameGenerationPage(ctx: Context, id: String?): List<SettingsSection> {
        val p = Prefs.of(ctx)
        val at = id?.takeIf { Lsfg.own(ctx, it) }
        fun k(key: String) = OwnSetting.key(key, at)
        val zero = Lsfg.zero(ctx, at)
        val built = Lsfg.nativeFg(ctx, at)
        val on = Lsfg.on(ctx, at)
        val dll = Lsfg.find(ctx) != null
        val main = mutableListOf<Setting>()
        if (id != null) main += Setting.Toggle("nx.fg.own", "Set it for this game alone", "Off: the same in every Switch 2 game, also what you change here", at != null) { if (it) ownFrames(ctx, id) else Lsfg.ownClear(ctx, id) }
        main += Setting.Toggle("nx.fg.on", ADDED, "Smoother, with a little more delay and heat", on) { p.edit().putBoolean(k("lsfg"), it).commit() }
        main += Setting.Choice(
            "nx.fg.engine", "Made by", "",
            listOf(
                Option("lsfg", "Lossless Scaling", "Needs your own Lossless.dll"), Option("zero", "ZeroFG", "Needs no other file"),
                Option("native", "The game's own movement", "Needs no other file. Only Fire Emblem: Fortune's Weave and Xenoblade Chronicles 3 have it so far, the others use Lossless Scaling"),
            ),
            if (built) "native" else if (zero) "zero" else "lsfg",
        ) { p.edit().putBoolean(k("zerofg"), it == "zero").putInt(k(FgChoice.KEY), if (it == "native") FgChoice.NATIVE else FgChoice.LSFG).commit() }
        if (!zero && !dll) main += Setting.Info("nx.fg.dll", "Lossless.dll", if (built) "Missing. Only games without their own movement need it" else "Missing. Add it in Settings, under Performance")
        val out = mutableListOf(SettingsSection(Topic.PERFORMANCE, "Frame generation", main))
        if (!on || !zero && !dll) return out

        val rows = mutableListOf<Setting>()
        val target = Lsfg.target(ctx, at)
        val hz = Lsfg.maxHz(ctx)
        val screen = if (hz > 0) "Your screen shows up to $hz" else ""
        if (!zero) rows += Setting.Choice("nx.fg.target", "Aim for", screen, Lsfg.targets(ctx).map { if (it == 0) Option("0", "A fixed number of frames") else Option(it.toString(), "$it fps") }, target.toString()) { p.edit().putInt(k("lsfg_target"), it.toInt()).commit() }
        if (zero || target == 0) rows += Setting.Choice(
            "nx.fg.mult", "Frames shown for each frame of the game", if (zero) screen else "", Lsfg.multipliers(ctx).map { Option(it.toString(), it.toString()) }, Lsfg.multiplier(ctx, at).toString(),
        ) { p.edit().putInt(k(if (zero) "zero_mult" else "lsfg_mult"), it.toInt()).commit() }
        if (zero) {
            rows += Setting.Toggle("nx.fg.pacer", "Even timing", "In step with the screen. Can add delay", Lsfg.pacer(ctx, at)) { p.edit().putBoolean(k("zeropacer"), it).commit() }
        } else {
            rows += Setting.Choice("nx.fg.quality", "Quality", "", listOf(Option("fast", "Fast"), Option("best", "Better", "Takes about four times as much of the GPU")), if (Lsfg.quality(ctx, at)) "best" else "fast") { p.edit().putBoolean(k("lsfg_quality"), it == "best").commit() }
            rows += Setting.Choice("nx.fg.flow", "Accuracy of the added frames", "Higher has fewer errors around things that move, and is slower", Lsfg.FLOWS.map { Option(it.toString(), "$it%") }, Lsfg.flow(ctx, at).toString()) { p.edit().putInt(k("lsfg_flow"), it.toInt()).commit() }
            if (hasNpu(ctx)) {
                val npu = p.getBoolean("lsfg_npu", false)
                rows += Setting.Toggle("nx.fg.npu", "Use the AI processor", "Only with 2 frames and Fast. Still being tested, can add delay", npu) { p.edit().putBoolean("lsfg_npu", it).commit() }
                if (npu && target == 0 && Lsfg.multiplier(ctx, at) == 2 && !Lsfg.quality(ctx, at)) rows += Setting.Toggle("nx.fg.hud", "Keep text and bars steady", "", p.getBoolean("lsfg_bacteria", false)) { p.edit().putBoolean("lsfg_bacteria", it).commit() }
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

    private fun touch(ctx: Context) = SettingsSection(Topic.CONTROLS, "", listOf(
        Setting.Choice("nx.touch.all", TOUCH_TITLE, TOUCH_NOTE, TOUCH.mapIndexed { i, n -> Option(i.toString(), n) }, TouchControls.mode(ctx).toString()) { TouchControls.mode(ctx, it.toInt()) },
        Setting.Choice(
            "nx.touch.kind", "Kind of buttons", "",
            listOf(
                Option("auto", "What fits the game", "Elden Ring has its own buttons, every other game gets a controller"),
                Option("pad", "Like a controller", "With two sticks"),
                Option("mobile", "Like a phone game", "Swipe beside the buttons to look around"),
            ),
            KINDS[TouchControls.kind(ctx)],
        ) { TouchControls.kind(ctx, KINDS.indexOf(it)) },
        Setting.Toggle("nx.touch.button", "Button to hide them", "A small one at the top of the screen", TouchControls.toggleButton(ctx)) { TouchControls.toggleButton(ctx, it) },
        Setting.Choice("nx.rotation.all", "Screen rotation", "", listOf(Option("fixed", NxGameSettings.rotation(false)), Option("auto", NxGameSettings.rotation(true))), if (Prefs.rotationAuto(ctx)) "auto" else "fixed") { Prefs.rotationAuto(ctx, it == "auto") },
    ))

    private fun controller(ctx: Context) = SettingsSection(Topic.CONTROLS, "", listOfNotNull(
        buttons("nx.xbox.all", "", Prefs.padMap(ctx), null, Prefs.xboxButtons(ctx)) { Prefs.xboxButtonsDefault(ctx, it ?: PadButtons.PLACES) },
        Setting.Action("nx.padmap.all", "Your own button map", "Each connected controller can have its own", PadMap.summary(Prefs.padMap(ctx))) { PadMapUi.forDefault(it) {} },
        if (Prefs.padMap(ctx).isEmpty()) null else clearMap("nx.padmap.clear.all") { Prefs.padMapDefault(it, "") },
    ))

    // ---- Sound ----

    private fun sound(ctx: Context) = SettingsSection(Topic.SOUND, "", listOf(
        Setting.Range("nx.volume.all", "Volume", "", AppVolume.MIN, AppVolume.MAX, AppVolume.STEP, Prefs.volume(ctx), "%") { Prefs.volumeDefault(ctx, it) },
    ))

    // ---- System ----

    private fun checks() = SettingsSection(Topic.SYSTEM, "", listOf(
        Setting.Action("nx.readiness", "Can this phone run Switch 2 games?", "") { it.startActivity(Intent(it, ReadinessActivity::class.java)) },
        Setting.Action("nx.selftest", "Test the GPU", "Colours for ten seconds, then the result") { it.startActivity(Intent(it, SelftestActivity::class.java)) },
    ))

    private fun advanced(ctx: Context) = SettingsSection(Topic.ADVANCED, "", listOfNotNull(
        Setting.Toggle("nx.startlog", "Show the start log", "Text over the black screen until the game draws", Prefs.startupLog(ctx)) { Prefs.startupLog(ctx, it) },
        NxGameSettings.switchesPage(ctx, null),
        shareLog(ctx, null, "nx.log.all", "Share the last log", ""),
    ))

    /** null while there is no log yet */
    fun shareLog(ctx: Context, id: String?, key: String, title: String, note: String): Setting? {
        val log = LogProvider.newest(ctx, id) ?: return null
        return Setting.Action(key, title, note, run = share(title, listOf(log)))
    }

    /** Hands files of the log folder to an app the person picks */
    fun share(title: String, files: List<File>) = ActivityAction { a ->
        val uris = files.map { LogProvider.uri(a, it) }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, files[0].name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) }   // the grant reaches the app that is picked
        a.startActivity(Intent.createChooser(send, title))
    }
}
