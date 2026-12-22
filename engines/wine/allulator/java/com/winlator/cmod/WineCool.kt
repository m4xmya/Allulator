package com.winlator.cmod

import android.app.Activity
import android.content.Context
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameProcess
import com.winlator.cmod.core.KeyValueSet
import org.json.JSONObject

/**
 * One switch that gives the phone less to do, so that it does not get so hot that it slows itself down: fewer frames, a smaller
 * picture that is enlarged again, simpler textures, a calmer screen. It writes the game's ordinary settings and remembers what
 * they were. Each can still be changed by hand, and what was changed by hand stays when the switch goes off.
 */
internal object WineCool {
    /** "1" on, "0" off, nothing: as Allulator's setting. */
    const val CHOICE = "allulatorCool"
    const val BEFORE = "allulatorCoolBefore"
    const val ALL = "allulator_cool_games"
    /** In the DirectX settings; read by DXVKConfigDialog.setEnvVars. */
    const val LOW_DETAIL = "lowDetail"
    private const val FRAMES = 30

    fun forAll(ctx: Context) = GameProcess.fresh(ctx).getBoolean(ALL, false)

    fun isOn(game: Shortcut) = game.getExtra(BEFORE).isNotEmpty()

    fun choose(ctx: Context, game: Shortcut, on: Boolean?) {
        game.putExtra(CHOICE, on?.let { if (it) "1" else "0" })
        settle(ctx, game)
    }

    /** Makes the game's settings those that are wanted now. The caller saves. @return false: they were that already */
    fun settle(ctx: Context, game: Shortcut): Boolean {
        val want = game.getExtra(CHOICE).let { if (it.isEmpty()) forAll(ctx) else it == "1" }
        if (want == isOn(game)) return false
        if (want) turnOn(game) else turnOff(game)
        return true
    }

    private fun turnOn(game: Shortcut) {
        val limit = if (game.getExtra("nativeFpsLimiterEnabled") == "0") 0 else game.getExtra("nativeFpsLimit").toIntOrNull() ?: 0
        val before = JSONObject()
        fun set(key: String, value: String?) {
            before.put(key, JSONObject().put("was", game.getExtra(key)).put("now", value.orEmpty()))
            game.putExtra(key, value)
        }
        if (limit !in 1..FRAMES) { set("nativeFpsLimit", "$FRAMES"); set("nativeFpsLimiterEnabled", null) }
        smaller(game.getExtra("screenSize", game.container.screenSize))?.let { set("screenSize", it) }
        if (!game.useDisplayX && !game.rendererNative && game.rendererFilterMode == 0) { set("graphicsFilterMode", null); set("rendererFilterMode", "2") }
        detail(game, "1")
        game.putExtra(BEFORE, before.toString())
    }

    private fun turnOff(game: Shortcut) {
        val before = runCatching { JSONObject(game.getExtra(BEFORE)) }.getOrDefault(JSONObject())
        for (key in before.keys()) {
            val change = before.getJSONObject(key)
            if (game.getExtra(key) == change.getString("now")) game.putExtra(key, change.getString("was").ifEmpty { null })
        }
        detail(game, "0")
        game.putExtra(BEFORE, null)
    }

    private fun detail(game: Shortcut, value: String) {
        val config = KeyValueSet(game.getExtra("dxwrapperConfig", game.container.dxWrapperConfig))
        config.put(LOW_DETAIL, value)
        game.putExtra("dxwrapperConfig", config.toString())
    }

    /** One step down, in the same shape. null: it is small already */
    fun smaller(size: String): String? {
        val (w, h) = WineGameSettings.resolution(size)?.split('x')?.map { it.toInt() } ?: return null
        val lower = listOf(1080, 720, 540).firstOrNull { it < h } ?: return null
        return "${w * lower / h / 2 * 2}x$lower"
    }

    /** At 30 frames a second the screen has nothing to show at 165 Hz. @return the screen's rate during this game */
    @JvmStatic fun screen(activity: Activity, game: Shortcut?, rate: Float): Float {
        if (game == null || !isOn(game) || game.getExtra("frameGen") == "1") return rate
        val display = activity.display ?: return rate
        val now = display.mode
        val calm = display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && it.refreshRate > 59f }
            .minByOrNull { it.refreshRate } ?: return rate
        activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = calm.modeId; preferredRefreshRate = calm.refreshRate }
        return calm.refreshRate
    }
}
