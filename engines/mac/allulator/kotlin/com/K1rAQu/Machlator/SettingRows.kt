package com.K1rAQu.Machlator

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import com.allulator.core.Option
import com.allulator.core.Sections
import com.allulator.core.Setting
import com.allulator.core.SettingsSection

/** Rows whose setters write one game's [LiveSettings] file or its preferences. The menu of a running game has them write what is in use. */
internal open class SettingRows(protected val ctx: Context, private val id: String) {
    /** Changes the settings for the row [key]. The file is read again before each change: the running game writes it too. */
    open fun live(key: String, change: LiveSettings.() -> Unit) {
        MacBridge.withGame(ctx, id) { LiveSettings.load(ctx).apply(change).save(ctx) }
    }

    /** The game's layouts of touch buttons. */
    open fun layouts(): ControlProfiles = ControlStore.load(ctx)

    open fun <T> changeLayouts(change: ControlProfiles.() -> T): T? = MacBridge.withGame(ctx, id) {
        val all = ControlStore.load(ctx)
        all.change().also { ControlStore.save(ctx, all) }
    }

    /** The running game keeps its layouts in memory and would write over what is changed here. */
    open fun editLayout(a: Activity) {
        if (GameRemoval.gameRunning(a) && MacPrefs.started(a) == id)
            Toast.makeText(a, "This game is running. Change the buttons in its own menu, or quit it first.", Toast.LENGTH_LONG).show()
        else a.startActivity(LayoutActivity.of(a, id))
    }

    /** A page of live rows, read anew each time. */
    open fun livePage(read: MacRows.() -> List<SettingsSection>): Sections = page { live.read() }

    private fun edit(change: SharedPreferences.Editor.() -> Unit) = MacPrefs.game(ctx, id).edit().apply(change).apply()

    fun toggle(key: String, title: String, note: String, value: Boolean, change: LiveSettings.(Boolean) -> Unit): Setting =
        Setting.Toggle(key, title, note, value) { v -> live(key) { change(v) } }

    fun range(key: String, title: String, note: String, min: Int, max: Int, step: Int, value: Int, unit: String, change: LiveSettings.(Int) -> Unit): Setting =
        Setting.Range(key, title, note, min, max, step, value, unit) { v -> live(key) { change(v.coerceIn(min, max)) } }

    fun choice(key: String, title: String, note: String, options: List<Option>, value: Int, warning: String = "", change: LiveSettings.(Int) -> Unit): Setting =
        Setting.Choice(key, title, note, options, "$value", warning) { v -> v.toIntOrNull()?.let { n -> live(key) { change(n) } } }

    fun choice(key: String, title: String, note: String, options: List<Option>, value: String, warning: String = "", change: LiveSettings.(String) -> Unit): Setting =
        Setting.Choice(key, title, note, options, value, warning) { v -> live(key) { change(v) } }

    /** A setting that Allulator has for all games ([LiveSettings.followsAllulator]); [shared] is its value there. */
    fun shared(key: String, title: String, note: String, options: List<Option>, now: LiveSettings, value: Int, shared: Int, change: LiveSettings.(Int) -> Unit): Setting {
        val same = Option("", "Same as Allulator's setting", options.firstOrNull { it.value == "$shared" }?.label ?: "")
        return Setting.Choice(key, title, note, listOf(same) + options, if (now.followsAllulator(key)) "" else "$value") { v ->
            live(key) {
                change(v.toIntOrNull() ?: shared)
                if (v.isEmpty()) followAllulator(key)
            }
        }
    }

    fun pref(key: String, title: String, note: String, options: List<Option>, value: String, change: SharedPreferences.Editor.(String) -> Unit): Setting =
        Setting.Choice(key, title, note, options, value) { v -> edit { change(v) } }

    fun prefToggle(key: String, title: String, note: String, value: Boolean, change: SharedPreferences.Editor.(Boolean) -> Unit): Setting =
        Setting.Toggle(key, title, note, value) { v -> edit { change(v) } }

    fun text(key: String, title: String, note: String, pref: String, p: SharedPreferences, multiline: Boolean): Setting =
        Setting.Text(key, title, note, p.getString(pref, "") ?: "", multiline) { v -> edit { putString(pref, v.trim()) } }

    /** A page that reads the game's settings anew each time. */
    fun page(read: MacGameSettings.() -> List<SettingsSection>) = Sections { c ->
        MacBridge.withGame(c, id) { MacGameSettings(c.applicationContext, it).read() } ?: emptyList()
    }
}
