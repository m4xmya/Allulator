package com.K1rAQu.Machlator

import android.content.Context
import android.content.SharedPreferences
import com.allulator.core.Option
import com.allulator.core.Sections
import com.allulator.core.Setting
import com.allulator.core.SettingsSection

/** Rows whose setters write one game's [LiveSettings] file or its preferences. */
internal class SettingRows(private val ctx: Context, private val id: String) {
    /** The file is read again before each change: the running game writes it too. */
    fun live(change: LiveSettings.() -> Unit) {
        MacBridge.withGame(ctx, id) { LiveSettings.load(ctx).apply(change).save(ctx) }
    }

    private fun edit(change: SharedPreferences.Editor.() -> Unit) = MacPrefs.game(ctx, id).edit().apply(change).apply()

    fun toggle(key: String, title: String, note: String, value: Boolean, change: LiveSettings.(Boolean) -> Unit): Setting =
        Setting.Toggle(key, title, note, value) { v -> live { change(v) } }

    fun range(key: String, title: String, note: String, min: Int, max: Int, step: Int, value: Int, unit: String, change: LiveSettings.(Int) -> Unit): Setting =
        Setting.Range(key, title, note, min, max, step, value, unit) { v -> live { change(v.coerceIn(min, max)) } }

    fun choice(key: String, title: String, note: String, options: List<Option>, value: Int, change: LiveSettings.(Int) -> Unit): Setting =
        Setting.Choice(key, title, note, options, "$value") { v -> v.toIntOrNull()?.let { n -> live { change(n) } } }

    fun choice(key: String, title: String, note: String, options: List<Option>, value: String, change: LiveSettings.(String) -> Unit): Setting =
        Setting.Choice(key, title, note, options, value) { v -> live { change(v) } }

    /** A setting that Allulator has for all games ([LiveSettings.followsAllulator]); [shared] is its value there. */
    fun shared(key: String, title: String, note: String, options: List<Option>, now: LiveSettings, value: Int, shared: Int, change: LiveSettings.(Int) -> Unit): Setting {
        val same = Option("", "Same as Allulator's setting", options.firstOrNull { it.value == "$shared" }?.label ?: "")
        return Setting.Choice(key, title, note, listOf(same) + options, if (now.followsAllulator(key)) "" else "$value") { v ->
            live { v.toIntOrNull()?.let { change(it) } ?: followAllulator(key) }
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
