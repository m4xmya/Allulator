package com.K1rAQu.Machlator

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import com.allulator.core.GpuDrivers
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import kotlin.concurrent.thread

/**
 * One game's settings. Made and read with the game selected ([MacBridge.withGame]); every change selects it again, because another
 * game's page may have been opened in between.
 */
internal class MacGameSettings(private val ctx: Context, private val e: GameEntry) {
    private val p: SharedPreferences = MacPrefs.game(ctx, e.id)
    private val s: LiveSettings = LiveSettings.load(ctx)
    private val dataDir: File = GameLibrary.dataDir(ctx, e.id)
    private val contents = File(e.appDir, "Contents")
    private val rows = SettingRows(ctx, e.id)
    /** Those that the menu of the running game has too. */
    val live = MacRows(ctx, rows, s, Found(e.profileId, MetalFxProbe.hasRun(dataDir), ::hasOwnFrameGeneration, Components.lsfgDll(ctx).isFile,
        npu = Components.npuPossible(), nfru = Components.npuPack(ctx) != null && NfruFile.installed(ctx.macFilesDir)))

    fun sections(): List<SettingsSection> {
        MacPrefs.migrate(ctx, e)
        return listOf(
            SettingsSection(Topic.PICTURE, "Graphics", live.gamePicture() + listOfNotNull(packed())),
            SettingsSection(Topic.PICTURE, "Resolution", listOf(resolution()) + live.shape()),
            SettingsSection(Topic.PICTURE, "Sharper picture", live.sharper()),
            SettingsSection(Topic.PICTURE, "Frame generation", live.frameGeneration()),
            SettingsSection(Topic.PICTURE, "Textures and detail", detail()),
            SettingsSection(Topic.PICTURE, "Numbers over the game", live.numbers()),
            recordings().section(),
            SettingsSection(Topic.PERFORMANCE, "Speed", live.speed()),
            SettingsSection(Topic.PERFORMANCE, "Heat and battery", live.heat()),
            SettingsSection(Topic.PERFORMANCE, "GPU driver", listOf(driver())),
            SettingsSection(Topic.PERFORMANCE, "Shaders", shaders()),
            SettingsSection(Topic.PERFORMANCE, "Processor and memory", listOf(live.cores(), memory(), coldMemory())),
            SettingsSection(Topic.CONTROLS, "Touch controls", live.touch()),
            SettingsSection(Topic.CONTROLS, "Mouse and camera", live.mouse()),
            SettingsSection(Topic.CONTROLS, "Gyroscope", live.gyro()),
            SettingsSection(Topic.CONTROLS, "Controller", live.controller()),
            SettingsSection(Topic.SAVES, "Saves", MacSaves(ctx, e).rows()),
            SettingsSection(Topic.STORAGE, "Files", files()),
            SettingsSection(Topic.SYSTEM, "Starting the game", starting()),
            SettingsSection(Topic.ADVANCED, "Details", MacAdvancedSettings(ctx, e, p, dataDir, live).rows()),
        ).filter { it.items.isNotEmpty() }
    }

    // ---- picture ----

    /** A console's game that was packed on the phone: what its packer lets the player choose, kept in the game's own folder. */
    private fun packed(): Setting? {
        if (!NxNativeGames.isOne(e)) return null
        return Setting.Page("packed_game", "What this packed game offers", "", "", rows.page { packedPage() })
    }

    private fun packedPage(): List<SettingsSection> {
        val nx = NxNativeFiles.Settings(File(e.appDir), false)
        if (nx.rows.isEmpty()) return listOf(SettingsSection(Topic.PICTURE, "", listOf(Setting.Info("packed_none", "Nothing to choose yet",
            "Open the program that packed this game once: it writes the list into the game."))))
        fun choose(r: NxNativeFiles.Row, value: String) =
            require(NxNativeFiles.Settings(File(e.appDir), false).choose(r, value)) { "The game's folder cannot be written to." }
        return nx.rows.filter { nx.shown(it) }.groupBy { it.section }.map { (section, all) -> SettingsSection(Topic.PICTURE, section, all.map { r ->
            val key = "packed_${r.name}"
            val now = nx.value(r)
            when {
                nx.fixed(r) -> Setting.Info(key, r.label, "${r.values.firstOrNull { it.first == now }?.second ?: now}. Set by a line in the game's env.txt.")
                r.toggle -> Setting.Toggle(key, r.label, r.note, now == r.values[0].first) { choose(r, r.values[if (it) 0 else 1].first) }
                else -> Setting.Choice(key, r.label, r.note, r.values.map { Option(it.first, it.second) }, now) { choose(r, it) }
            }
        }) }
    }

