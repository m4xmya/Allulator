package com.allulator.retro

import com.allulator.core.EngineId
import com.allulator.ui.PlatformLook

/**
 * The consoles. All but the PS Vita run on the one host (host/): each is a core with its own options, files and controller. A new one is a
 * row here, its library in the build, and its list of settings (tools/options.py). The PS Vita's core brings a window of its own
 * ([VitaActivity]) and installs its games ([VitaBridge]).
 *
 * @param library the core, in the app's library folder
 * @param option what its settings' names begin with
 * @param endings the files its games come in
 * @param device the controller the core is told is there, or -1 for its own choice
 * @param players how many controllers it can have
 */
enum class Console(
    val id: EngineId, val look: PlatformLook, val library: String, val option: String, val endings: Set<String>, val device: Int, val players: Int,
) {
    PS1(EngineId.PS1, PlatformLook.PS1, "libps1core.so", "swanstation_", setOf("cue", "chd", "pbp", "ecm", "mds", "m3u", "iso", "img", "bin", "exe"), PS1_DUALSHOCK, 8),
    PS2(EngineId.PS2, PlatformLook.PS2, "libps2core.so", "armsx2_", setOf("iso", "chd", "cso", "zso", "ciso", "bin", "img", "mdf", "nrg", "gz", "m3u", "elf"), ANALOG, 8),
    PSP(EngineId.PSP, PlatformLook.PSP, "libpspcore.so", "ppsspp_", setOf("iso", "cso", "chd", "pbp", "elf", "prx"), -1, 1),
    VITA(EngineId.VITA, PlatformLook.VITA, "libvitacore.so", "vita3k_", setOf("vpk", "zip", "pkg"), -1, 4),
    N64(EngineId.N64, PlatformLook.N64, "libn64core.so", "mupen64plus-", setOf("z64", "n64", "v64", "bin", "zip"), -1, 4),
    DS(EngineId.DS, PlatformLook.DS, "libdscore.so", "melonds_", setOf("nds", "dsi", "ids", "zip"), -1, 1),
    N3DS(EngineId.N3DS, PlatformLook.N3DS, "lib3dscore.so", "citra_", setOf("3ds", "cci", "cxi", "app", "3dsx", "zcci", "zcxi", "z3dsx", "elf", "axf", "cia", "zip"), -1, 1),
    GAMECUBE(EngineId.GAMECUBE, PlatformLook.GAMECUBE, "libgccore.so", "dolphin_", setOf("iso", "rvz", "gcm", "ciso", "gcz", "wia", "tgc", "m3u", "dol", "elf", "wbfs"), PAD, 4),
    GBC(EngineId.GBC, PlatformLook.GBC, "libgbcore.so", "mgba_", setOf("gbc", "gb", "sgb", "zip"), -1, 1),
    GBA(EngineId.GBA, PlatformLook.GBA, "libgbcore.so", "mgba_", setOf("gba", "zip"), -1, 1),
    ;

    val key: String get() = id.key
    /** One to hold in the hands. */
    val small: Boolean get() = this == PSP || this == VITA || this == DS || this == N3DS || this == GBC || this == GBA
    /** One of its screens can be touched. */
    val touched: Boolean get() = this == VITA || this == DS || this == N3DS
    val hasDiscs: Boolean get() = this == PS1 || this == PS2 || this == PSP || this == GAMECUBE
    /** Its games are drawn with the phone's GPU, so another driver for it can help. */
    val usesGpu: Boolean get() = this != DS && this != GBC && this != GBA
    /** Its core comes with files of its own (assets/retro/system_<console>.zip). */
    val hasFiles: Boolean get() = this == PS2 || this == PSP || this == GAMECUBE
    /** Its cheats are in files, which its core reads once at the start. */
    val cheatFiles: Boolean get() = this == PS2 || this == N3DS || this == GAMECUBE
    /** Its list of settings: both kinds of Game Boy have the same core. */
    val list: String get() = "retro/options_${if (this == GBC || this == GBA) "gb" else key}.json"

    companion object {
        fun of(key: String?): Console? = entries.firstOrNull { it.key == key }
    }
}

/** RETRO_DEVICE_JOYPAD: a pad, whatever the console calls its own. */
private const val PAD = 1

/** RETRO_DEVICE_ANALOG: a pad with two sticks. */
private const val ANALOG = 5

/** The PlayStation's core has several pads with sticks and wants the exact one: RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_ANALOG, 0). With any other number it plugs in none. */
private const val PS1_DUALSHOCK = (1 shl 8) or ANALOG
