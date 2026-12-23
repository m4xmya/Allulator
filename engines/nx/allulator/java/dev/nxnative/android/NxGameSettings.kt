package dev.nxnative.android

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.allulator.core.FilePick
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.FileInputStream
import java.security.SecureRandom

/**
 * One game's settings: the rows of nx's own page (GameSettings.build), with its rules for which game shows which, over the same keys. The game reads them
 * when it starts.
 */
internal object NxGameSettings {
    private const val DEFAULT = "Default"

    fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val prof = Profile.of(g.titleId) ?: return NxSaves.sections(ctx, key) + NxGameFiles.sections(ctx, key)
        val rec = Rec(ctx, g.titleId)
        return listOfNotNull(
            resolution(ctx, g, prof, rec), sharpening(ctx, g.titleId, prof, rec), screen(ctx, g, prof), numbers(ctx, g.titleId),
            recommended(ctx, g, rec), frameRate(ctx, g.titleId, rec), detail(ctx, g, prof, rec), gpu(ctx, g.titleId, rec), NxReadyShaders.section(ctx, key, g),
            controller(ctx, g), touch(ctx, g.titleId), sound(ctx, g.titleId),
        ) + NxSaves.sections(ctx, key) + NxGameFiles.sections(ctx, key) + listOf(game(ctx, g, prof), extras(ctx, g, prof)) + advanced(ctx, g, prof)
    }

    /** The rows that the menu in the running game has too (NxMenu), by their keys. The menu leaves out what a running game cannot show */
    fun inGame(ctx: Context, g: Game): Map<String, Setting> {
        val id = g.titleId
        val prof = Profile.of(id) ?: return emptyMap()
        val rec = Rec(ctx, id)
        return listOfNotNull(
            resolution(ctx, g, prof, rec), sharpening(ctx, id, prof, rec), screen(ctx, g, prof), numbers(ctx, id), frameRate(ctx, id, rec), detail(ctx, g, prof, rec), touch(ctx, id), controller(ctx, g), sound(ctx, id), game(ctx, g, prof),
        ).flatMap { it.items }.associateBy { it.key }
    }

    /** This phone's recommended values: a row whose value was changed says what the recommended one is */
    private class Rec(val ctx: Context, val id: String) {
        val states: List<Recommend.State> = Prefs.recStates(ctx, id)
        val line: String? = Recommend.line(states) { s, v -> Prefs.recCardName(ctx, id, s, v) }

        fun value(setting: String): String? = Prefs.rec(ctx, id, setting)
        fun name(setting: String): String? = value(setting)?.let { Prefs.recName(ctx, id, setting, it) }
        fun note(setting: String, note: String): String {
            val s = states.firstOrNull { it.setting == setting && it.changed() } ?: return note
            return listOf(note, "Recommended for this phone: ${Prefs.recName(ctx, id, setting, s.recommended)}").filter(String::isNotEmpty).joinToString(". ")
        }
        /** The first entry of a list: what the game uses without a value of its own */
        fun first(setting: String, otherwise: String) = name(setting)?.let { "Recommended ($it)" } ?: otherwise
    }

    // ---- Picture ----

    private fun resolution(ctx: Context, g: Game, prof: Profile, rec: Rec): SettingsSection? {
        val id = g.titleId
        val rows = mutableListOf<Setting>()
        if (EldenResolution.supports(id)) rows += elden(ctx, id)
        val presets = ResPresets.presets(prof)
        val scenes = SceneRes.presets(prof)
        val choice = Prefs.resolutionChoice(ctx, id)
        val simple = Prefs.simpleRes(ctx, id)
        val apart = presets.isEmpty() || choice == ResPresets.ADVANCED && !simple
        if (presets.isNotEmpty()) {
            val now = ResPresets.of(presets, choice)
            val made = now == null || !now.overlay() || SceneRes.overlay(packScenes(g), File(g.packDir), now.id) != null
            rows += Setting.Choice(
                "nx.res", "Resolution", if (made) rec.note(Recommend.RES_PRESET, "Lower is faster and softer") else "This choice needs the game to be prepared again: Storage, Prepare again",
                presets.map { Option(it.id, it.label + if (it.id == rec.value(Recommend.RES_PRESET)) " (recommended)" else "", it.detail().replaceFirstChar(Char::uppercase)) } +
                    if (simple) emptyList() else listOf(Option(ResPresets.ADVANCED, "Advanced", "Picture size and 3D size apart")),
                choice,
            ) { Prefs.resPreset(ctx, id, it) }
        }
        // A size set apart from the presets counts as Advanced, so that it is not taken for a preset it happens to match
        val keep = { if (presets.isNotEmpty()) Prefs.resPreset(ctx, id, ResPresets.ADVANCED) }
        if (apart && prof.hasResolution()) {
            val title = if (presets.isEmpty()) "Resolution" else "Picture size"
            val modes = prof.modes()
            rows += if (modes != null) Setting.Choice(
                "nx.window", title, "", modes.indices.map { Option(modes[it], prof.modeLabel(it)) }, modes.getOrElse(prof.modeOf(Prefs.gameWindow(ctx, id))) { Prefs.gameWindow(ctx, id) },
            ) { Prefs.gameWindow(ctx, id, it); keep() }
            else Setting.Choice(
                "nx.window", title, "Lower is faster and softer",
                listOf(Option("", "$DEFAULT (${NxRows.short(Prefs.windowName(Prefs.defaultWindow(ctx, id), false))})")) +
                    Prefs.WINDOWS.indices.map { i -> size(prof.windowLabel(Prefs.WINDOWS[i], Prefs.WINDOW_NAMES[i]), Prefs.WINDOWS[i]) },
                if (Prefs.ownWindow(ctx, id)) Prefs.gameWindow(ctx, id) else "",
            ) { Prefs.gameWindow(ctx, id, it.ifEmpty { null }); keep() }
        }
        if (apart && scenes.isNotEmpty()) {
            val now = SceneRes.of(scenes, Prefs.sceneRes(ctx, id))
            val made = now == null || now.arg() || SceneRes.overlay(scenes, packScenes(g), File(g.packDir), now.name) != null
            rows += Setting.Choice(
                "nx.scene", "3D resolution", if (made) "Menus and text stay sharp" else "This choice needs the game to be prepared again: Storage, Prepare again",
                listOf(Option("", "Decided by the game")) + scenes.map { Option(it.name, it.label) }, now?.name ?: "",
            ) { Prefs.sceneRes(ctx, id, it.ifEmpty { null }); keep() }
        }
        if (prof.renderCfg()) rows += render(ctx, id, prof)
        return if (rows.isEmpty()) null else SettingsSection(Topic.PICTURE, "Resolution", rows)
    }

    /** "Phone 720p (1280x720)" reads better with the size as its note, and a size the game draws at another one says so */
    private fun size(label: String, value: String): Option {
        val at = label.indexOf(" (")
        val end = label.indexOf(')', at + 1)
        if (at < 0 || end < 0) return Option(value, label)
        val rest = label.substring(end + 1).trim(' ', '·')
        return Option(value, label.substring(0, at), label.substring(at + 2, end).replaceFirstChar(Char::uppercase) + if (rest.isEmpty()) "" else ", $rest")
    }

    private fun elden(ctx: Context, id: String): List<Setting> {
        val wide = ScreenShape.CHOICE == Prefs.aspect(ctx, id)
        val output = Prefs.resChoice(ctx, id, EldenResolution.OUTPUT)
        val mode = if (wide) ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.mode else null
        val ratio = if (mode == null) 0.0 else EldenResolution.wideRatio(mode.physicalWidth, mode.physicalHeight)
        fun row(r: EldenResolution, key: String, title: String, note: String) = Setting.Choice(
            key, title, note, r.labels(output, "Decided by the game", "default", ratio).mapIndexed { i, l -> Option(i.toString(), l) }, Prefs.resChoice(ctx, id, r).toString(),
        ) { Prefs.resChoice(ctx, id, r, it.toIntOrNull() ?: 0) }
        return listOf(
            Setting.Toggle(
                "nx.er.cool", "Keep the phone cooler", "1280 × 720, the 3D part at 62.5% and at most 30 fps. A cool phone keeps its speed. Off brings back what was set before",
                NxCool.isOn(ctx, id),
            ) { NxCool.choose(ctx, id, it) },
            row(EldenResolution.OUTPUT, "nx.er.output", "Resolution", "The whole picture, with menus and text"),
            row(EldenResolution.SCENE, "nx.er.scene", "3D resolution", "Lower is faster. Menus and text stay sharp"),
            Setting.Toggle("nx.er.wide", "Widescreen", "Shows more of the world on a wide screen. Still being tested", wide) { Prefs.aspect(ctx, id, if (it) ScreenShape.CHOICE else null) },
        )
    }

    private fun render(ctx: Context, id: String, prof: Profile): List<Setting> {
        val now = Prefs.render(ctx, prof, id)
        val l = RenderLabels(ctx)
        return listOf(
            Setting.Choice("nx.render.out", "Resolution", "Lower is faster and softer", prof.renderOutputs().map { NxRows.named(it, l.out(prof, it)) }, now.out) {
                Prefs.render(ctx, id, Profile.Render(it, now.pct, now.quality))
            },
            Setting.Choice("nx.render.pct", "3D resolution", "How much of the picture is really drawn. The rest is filled in", Profile.RENDER_PCTS.map { Option(it.toString(), l.pct(it), "$it%") }, now.pct.toString()) {
                Prefs.render(ctx, id, Profile.Render(now.out, it.toIntOrNull() ?: now.pct, now.quality))
            },
            Setting.Choice("nx.render.gfx", "Graphics quality", "", listOf(Option("quality", l.gfx[0]), Option("performance", l.gfx[1])), if (now.quality) "quality" else "performance") {
                Prefs.render(ctx, id, Profile.Render(now.out, now.pct, it == "quality"))
            },
        )
    }

    private fun sharpening(ctx: Context, id: String, prof: Profile, rec: Rec): SettingsSection? {
        if (Prefs.simpleRes(ctx, id)) return null   // its Resolution choices already hold the upscaler
        val rows = mutableListOf<Setting>()
        val sharps = Tx.arr(R.array.arr_fsr_sharp)
        val sharp = { title: String ->
            NxRows.numbered(
                "nx.sharp", title, "", NxRows.shared(GameUpscaler.sharpName(GameUpscaler.sharp(ctx))), sharps,
                if (GameUpscaler.ownSharp(ctx, id)) GameUpscaler.sharpIndex(GameUpscaler.sharp(ctx, id)) else null,
            ) { GameUpscaler.sharp(ctx, id, it?.let { i -> GameUpscaler.SHARPS[i] }) }
        }
        if (Prefs.dlssGame(id)) {
            val names = Tx.arr(R.array.arr_dlss_modes)
            val mode = GameUpscaler.dlssMode(ctx, id)
            rows += NxRows.numbered(
                "nx.dlss", "Upscaling", rec.note(Recommend.UPSCALER, "Makes the full picture from a smaller one"),
                rec.first(Recommend.UPSCALER, "$DEFAULT (${NxRows.short(names[DlssTune.MODE_DEFAULT])})"), names, if (GameUpscaler.ownDlssMode(ctx, id)) mode else null,
            ) { GameUpscaler.dlssMode(ctx, id, it) }
            if (DlssTune.showsClarity(mode)) rows += NxRows.numbered(
                "nx.clarity", "Moving parts", "Steadier flickers less, clearer leaves less of a trail", "$DEFAULT (${NxRows.short(DlssTune.clarityName(DlssTune.CLARITY_DEFAULT))})",
                DlssTune.clarityNames(), if (GameUpscaler.ownClarity(ctx, id)) GameUpscaler.clarity(ctx, id) else null,
            ) { GameUpscaler.clarity(ctx, id, it) }
            if (DlssTune.showsSharp(mode)) rows += NxRows.numbered(
                "nx.dlss.sharp", "Sharpness", "", "$DEFAULT (${DlssTune.sharpName(DlssTune.SHARP_DEFAULT)})", DlssTune.sharpNames(), if (GameUpscaler.ownDlssSharp(ctx, id)) GameUpscaler.dlssSharp(ctx, id) else null,
            ) { GameUpscaler.dlssSharp(ctx, id, it) }
            val screens = Tx.arr(R.array.arr_screen_scale)
            val screen = GameUpscaler.screen(ctx, id)
            rows += NxRows.numbered(
                "nx.screen", "Fit to the screen's resolution", "How the finished picture is made larger or smaller", "$DEFAULT (${NxRows.short(screens[GameUpscaler.screenDefault(ctx, id)])})", screens,
                if (GameUpscaler.ownScreen(ctx, id)) screen else null,
            ) { GameUpscaler.screen(ctx, id, it) }
            if (DlssTune.showsScreenSharp(screen)) rows += sharp("Sharpness on the screen")
        } else {
            val names = Tx.arr(R.array.arr_upscaler_modes)
            rows += NxRows.numbered(
                "nx.upscaler", NxAppSettings.ENLARGE, rec.note(Recommend.UPSCALER, "How the game's picture is made as large as the screen"),
                rec.first(Recommend.UPSCALER, NxRows.shared(NxRows.short(names[GameUpscaler.mode(ctx)]))), names, if (GameUpscaler.ownMode(ctx, id)) GameUpscaler.mode(ctx, id) else null,
            ) { GameUpscaler.mode(ctx, id, it) }
            if (GameUpscaler.mode(ctx, id) == GameUpscaler.MODE_FSR) rows += sharp("Sharpness")
        }
        return SettingsSection(Topic.PICTURE, "Sharper picture", rows)
    }

    private fun screen(ctx: Context, g: Game, prof: Profile): SettingsSection {
        val id = g.titleId
        val rows = mutableListOf<Setting>()
        rows += Setting.Choice("nx.stretch", "Picture on the screen", "", listOf(Option("fit", "Keep its shape", "With bars at the sides"), Option("stretch", "Fill the screen", "The picture gets wider")), if (Prefs.stretch(ctx, id)) "stretch" else "fit") {
            Prefs.stretch(ctx, id, it == "stretch")
        }
        val bars = NxAppSettings.SIDE_BARS
        val own = Prefs.of(ctx).contains(Prefs.gameKey("aspect_frame", id))
        rows += NxRows.numbered(
            "nx.bars", "Side bars", "", NxRows.shared(bars.getOrElse(SharedDefaults.sideBars(ctx)) { bars[0] }), bars, if (own) Prefs.aspectFrame(ctx, id) else null,
        ) {
            if (it == null) Prefs.of(ctx).edit().remove(Prefs.gameKey("aspect_frame", id)).commit() else {
                Prefs.aspectFrame(ctx, id, it)
                if (it != AspectFrameView.MODE_BLACK) Prefs.stretch(ctx, id, false)   // a stretched picture leaves no bars
            }
        }
        rows += Setting.Range("nx.size", "Picture size", "Smaller leaves room for the buttons on the screen", PictureFit.SIZE_MIN, PictureFit.SIZE_MAX, PictureFit.SIZE_STEP, Prefs.pictureSize(ctx, id), "%") { Prefs.pictureSize(ctx, id, it) }
        val aspects = GameSettings.aspects(prof)
        if (aspects.isNotEmpty() && !EldenResolution.supports(id)) rows += Setting.Choice(
            "nx.aspect", "Shape of the picture", shape(ctx, g, prof), listOf(Option("", "16:9", "As the game was made")) + aspects.map {
                if (it == ScreenShape.CHOICE) Option(it, "Like the screen", "The picture fills the screen")
                else Option(it, it, if (prof.aspectVariant(it) != null) "Menus and view made for it" else "Only the 3D view follows it")
            }, Prefs.aspect(ctx, id)?.takeIf { it in aspects } ?: "",
        ) { Prefs.aspect(ctx, id, it.ifEmpty { null }) }
        val screens = ctx.getSystemService(DisplayManager::class.java)?.displays.orEmpty()
        if (screens.size > 1) {
            val all = AdvancedSettings.own(ctx, SECOND, null)
            val names = mapOf("1" to "Only the phone's own two screens", "2" to "Any other screen")
            rows += Setting.Choice(
                "nx.second", "Keep the other screen for the game", "It stays black while you play. Try it when Android closes the game, or when a touch there leaves it",
                listOf(Option("", if (all == null) "No" else NxRows.shared(names[all] ?: "No"))) + names.map { Option(it.key, it.value) }, AdvancedSettings.own(ctx, SECOND, id) ?: "",
            ) { AdvancedSettings.set(ctx, SECOND, id, it.ifEmpty { null }) }
        }
        return SettingsSection(Topic.PICTURE, "Screen", rows)
    }

    private const val SECOND = "DM_SECOND_SCREEN"

    /** What is missing for the chosen shape: menus and view made for it are in the prepared data, and one from before the game had them, or of a version without them, has none */
    private fun shape(ctx: Context, g: Game, prof: Profile): String {
        val variant = Prefs.aspect(ctx, g.titleId)?.let(prof::aspectVariant) ?: return ""
        return when (VariantState.of(File(g.packDir), variant, prof.variantModules(variant))) {
            VariantState.State.MISSING -> "The menus and view made for this shape are missing. Storage, Prepare again adds them"
            VariantState.State.NONE -> "This version of the game has no menus and view made for this shape"
            else -> ""
        }
    }

    private fun numbers(ctx: Context, id: String): SettingsSection {
        val p = Prefs.of(ctx)
        fun own(k: String) = p.contains(Prefs.gameKey(k, id))
        fun clear(k: String) = p.edit().remove(Prefs.gameKey(k, id)).commit()
        val rows = mutableListOf<Setting>(NxRows.switch(
            "nx.overlay", "Numbers over the game", "", NxRows.shared(NxRows.onOff(Prefs.overlay(ctx))), if (own("overlay")) Prefs.overlay(ctx, id) else null,
        ) { if (it == null) clear("overlay") else Prefs.overlay(ctx, id, it) })
        if (Prefs.overlay(ctx, id)) rows += NxRows.numbered(
            "nx.hud", "What they show", "", NxRows.shared(NxAppSettings.HUD[Overlay.style(ctx, null)]), NxAppSettings.HUD, if (own("hud_style")) Overlay.style(ctx, id) else null,
        ) { if (it == null) clear("hud_style") else p.edit().putInt(Prefs.gameKey("hud_style", id), it).commit() }
        rows += NxRows.switch(
            "nx.hud.tag", "The words SWITCH 2 at the top", "", NxRows.shared(NxRows.onOff(Prefs.showBuildVersion(ctx))), if (own("overlay_tag")) Prefs.showBuildVersion(ctx, id) else null,
        ) { if (it == null) clear("overlay_tag") else Prefs.overlayItem(ctx, "tag", id, it) }
        rows += NxRows.numbered(
            "nx.hud.shaders", "Shaders being built", "A small count at the top while the game makes shaders it lacks", NxRows.shared(NxAppSettings.BUILDING[Prefs.layerLabel(ctx)]), NxAppSettings.BUILDING,
            if (Prefs.ownLayerLabel(ctx, id)) Prefs.layerLabel(ctx, id) else null,
        ) { Prefs.layerLabel(ctx, id, it) }
        return SettingsSection(Topic.PICTURE, "Numbers over the game", rows)
    }

    // ---- Sound ----

    private fun sound(ctx: Context, id: String): SettingsSection {
        val own = Prefs.ownVolume(ctx, id)
        return SettingsSection(Topic.SOUND, "Sound", listOfNotNull(
            Setting.Range(
                "nx.volume", "Volume", if (own) "Only for this game" else "The same as in every Switch 2 game, until you change it here", AppVolume.MIN, AppVolume.MAX, AppVolume.STEP, Prefs.volume(ctx, id), "%",
            ) { Prefs.volume(ctx, id, it) },
            if (!own) null else Setting.Task("nx.volume.clear", "Same volume as the other games", "They are at ${Prefs.volume(ctx)}%") { c, _, _ ->
                Prefs.volumeOwn(c, id, null)
                TaskResult.done()
            },
        ))
    }

    // ---- Performance ----

    private fun recommended(ctx: Context, g: Game, rec: Rec): SettingsSection? {
        val line = rec.line ?: return null
        val changed = Recommend.changedCount(rec.states)
        val id = g.titleId
        val rows = mutableListOf<Setting>(Setting.Info("nx.rec", "For this phone", line))
        if (changed > 0) rows += Setting.Task(
            "nx.rec.reset", "Reset to recommended", if (changed == 1) "You changed one of these" else "You changed $changed of these",
            confirm = "These settings of ${g.name} get their recommended values back. Everything else stays.",
        ) { c, _, _ ->
            Prefs.backToRecommended(c, id)
            TaskResult.done("The recommended values are set.")
        }
        return SettingsSection(Topic.PERFORMANCE, "Recommended", rows)
    }

    private fun frameRate(ctx: Context, id: String, rec: Rec): SettingsSection {
        val rows = mutableListOf<Setting>()
        val own = Prefs.ownFpsCap(ctx, id)
        if (Prefs.limited(id)) {
            val profile = Prefs.profileLimit(id)
            val otherwise = if (profile > 0) "$DEFAULT (${fps(Prefs.paceOf(profile))})" else "$DEFAULT (${fps(Prefs.paceOf(Prefs.fpsCap(ctx)))})"
            rows += Setting.Choice(
                "nx.cap", NxAppSettings.CAP, rec.note(Recommend.FPS_CAP, if (Prefs.presentOnly(id)) "Still being tested: the game may run too slowly or too fast" else "Lower keeps the phone cooler"),
                listOf(Option("", rec.first(Recommend.FPS_CAP, otherwise))) + Prefs.PACE_CAPS.map { Option(it.toString(), fps(it)) }, if (own) Prefs.paceCap(ctx, id).toString() else "",
            ) { Prefs.fpsCap(ctx, id, it.toIntOrNull()) }
        } else if (Prefs.ownRate(ctx, id)) {
            rows += Setting.Info("nx.cap", NxAppSettings.CAP, "This game picks its own frame rate.")
        } else {
            rows += Setting.Choice(
                "nx.cap", NxAppSettings.CAP, rec.note(Recommend.FPS_CAP, "Lower keeps the phone cooler"),
                listOf(Option("", rec.first(Recommend.FPS_CAP, DEFAULT + Prefs.fpsCap(ctx).let { if (it < 0) "" else " (${cap(it)})" }))) + Prefs.FPS_CAPS.map { Option(it.toString(), cap(it)) },
                if (own) Prefs.fpsCap(ctx, id).toString() else "",
            ) { Prefs.fpsCap(ctx, id, it.toIntOrNull()) }
        }
        if (Prefs.steps(id)) rows += Setting.Toggle(
            "nx.hold60", "Never drop to 30 fps", rec.note(Recommend.HOLD60, "On: a little slower and less even when 60 is too much. Off: the game drops to 30, as on the console"), Prefs.hold60(ctx, id),
        ) { Prefs.hold60(ctx, id, it) }
        if (Prefs.fullSpeed(id)) rows += Setting.Toggle(
            "nx.speed", "Full game speed", "The game keeps its normal speed when the frame rate drops", Prefs.decouple(ctx, id),
        ) { Prefs.decouple(ctx, id, it) }
        if (Prefs.drsGame(id) && !Prefs.simpleRes(ctx, id)) rows += NxRows.numbered(
            "nx.drs", "Lower the resolution when needed", rec.note(Recommend.DRS, "The game may go down to this part of its resolution to stay fluent"),
            rec.first(Recommend.DRS, "$DEFAULT (${Prefs.DRS_NAMES[Prefs.drs(ctx)]})"), Prefs.DRS_NAMES, if (Prefs.ownDrs(ctx, id)) Prefs.drs(ctx, id) else null,
        ) { Prefs.drs(ctx, id, it) }
        if (EldenResolution.supports(id)) rows += Setting.Toggle(
            "nx.er.60", "Aim for 60 fps", "Off, the game aims for 30 or 40, as it was made. Try that if its speed feels wrong", Prefs.elden60(ctx, id),
        ) { Prefs.elden60(ctx, id, it) }
        NxAppSettings.frameGeneration(ctx, id)?.let { rows += it }
        return SettingsSection(Topic.PERFORMANCE, "Frame rate", rows)
    }

    /** 0 is stored for the fastest of a limited game, which is 60 */
    private fun fps(v: Int) = "${if (v <= 0) 60 else v} fps"

    private fun cap(v: Int) = if (v <= 0) "The game's own" else "$v fps"

    /** What the game draws: its own switches */
    private fun detail(ctx: Context, g: Game, prof: Profile, rec: Rec): SettingsSection? {
        val id = g.titleId
        val rows = mutableListOf<Setting>()
        if (EldenResolution.supports(id)) {
            val value = EldenGraphics.read(ctx, id)
            val mode = EldenGraphics.mode(value)
            val labels = listOf("Highest", "As the game was made", "Balanced", "Fastest", "My own")
            rows += Setting.Choice("nx.er.gfx", "Graphics quality", "", labels.mapIndexed { i, l -> Option(i.toString(), l) }, mode.toString()) {
                val m = it.toIntOrNull() ?: EldenGraphics.ORIGINAL
                EldenGraphics.save(ctx, id, m, if (m == EldenGraphics.CUSTOM) EldenGraphics.indices(EldenGraphics.read(ctx, id)) else null)
            }
            if (mode == EldenGraphics.CUSTOM) rows += Setting.Page("nx.er.gfx.own", "My own graphics", "Shadows, reflections, effects and more") { c ->
                val steps = EldenGraphics.indices(EldenGraphics.read(c, id))
                listOf(SettingsSection(Topic.PERFORMANCE, "My own graphics", EldenGraphics.FIELDS.mapIndexed { i, name ->
                    Setting.Range("nx.er.gfx.$i", name, "", 0, 4, 1, steps[i] - '0') { v ->
                        EldenGraphics.save(c, id, EldenGraphics.CUSTOM, EldenGraphics.indices(EldenGraphics.read(c, id)).replaceRange(i, i + 1, v.toString()))
                    }
                }, "0 is the fastest, 4 looks best."))
            }
        }
        if (prof.vegetationDetail) rows += Setting.Toggle(
            "nx.vegetation", "All grass and plants", rec.note(Recommend.VEGETATION, "Off is faster"), Prefs.fullVegetation(ctx, id),
        ) { Prefs.fullVegetation(ctx, id, it) }
        if (Prefs.skipLayersGame(id)) rows += Setting.Toggle(
            "nx.layers", "Skip hidden parts", rec.note(Recommend.SKIP_LAYERS, "Does not draw what is covered later. Faster, still being tested"), Prefs.skipLayers(ctx, id),
        ) { Prefs.skipLayers(ctx, id, it) }
        for (o in prof.options) {
            val by = Profile.findImpliedBy(prof.options, o) { Prefs.gameOption(ctx, id, it) }
            val setting = Recommend.OPTION + o.env
            rows += when {
                !o.isSupported(File(g.packDir)) -> Setting.Info("nx.opt." + o.env, o.label, "${sentence(o.description)}Needs the game to be prepared again: Storage, Prepare again.")
                by != null -> Setting.Info("nx.opt." + o.env, o.label, "${sentence(o.description)}On, because ${by.label} is on.")
                else -> Setting.Toggle("nx.opt." + o.env, o.label, rec.note(setting, o.description), Prefs.gameOption(ctx, id, o.env)) { Prefs.gameOption(ctx, id, o.env, it) }
            }
        }
        return if (rows.isEmpty()) null else SettingsSection(Topic.PERFORMANCE, "Graphics of the game", rows)
    }

    private fun sentence(s: String) = s.trim().let { if (it.isEmpty()) "" else if (it.last() in ".!?") "$it " else "$it. " }

    private fun gpu(ctx: Context, id: String, rec: Rec): SettingsSection {
        val own = GpuDriver.choice(ctx, id)
        val now = GpuDriver.selected(ctx, id)?.label() ?: NxDrivers.PHONE
        val first = when {
            own != null -> DEFAULT
            rec.value(Recommend.DRIVER) != null && Prefs.of(ctx).getString("gpu_driver", null) == null -> "Recommended ($now)"
            else -> "$DEFAULT ($now)"
        }
        return SettingsSection(Topic.PERFORMANCE, "Graphics chip", listOf(
            Setting.Choice(
                "nx.driver", "GPU driver", rec.note(Recommend.DRIVER, "Another driver can fix a wrong picture or be faster"),
                listOf(Option("", first), Option(GpuDriver.SYSTEM, NxDrivers.PHONE)) + GpuDriver.installed(ctx).map { Option(it.dir.name, it.name, it.version) }, own ?: "",
            ) { GpuDriver.choice(ctx, id, it.ifEmpty { null }) },
            Setting.Toggle("nx.gpuup", "Keep the graphics chip awake", "Can help when a game stays slow after a menu. The phone gets warmer", Prefs.keepGpuUp(ctx, id)) { Prefs.keepGpuUp(ctx, id, it) },
        ))
    }

    // ---- Controls ----

    private fun touch(ctx: Context, id: String): SettingsSection {
        val modes = NxAppSettings.TOUCH
        val turn = Prefs.rotationAuto(ctx)
        return SettingsSection(Topic.CONTROLS, "Touch and motion", listOf(
            NxRows.numbered("nx.touch", NxAppSettings.TOUCH_TITLE, "", NxRows.shared(modes[TouchControls.mode(ctx)]), modes, if (TouchControls.ownMode(ctx, id)) TouchControls.mode(ctx, id) else null) { TouchControls.mode(ctx, id, it) },
            NxRows.numbered(
                "nx.motion", "Motion sensitivity", "How far the game turns when you turn the phone. 100% is the real turn", "$DEFAULT (${Prefs.MOTION_NAMES[Prefs.MOTION_DEFAULT]})", Prefs.MOTION_NAMES,
                if (Prefs.ownMotionSens(ctx, id)) Prefs.motionSens(ctx, id) else null,
            ) { Prefs.motionSens(ctx, id, it) },
            Setting.Choice(
                "nx.rotation", "Screen rotation", "", listOf(Option("", NxRows.shared(rotation(turn))), Option("fixed", rotation(false)), Option("auto", rotation(true))),
                if (!Prefs.ownRotationAuto(ctx, id)) "" else if (Prefs.rotationAuto(ctx, id)) "auto" else "fixed",
            ) { Prefs.rotationAuto(ctx, id, if (it.isEmpty()) null else it == "auto") },
        ))
    }

    fun rotation(auto: Boolean) = if (auto) "Follow the phone" else "Always the same way"

    private fun controller(ctx: Context, g: Game): SettingsSection {
        val id = g.titleId
        val map = Prefs.padMap(ctx, id)
        val shared = Option("", NxRows.shared(PadButtons.name(Prefs.xboxButtons(ctx))))
        return SettingsSection(Topic.CONTROLS, "Controller", listOfNotNull(
            NxAppSettings.buttons("nx.xbox", "", map, shared, if (Prefs.ownXboxButtons(ctx, id)) Prefs.xboxButtons(ctx, id) else null) { Prefs.xboxButtons(ctx, id, it) },
            Setting.Action("nx.padmap", "Your own button map", "Put any button of the game on any button of the controller", if (Prefs.ownPadMap(ctx, id)) PadMap.summary(map) else NxRows.SHARED) { PadMapUi.forGame(it, g) {} },
            if (map.isEmpty()) null else NxAppSettings.clearMap("nx.padmap.clear") { PadButtons.clearMap(it, id) },
            NxRows.switch("nx.rumble", "Vibration", "", NxRows.shared(NxRows.onOff(Prefs.rumble(ctx))), if (Prefs.ownRumble(ctx, id)) Prefs.rumble(ctx, id) else null) { Prefs.rumbleOwn(ctx, id, it) },
        ))
    }

    // ---- The game itself ----

    private fun game(ctx: Context, g: Game, prof: Profile): SettingsSection {
        val id = g.titleId
        val rows = mutableListOf<Setting>()
        if (Edition.offered(g)) rows += Setting.Toggle("nx.edition", "Play the Switch 2 Edition", "Off: the original version. Both use the same save", Edition.on(ctx, id)) {
            Edition.set(ctx, id, it)
            NxLibrary.forget(g)
        }
        rows += Setting.Choice(
            "nx.lang", "Language of the game", "A game that does not have it uses one it has",
            listOf(Option("", "Like the phone", GameLanguage.code(GameSettings.phoneTag())?.let(GameLanguage::name) ?: "")) + GameLanguage.CODES.indices.map { Option(GameLanguage.CODES[it], GameLanguage.NAMES[it]) }, Prefs.gameLang(ctx, id) ?: "",
        ) { Prefs.gameLang(ctx, id, it.ifEmpty { null }) }
        rows += Setting.Toggle("nx.pause", "Pause when you come back", "The game waits for a tap after you left it", Prefs.pauseOnReturn(ctx, id)) { Prefs.pauseOnReturn(ctx, id, it) }
        return SettingsSection(Topic.SYSTEM, "Game", rows)
    }

    private fun extras(ctx: Context, g: Game, prof: Profile): SettingsSection {
        val id = g.titleId
        val key = NxLibrary.key(g)
        val rows = mutableListOf<Setting>()
        if (LinkPlay.has(id)) rows += Setting.Page("nx.link", "Play together", "Join a world or open your own on this phone", LINK.firstOrNull { it.value == LinkPlay.mode(ctx, id) }?.label ?: "Off") { c -> link(c, id) }
        if (prof.mods) {
            val all = Mods.list(ModsUi.root(ctx, id))
            val off = Prefs.modsOff(ctx, id)
            rows += Setting.Page("nx.mods", "Mods", "Changes to the game's files, made by players", if (all.isEmpty()) "None" else "${all.count { it.name !in off }} of ${all.size} on") { c -> mods(c, key, id) }
        }
        rows += NxCheats.rows(ctx, key, g)
        rows += NxGifts.page(ctx, key, g)
        return SettingsSection(Topic.SYSTEM, "Extras", rows)
    }

    private fun mods(ctx: Context, key: String, id: String): List<SettingsSection> {
        val root = ModsUi.root(ctx, id)
        val all = Mods.list(root)
        val off = Prefs.modsOff(ctx, id)
        val out = mutableListOf(SettingsSection(Topic.SYSTEM, "Mods", all.map { m ->
            Setting.Toggle("nx.mod." + m.name, m.name, Mods.countFiles(m).let { if (it == 1) "1 file" else "$it files" }, m.name !in off) { Prefs.modOff(ctx, id, m.name, !it) }
        } + Setting.Task("nx.mod.add", "Add a mod", "A .zip file. Mods from strangers can break a save: back it up first", pick = FilePick("Pick the mod", false, listOf(".zip"))) { c, input, p ->
            val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
            if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            NxRows.alone(c, key) {
                p.step("Adding the mod", -1)
                val made = FileInputStream(from).use { Mods.importZip(it, root, from.name) }
                TaskResult.done("${made.dir.name} is added.")
            }
        }))
        if (all.isNotEmpty()) out += SettingsSection(Topic.SYSTEM, "Delete a mod", all.map { m ->
            Setting.Task("nx.mod.delete." + m.name, m.name, danger = true, confirm = "${m.name} is deleted from the phone.") { c, _, _ ->
                NxRows.alone(c, key) {
                    Mods.remove(root, m.name)
                    Prefs.modOff(c, id, m.name, false)
                    if (m.exists()) TaskResult.failed("Some files of ${m.name} could not be deleted.") else TaskResult.done("${m.name} is deleted.")
                }
            }
        })
        return out
    }

    private val LINK = listOf(Option("off", "Off"), Option("visit", "Join a world"), Option("host", "Open my world"))

    /** LinkPlay.dialog's three pages over its keys. A start with something missing plays without it (LinkPlayConfig.env) */
    private fun link(ctx: Context, id: String): List<SettingsSection> {
        val p = Prefs.of(ctx)
        fun k(name: String) = Prefs.gameKey("lp_$name", id)
        val mode = LinkPlay.mode(ctx, id)
        val rows = mutableListOf<Setting>(Setting.Choice("nx.link.mode", "Play together", "", LINK, mode) {
            val e = p.edit().putString(k("mode"), it)
            if (it == "host" && LinkPlayConfig.room(p.getString(k("hroom"), "")) == null) e.putString(k("hroom"), LinkPlayConfig.newRoom(SecureRandom()))
            e.commit()
        })
        if (mode == "visit") {
            val address = p.getString(k("addr"), "").orEmpty()
            val room = p.getString(k("room"), "").orEmpty()
            val internet = p.getBoolean(k("internet"), room.isNotEmpty())
            rows += Setting.Toggle("nx.link.net", "Over the internet", "Also for Tailscale. The host must have it on too", internet) { p.edit().putBoolean(k("internet"), it).commit() }
            rows += Setting.Task("nx.link.addr", "Address of the host", "The numbers the host sees, for example 192.168.1.20", address.ifEmpty { "Not set" }, input = "Address of the host", inputValue = address) { _, input, _ ->
                val typed = LinkPlayConfig.address(input.text) ?: return@Task TaskResult.failed("This is not an address. It has four numbers with dots, for example 192.168.1.20.")
                p.edit().putString(k("addr"), typed).commit()
                TaskResult.done()
            }
            if (internet) rows += Setting.Task("nx.link.room", "Room code", "16 letters and numbers from the host", LinkPlayConfig.group(room).ifEmpty { "Not set" }, input = "Room code", inputValue = LinkPlayConfig.group(room)) { _, input, _ ->
                val code = LinkPlayConfig.room(input.text) ?: return@Task TaskResult.failed("A room code has 16 letters and numbers. Check it and type it again.")
                p.edit().putString(k("room"), code).commit()
                TaskResult.done()
            }
            if (!LinkPlayConfig.valid(address, internet, room)) rows += Setting.Info(
                "nx.link.missing", "Not ready yet", when {
                    LinkPlayConfig.address(address) == null -> "Type the address of the host first. Until then the game starts alone."
                    LinkPlayConfig.addressError(address, internet) != null -> "This address is not in your own network. Turn on \"Over the internet\" and type the room code."
                    else -> "Type the room code first. Until then the game starts alone."
                },
            )
        } else if (mode == "host") {
            val internet = p.getBoolean(k("hinternet"), false)
            val where = LinkPlay.localAddresses()
            rows += Setting.Info("nx.link.where", "Your address", where.ifEmpty { "This phone is in no network now." })
            rows += Setting.Toggle("nx.link.hnet", "Over the internet", "Also for Tailscale. Friends then need the room code", internet) { p.edit().putBoolean(k("hinternet"), it).commit() }
            if (internet) {
                rows += Setting.Info("nx.link.code", "Room code", LinkPlayConfig.group(p.getString(k("hroom"), "").orEmpty()))
                rows += Setting.Task("nx.link.new", "New room code", "The old one stops working", confirm = "Friends need the new code to join.") { _, _, _ ->
                    p.edit().putString(k("hroom"), LinkPlayConfig.newRoom(SecureRandom())).commit()
                    TaskResult.done()
                }
            }
        }
        return listOf(SettingsSection(Topic.SYSTEM, "Play together", rows, "Both sides need the same version of the game."))
    }

    // ---- Advanced ----

    private fun advanced(ctx: Context, g: Game, prof: Profile): List<SettingsSection> {
        val id = g.titleId
        val key = NxLibrary.key(g)
        val rows = mutableListOf<Setting>()
        rows += Setting.Toggle("nx.ram", "Use less memory", "For phones where Android closes the game. Textures get softer", Prefs.ramSaver(ctx, id)) {
            Prefs.ramSaver(ctx, id, it)
        }
        rows += Setting.Toggle("nx.ram2", "Use much less memory", "Textures get a lot softer", Prefs.ramSaverStrong(ctx, id)) { Prefs.ramSaverStrong(ctx, id, it) }
        rows += Setting.Toggle("nx.pin", "Only the fast processor cores", "Can make the game more even. The phone gets warmer", Prefs.pinThreads(ctx, id)) { Prefs.pinThreads(ctx, id, it) }
        if (ShaderLibs.layerCovers(id, null)) rows += Setting.Toggle("nx.layer", "Build shaders while playing", "Off: the game waits until all its shaders are made", Prefs.layerBuild(ctx, id)) {
            Prefs.layerBuild(ctx, id, it)
            NxLibrary.forget(g)
        }
        rows += Setting.Toggle("nx.pso", "Prepare drawing in the background", "Off can stutter more. Turn it off when parts of the picture are missing", Prefs.psoAsync(ctx, id)) { Prefs.psoAsync(ctx, id, it) }

        val experts = mutableListOf<Setting>()
        val segment = prof.gpuTs == "segment"
        experts += Setting.Choice(
            "nx.ts", "GPU timing", "What the game learns about the graphics chip's work. A game can lower its resolution by it",
            listOf(Option("", "$DEFAULT (${if (segment) "each part" else "whole frames"})"), Option("segment", "Each part"), Option("submission", "Whole frames")), Prefs.gpuTs(ctx, id) ?: "",
        ) { Prefs.gpuTs(ctx, id, it.ifEmpty { null }) }
        experts += Setting.Toggle("nx.instance", "Instanced draws", "Draws equal objects together", Prefs.instancedDraws(ctx, id)) { Prefs.instancedDraws(ctx, id, it) }
        experts += Setting.Toggle("nx.classic", "Classic render passes", "An older way to draw, for drivers that need it", Prefs.classicPasses(ctx, id)) { Prefs.classicPasses(ctx, id, it) }
        experts += Setting.Toggle("nx.fp16", "Half precision", "Faster shaders with a Turnip driver", Prefs.fp16(ctx, id)) { Prefs.fp16(ctx, id, it) }
        experts += switchesPage(ctx, id)
        experts += Setting.Text("nx.env", "Environment variables", "One NAME=value on each line", Prefs.gameEnv(ctx, id), true) {
            Prefs.gameEnv(ctx, id, it.ifBlank { null })
            NxLibrary.forget(g)
        }
        NxAppSettings.shareLog(ctx, id, "nx.log", "Share the last log", "What the game wrote at its last start, to send with a report")?.let { experts += it }
        val reset = Setting.Task(
            "nx.reset", "Reset this game's settings", "Picture and performance", danger = true, confirm = "Picture and performance settings of ${g.name} go back to their defaults. Controls, language and saves stay.",
        ) { c, _, _ ->
            Prefs.resetGame(c, id)
            NxCool.forget(c, id)
            Prefs.customPicked(c, id, false)
            for (k in listOf("vk_instance", "vk_classic_rp", "vk_fp16", "vk_pso_async", "vk_skip_layers", "stretch", "picture_size")) Prefs.of(c).edit().remove(Prefs.gameKey(k, id)).commit()
            NxLibrary.of(c, key)?.let { NxLibrary.forget(it) }
            TaskResult.done("The defaults are set.")
        }
        return listOf(SettingsSection(Topic.ADVANCED, "Memory and shaders", rows), SettingsSection(Topic.ADVANCED, "For testing", experts + reset, "Change these only when something does not work."))
    }

    /** The table of the host's switches. [id] null: for every game */
    fun switchesPage(ctx: Context, id: String?): Setting {
        val n = if (id == null) AdvancedSettings.count(ctx, null) else AdvancedSettings.active(ctx, id, null).values.count { it[1] == "game" }
        return Setting.Page("nx.switches", "More switches", if (id == null) "For Switch 2 games without their own choice" else "Graphics, memory and diagnostics", if (n == 0) "" else "$n changed") { c ->
            val table = switches(c, id)
            val out = AdvancedTable.AREAS.mapNotNull { area ->
                table.filter { it.area == area }.map { switchRow(c, it, id) }.takeIf { it.isNotEmpty() }?.let { SettingsSection(Topic.ADVANCED, area, it) }
            }
            out + SettingsSection(Topic.ADVANCED, "Reset", listOf(Setting.Task(
                "nx.switches.reset", "Set all of them to automatic", "", danger = true, confirm = if (id == null) "Every switch here goes back to automatic, also the ones set for a single game." else "Every switch on this page goes back to automatic.",
            ) { x, _, _ ->
                AdvancedSettings.resetAll(x, id)
                TaskResult.done("All switches are automatic.")
            }))
        }
    }

    private fun switches(ctx: Context, id: String?): List<AdvancedTable.Row> = AdvancedTable.visible(AdvancedSettings.table(ctx), id, false, "").filter { it.editable() }

    fun switchRow(ctx: Context, r: AdvancedTable.Row, id: String?): Setting {
        val own = AdvancedSettings.own(ctx, r.name, id)
        val all = if (id == null) null else AdvancedSettings.own(ctx, r.name, null)
        val auto = if (all != null) NxRows.shared(r.optionLabel(all)) else "Automatic"
        val note = listOf(r.tryIf.let { if (it.isEmpty()) "" else "Try it if $it" }, r.warn, if (r.deflt.isEmpty()) "" else "Automatic is: ${r.deflt}").map { it.trim().trimEnd('.') }.filter(String::isNotEmpty).joinToString(". ")
        if (r.type != "number") return Setting.Choice("nx.adv." + r.name, r.title(), note, listOf(Option("", auto)) + r.options().map { Option(it[1], it[0]) }, own ?: "") {
            AdvancedSettings.set(ctx, r.name, id, it.ifEmpty { null })
        }
        val range = r.choices.substringBefore('|').trim().replace("..", " to ")
        return Setting.Task(
            "nx.adv." + r.name, r.title(), note, own?.let { r.optionLabel(it) } ?: auto, input = "${r.title()}: $range" + r.presets().let { if (it.isEmpty()) "" else ", for example ${it.joinToString()}" } + ". Empty is automatic", inputValue = own ?: "",
        ) { c, input, _ ->
            val v = input.text.trim()
            if (v.isNotEmpty() && !r.accepts(v)) return@Task TaskResult.failed("Type a number in the range $range.")
            AdvancedSettings.set(c, r.name, id, v.ifEmpty { null })
            TaskResult.done()
        }
    }

    /** The pack's own 3D sizes; none without a pack */
    private fun packScenes(g: Game): Map<String, String> = NxLibrary.pack(File(g.packDir))?.scenes ?: emptyMap()
}