    fun recordings() = MacRecordings(ctx, e, s, rows, live)

    private fun resolution(): Setting = rows.pref("render_height", "Resolution", "The size the game draws at. Lower is faster.",
        GameActivity.RESOLUTIONS.map { (name, w, h) -> Option("$h", name, "$w × $h") }, "${MacPrefs.renderHeight(p)}") {
        putInt(LogStorage.KEY_RENDER_HEIGHT, it.toInt())
    }

    /** What the game's files say about MetalFX. Reading them takes a while the first time: the row then comes with the next visit. */
    private fun hasOwnFrameGeneration(): Boolean {
        if (GameProfiles.hasGameFrameGeneration(e.profileId)) return true
        val cache = File(dataDir, "metalfx.txt")
        MetalFxProbe.cached(cache)?.let { return it.frameInterpolation }
        if (!e.isNet) thread(isDaemon = true, name = "mac-metalfx") { runCatching { MetalFxProbe.forGame(File(e.appDir), cache) } }
        return false
    }

    private fun detail(): List<Setting> {
        val ram = MacPrefs.deviceRamMb
        val profile = GameProfiles.hasMemoryProfile(e.bundleId)
        val byItself = GameProfiles.textureSideByItself(e.bundleId, ram)
        return listOfNotNull(
            rows.pref("texture_max_side", "Texture quality", "Lower it if the game closes by itself.",
                listOf(Option("", "Automatic", if (byItself > 0) "Up to $byItself pixels for this game" else "Full"), Option("0", "Full"),
                    Option("1024", "High", "Up to 1024 pixels"), Option("512", "Medium", "Up to 512 pixels"), Option("256", "Low", "Up to 256 pixels")),
                MacPrefs.textureSide(p)?.toString() ?: "") {
                if (it.isEmpty()) remove(LogStorage.KEY_TEXTURE_MAX) else putInt(LogStorage.KEY_TEXTURE_MAX, it.toInt())
            },
            if (profile) rows.prefToggle("sparse_heaps", "Take memory only where it is used", "Turn it off if the picture " +
                "has errors or the game hangs. Needs a Turnip driver.", MacPrefs.sparseHeaps(p, e)) {
                putBoolean(LogStorage.KEY_SPARSE_HEAPS, it)
            } else null,
            if (unreal5()) rows.toggle("nanite_off", "Simpler models", "Faster, with coarser edges. Try it when the picture stays black.", s.naniteOff) { naniteOff = it } else null,
            live.hdr(),
        )
    }

    private fun unreal5() = e.engine == "UE5" || e.engine.startsWith("UE 5")

    // ---- performance ----

    private fun driver(): Setting {
        val drivers = DriverStore.list(ctx)
        val default = MacPrefs.defaultDriver(ctx).let { id -> drivers.firstOrNull { it.id == id }?.name ?: PHONE }
        return rows.pref("vk_driver", "GPU driver", "Try another one if the picture is wrong or the game closes.",
            listOf(Option("*", "Same as Allulator's setting", default), Option(GpuDrivers.SYSTEM, PHONE)) + drivers.map { Option(it.id, it.name, it.driverVersion) },
            when (val own = MacPrefs.ownDriver(ctx, e.id)) { null -> "*"; "" -> GpuDrivers.SYSTEM; else -> own }) {
            when (it) {
                "*" -> remove(LogStorage.KEY_VK_DRIVER)
                GpuDrivers.SYSTEM -> putString(LogStorage.KEY_VK_DRIVER, DriverStore.SYSTEM_ID)
                else -> putString(LogStorage.KEY_VK_DRIVER, it)
            }
        }
    }

