package dev.nxnative.android

import android.content.Context

/**
 * One switch that gives the phone less to do in Elden Ring: 720p, the 3D part at 62.5 % and at most 30 frames a second. These are the values
 * the game was played with in Elden Native without getting hot. It writes the game's ordinary settings, so each can still be changed by
 * hand, and the switch says what they add up to. Off brings back what was set before. While it is on, the GPU's clock also goes down
 * early when the phone gets warm (DM_VK_GPU_FLOOR_THERMAL=2, GameActivity), which no game does otherwise.
 */
internal object NxCool {
    private const val BEFORE = "er_cool_before"
    private const val FRAMES = 30
    private val OUTPUT = EldenResolution.OUTPUT.index("720")
    private val SCENE = EldenResolution.SCENE.index("62.5")

    /** At these values or below them (both lists go down). However they were set */
    fun isOn(ctx: Context, id: String?): Boolean =
        id != null && EldenResolution.supports(id) && output(ctx, id) >= OUTPUT && scene(ctx, id) >= SCENE && Prefs.paceCap(ctx, id) in 1..FRAMES

    fun choose(ctx: Context, id: String, on: Boolean) {
        if (on == isOn(ctx, id)) return
        if (on) turnOn(ctx, id) else turnOff(ctx, id)
    }

    /** The game's settings were reset: nothing is left to go back to */
    fun forget(ctx: Context, id: String) {
        Prefs.of(ctx).edit().remove(Prefs.gameKey(BEFORE, id)).commit()
    }

    private fun turnOn(ctx: Context, id: String) {
        val limit = if (Prefs.ownFpsCap(ctx, id)) Prefs.paceCap(ctx, id).toString() else ""
        val before = listOf(EldenResolution.OUTPUT.choices[output(ctx, id)], EldenResolution.SCENE.choices[scene(ctx, id)], limit)
        Prefs.of(ctx).edit().putString(Prefs.gameKey(BEFORE, id), before.joinToString("/")).commit()
        // What is lower already stays
        Prefs.resChoice(ctx, id, EldenResolution.OUTPUT, maxOf(OUTPUT, output(ctx, id)))
        Prefs.resChoice(ctx, id, EldenResolution.SCENE, maxOf(SCENE, scene(ctx, id)))
        if (Prefs.paceCap(ctx, id) !in 1..FRAMES) Prefs.fpsCap(ctx, id, FRAMES)
    }

    /** Without a note of what was before (the values were set by hand): the defaults */
    private fun turnOff(ctx: Context, id: String) {
        val before = Prefs.of(ctx).getString(Prefs.gameKey(BEFORE, id), null).orEmpty().split('/')
        Prefs.resChoice(ctx, id, EldenResolution.OUTPUT, EldenResolution.OUTPUT.chosen(before[0].ifEmpty { null }))
        Prefs.resChoice(ctx, id, EldenResolution.SCENE, EldenResolution.SCENE.index(before.getOrElse(1) { "" }))
        Prefs.fpsCap(ctx, id, before.getOrNull(2)?.toIntOrNull())
        forget(ctx, id)
    }

    private fun output(ctx: Context, id: String) = Prefs.resChoice(ctx, id, EldenResolution.OUTPUT)
    private fun scene(ctx: Context, id: String) = Prefs.resChoice(ctx, id, EldenResolution.SCENE)
}
