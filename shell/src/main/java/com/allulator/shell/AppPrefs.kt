package com.allulator.shell

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.allulator.core.SharedDefaults
import com.allulator.ui.Accent
import com.allulator.ui.SoundSet
import com.allulator.ui.ThemeChoice
import com.allulator.ui.UiSounds
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class HomeView(val label: String) { GRID("Grid"), CAROUSEL("One row") }

/** Allulator's own settings (the engines keep theirs). Each one is Compose state too, so a screen that reads it follows it. */
class AppPrefs(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("allulator", Context.MODE_PRIVATE)

    /** The version of the agreement the person agreed to, 0 = none. */
    var agreement by number("agreement")
    var homeView by enum("home_view", HomeView.GRID)
    /** Home keeps the games of each platform together. */
    var byPlatform by flag("home_platforms", false)
    var theme by enum("theme", ThemeChoice.DARK)
    /** The icon's colour and the app's. Kept with the shared settings: the menu over a game is drawn in the game's own process. */
    var accent by Pref(Accent.of(context)) { SharedDefaults.prefs(context).edit().putString(SharedDefaults.ACCENT, it.name).commit() }
    var sounds by enum("sounds", SoundSet.DEFAULT)
    /** How loud they are, in percent. */
    var loud by number("sounds_loud", UiSounds.DEFAULT_LOUD)
    /** A game was started and nobody has come back yet. */
    var away by flag("away", false)
    /** The person's own SteamGridDB key (Q5). Empty: no artwork is fetched. */
    var steamGridDbKey by text("steamgriddb_key")
    var fetchArt by flag("fetch_art", true)
    /** uid of the game Home last had in focus */
    var lastFocused by text("last_focused")
    /** Ask GitHub once a day whether there is a newer Allulator. */
    var updates by flag("updates", true)
    /** The day (since 1970) of the last look, and the version the person has been told about. */
    var updateDay by number("update_day")
    var updateTold by text("update_told")
    /** The person has been told that the phone's performance mode is off. */
    var performanceTold by flag("performance_told", false)
    /** The folder games were last added from */
    var lastFolder by text("last_folder")

    private fun text(key: String) = Pref(prefs.getString(key, "") ?: "") { prefs.edit().putString(key, it).apply() }
    private fun number(key: String, default: Int = 0) = Pref(prefs.getInt(key, default)) { prefs.edit().putInt(key, it).apply() }
    private fun flag(key: String, default: Boolean) = Pref(prefs.getBoolean(key, default)) { prefs.edit().putBoolean(key, it).apply() }
    private inline fun <reified E : Enum<E>> enum(key: String, default: E) =
        Pref(enumValues<E>().firstOrNull { it.name == prefs.getString(key, null) } ?: default) { prefs.edit().putString(key, it.name).apply() }

    private class Pref<T>(first: T, private val save: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        private var state by mutableStateOf(first)
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (state == value) return
            state = value
            save(value)
        }
    }
}