    private fun shaders(): List<Setting> {
        val cache = File(dataDir, "shader_cache")
        val states = File(cache, "pso_library")
        val all = MacFiles.size(cache)
        val compiled = all - MacFiles.size(states)
        val faults = faultFiles(cache)
        fun clear(whole: Boolean) = work {
            val ok = if (whole) cache.deleteRecursively()
                else cache.listFiles().orEmpty().filter { it.name != "pso_library" && it.name != "hot_pipelines.txt" }.map { it.deleteRecursively() }.all { it }
            if (ok) TaskResult.done("Cleared") else TaskResult.failed("Some files could not be deleted.")
        }
        return listOfNotNull(
            rows.choice("startup_build", "Prepare before the game starts", "What was drawn before is made ready, so it does not stutter.", listOf(
                Option("${LiveSettings.START_LEAST}", "As little as possible", "Fastest start"),
                Option("${LiveSettings.START_EFFECTS}", "Also fire, smoke and sparks"),
                Option("${LiveSettings.START_REST_IN_GAME}", "The rest while you play", "Recommended"),
                Option("${LiveSettings.START_ALL}", "Everything", "Longest start after an update")), s.startupBuild) { startupBuild = it },
            rows.choice("compile_mode", "How hard it works on that", "Slower keeps the phone cooler.", listOf(Option("${LiveSettings.COMPILE_FAST}", "Fast"),
                Option("${LiveSettings.COMPILE_BALANCED}", "Balanced"), Option("${LiveSettings.COMPILE_QUIET}", "Cool")), s.compileMode) { compileMode = it },
            if (unreal5()) rows.toggle("pso_precache_off", "Skip the game's own preparation", "Much shorter loading and less memory, but new things may appear a moment late.", s.psoPrecacheOff) { psoPrecacheOff = it } else null,
            MacShaders(ctx, e, dataDir).row(::compile),
            if (compiled > 0) Setting.Task("clear_shaders", "Clear prepared shaders", "Try it when the picture is wrong.",
                sizeText(compiled), confirm = "Clear ${sizeText(compiled)} of prepared shaders? The next start takes longer.", run = clear(false)) else null,
            if (all > 0) Setting.Task("clear_shaders_all", "Clear everything about shaders", "",
                sizeText(all), danger = true, confirm = "Clear all ${sizeText(all)}? The game may stutter again until it has drawn everything once more.", run = clear(true)) else null,
            if (faults.isNotEmpty()) Setting.Task("gpu_faults", "Bring back switched-off effects", "Some effects were turned off because the GPU failed on them, so the " +
                "picture may be incomplete.", run = work {
                    if (faults.map { it.delete() || !it.exists() }.all { it }) TaskResult.done("They are back from the next start") else TaskResult.failed("The list could not be deleted.")
                }) else null,
        )
    }

    private fun faultFiles(cache: File): List<File> =
        cache.listFiles { f -> f.isDirectory && f.name.matches(Regex("v\\d+")) }.orEmpty().map { File(it, "gpu_faults.txt") }.filter { it.isFile && it.length() > 0 }

    /** A run that only prepares the shaders. */
    private fun compile(a: Activity) = MacLaunch.later(a, e.id) { MacLaunch.play(a.applicationContext, it, warmup = true) }

    private fun memory(): Setting = rows.choice("game_ram", "Memory the game sees", "Less makes some games choose smaller textures.",
        MacPrefs.ramOptions().map { if (it == 0) Option("0", "What the phone has") else Option("$it", "${it / 1024} GB") }, MacPrefs.gameRamMb(s)) { gameRamMb = it }

    private fun coldMemory(): Setting = rows.prefToggle("cold_memory", "Move unused memory to storage", "For games that close by themselves. Needs several GB of free space.",
        MacPrefs.coldMemory(p, e)) { putBoolean(LogStorage.KEY_COLD_MEMORY, it) }

    // ---- files and start ----

    private fun files(): List<Setting> {
        val scan = LogCleanup.scan(ctx, e, GameRemoval.gameRunning(ctx))
        val all = GameLibrary.load(ctx)
        val parts = GameLibrary.partsOf(all).values.count { it == e.id }
        return listOfNotNull(
            Setting.Info("folder", if (e.isNet) "The game is on a PC" else "Folder of the game", MacBridge.place(ctx, e)),
            if (scan.items.isEmpty()) null else MacFiles.logsTask("Delete this game's logs", "", scan) {
                LogCleanup.scan(it, e, GameRemoval.gameRunning(it))
            },
            if (parts == 0) null else Setting.Toggle("show_parts", "Show its other programs", "This game brings $parts more. They get tiles of their own.",
                GameLibrary.showsParts(ctx, e.id)) { GameLibrary.setShowsParts(ctx, e.id, it) },
        )
    }

