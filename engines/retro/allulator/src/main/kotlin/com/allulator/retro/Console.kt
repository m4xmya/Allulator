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
    ;

    val key: String get() = id.key
    /** One to hold in the hands: with two shoulder buttons, and no clicks in its sticks. */
    val small: Boolean get() = this == PSP || this == VITA

    companion object {
        fun of(key: String?): Console? = entries.firstOrNull { it.key == key }
    }
}

/** RETRO_DEVICE_ANALOG: a pad with two sticks. */
private const val ANALOG = 5

/** The PlayStation's core has several pads with sticks and wants the exact one: RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_ANALOG, 0). With any other number it plugs in none. */
private const val PS1_DUALSHOCK = (1 shl 8) or ANALOG