    private fun starting(): List<Setting> {
        val targets = runCatching { MacBundles.launchTargets(File(e.appDir), File(e.exePath)) }.getOrDefault(emptyList())
        val java = File(contents, "Java").isDirectory || File(contents, "PlugIns").listFiles().orEmpty().any { File(it, "Contents/Home").isDirectory }
        val preset = GameProfiles.javaOptionsByItself(e.bundleId, MacPrefs.deviceRamMb)
        return listOfNotNull(
            if (targets.size < 2) null else rows.pref("launch_target", "What to start", "",
                listOf(Option("", "Ask every time")) + targets.map { Option(it.file.absolutePath, MacLaunch.label(it)) },
                (p.getString(MacPrefs.LAUNCH_TARGET, "") ?: "").takeIf { t -> targets.any { it.file.absolutePath == t } } ?: "") {
                if (it.isEmpty()) remove(MacPrefs.LAUNCH_TARGET) else putString(MacPrefs.LAUNCH_TARGET, it)
            },
            rows.text("launch_options", "Launch options", "For example -windowed. Put a value with spaces in quotes.", LogStorage.KEY_LAUNCH_OPTIONS, p, true),
            if (java) rows.text("java_options", "Java options", if (preset.isEmpty()) "For example -Xmx2g. Clear this if the game stops starting."
                else "The game already gets $preset. What you type here wins.", LogStorage.KEY_JAVA_OPTIONS, p, true) else null,
            if (MacPrefs.isAppStoreGame(e, p)) Setting.Task("mac_address", "Address of your Mac", "A game from the App Store only runs with the network address of the Mac it was " +
                "downloaded on. On the Mac: System Settings, Wi-Fi or Ethernet, Details, Hardware.", MacPrefs.macAddress(ctx, p), input = "Address, like a4:83:e7:12:34:56",
                inputValue = MacPrefs.macAddress(ctx, p)) { c, input, _ -> setMacAddress(c, input.text.trim()) } else null,
            if (hasSteam()) rows.prefToggle("steam_drm_free", "Start without Steam", "The game starts offline, without achievements, friends or " +
                "online play. Some games refuse to start without it.", p.getBoolean(LogStorage.KEY_STEAM_DRM_FREE, false)) {
                putBoolean(LogStorage.KEY_STEAM_DRM_FREE, it)
            } else null,
            if (hasDiscord()) rows.prefToggle("discord_stub", "Turn off the game's Discord link", "It does not work on a phone and can make the game close.",
                p.getBoolean(LogStorage.KEY_DISCORD_STUB, true)) { putBoolean(LogStorage.KEY_DISCORD_STUB, it) } else null,
        )
    }

    private fun setMacAddress(c: Context, typed: String): TaskResult {
        if (typed.isNotEmpty() && !MacPrefs.isMacAddress(typed)) return TaskResult.failed("That is not an address. It has 12 digits and letters from A to F, like a4:83:e7:12:34:56.")
        p.edit().putString(LogStorage.KEY_MAC_ADDRESS, typed).apply()
        // The same Mac for the next game from there; cleared here means none anywhere, or the old one would come back.
        c.getSharedPreferences(LogStorage.PREFS_NAME, Context.MODE_PRIVATE).edit().putString(LogStorage.KEY_LAST_MAC_ADDRESS, typed).apply()
        return TaskResult.done()
    }

    /** MainActivity.hasSteamApi: the game brings Steam's library. */
    private fun hasSteam(): Boolean {
        if (e.store == "Steam" || e.installedBy == "steam") return true
        fun brings(c: File) = listOf("PlugIns", "Frameworks", "MacOS").any { d -> File(c, d).list().orEmpty().any { it.equals("steam_api.bundle", true) || it.equals("libsteam_api.dylib", true) } }
        return File(contents, "MacOS/steam_appid.txt").exists() || File(contents, "Game/steam_appid.txt").exists() || brings(contents) ||
            File(contents, "Game").listFiles().orEmpty().any { it.name.endsWith(".app") && brings(File(it, "Contents")) }
    }

    private fun hasDiscord() = listOf("MacOS", "Frameworks").any { d ->
        File(contents, d).list().orEmpty().any { it.contains("discord", true) && it.endsWith(".dylib", true) }
    }

    companion object {
        const val PHONE = "The phone's own driver"

        /** Work on files the running game may have open. */
        fun work(run: (Context) -> TaskResult) = com.allulator.core.TaskRun { c, _, _ ->
            if (GameRemoval.gameRunning(c)) TaskResult.failed("Quit the running game first.") else run(c)
        }
    }
}
