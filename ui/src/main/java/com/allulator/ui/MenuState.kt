package com.allulator.ui

import android.app.Activity
import android.os.Handler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.allulator.core.ActivityAction
import com.allulator.core.GameMenuSource
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.core.Topic
import java.util.concurrent.Executors

/** What lies over the menu's rows. */
internal sealed class MenuPage(val title: String) {
    val scroll = LazyListState()
    val place = Place()
    class Rows(val page: Setting.Page) : MenuPage(page.title) { var sections by mutableStateOf(emptyList<SettingsSection>()) }
    class Choose(val setting: Setting.Choice) : MenuPage(setting.title)
    class Type(title: String, val value: String, val multiline: Boolean, val note: String = "", val then: (String) -> Unit) : MenuPage(title)
    class Ask(title: String, val text: String, val yes: String, val danger: Boolean, val then: () -> Unit) : MenuPage(title)
    class Note(title: String, val text: String) : MenuPage(title)
    class Work(title: String) : MenuPage(title), Progress {
        var step by mutableStateOf("")
        var percent by mutableIntStateOf(-1)
        var stopping by mutableStateOf(false)
        internal lateinit var main: Handler
        override fun step(text: String, percent: Int) { main.post { step = text; this.percent = percent } }
        override fun cancelled() = stopping
    }
}

/** The menu's state and what its rows do. Main thread, except for the work of a task. */
internal class MenuState(
    val activity: Activity, val source: GameMenuSource, private val main: Handler, private val closeMenu: () -> Unit,
) : RowActions {
    var shown by mutableStateOf(false)
    var sections by mutableStateOf(emptyList<SettingsSection>()); private set
    var paused by mutableStateOf(false); private set
    var status by mutableStateOf(emptyList<String>())
    var message by mutableStateOf<String?>(null)
    private var chosen by mutableStateOf<Topic?>(null)
    val pages = mutableStateListOf<MenuPage>()
    val scroll = LazyListState()
    val place = Place()
    private val worker = lazy { Executors.newSingleThreadExecutor() }

    val topics: List<Topic> get() = sections.map { it.topic }.distinct().sorted()
    /** The one that is shown. It stays the same when the menu is opened again. */
    val topic: Topic? get() = chosen?.takeIf { it in topics } ?: topics.firstOrNull()

    fun open() {
        if (pages.none { it is MenuPage.Work }) pages.clear()
        message = null
        read()
        shown = true
    }

    fun end() { if (worker.isInitialized()) worker.value.shutdown() }

    fun read() {
        sections = source.sections().filter { it.items.isNotEmpty() || it.note.isNotEmpty() }
        paused = source.paused
        status = source.status()
        pages.forEach { if (it is MenuPage.Rows) it.sections = it.page.sections.read(activity) }
    }

    fun show(topic: Topic) { chosen = topic }

    fun turn(step: Int) {
        if (pages.isNotEmpty() || topics.size < 2) return
        show(topics[(topics.indexOf(topic) + step).coerceIn(topics.indices)])
    }

    fun back() {
        when (val top = pages.lastOrNull()) {
            null -> closeMenu()
            is MenuPage.Work -> top.stopping = true
            else -> leave(top)
        }
    }

    fun leave(page: MenuPage) { pages.remove(page) }

    /** A tap beside the menu. Work that runs goes on, and its page is there when the menu is opened again. */
    fun out() = closeMenu()

    fun pause() { source.pause(!source.paused); read() }

    fun askLeave() { pages += MenuPage.Ask("Close the game?", source.leaveNote, "Close the game", true) { closeMenu(); source.leave() } }

    // ---- what the rows do ----

    override fun change(set: () -> Unit) {
        // the engines say this way what is wrong with a value
        try { set() } catch (e: IllegalArgumentException) { message = e.message } catch (e: IllegalStateException) { message = e.message }
        read()
    }

    override fun choose(setting: Setting.Choice) { pages += MenuPage.Choose(setting) }

    override fun type(setting: Setting.Text) { pages += MenuPage.Type(setting.title, setting.value, setting.multiline, setting.note) { v -> change { setting.set.set(v) } } }

    override fun act(action: ActivityAction) { action.run(activity); if (shown) read() }

    override fun open(page: Setting.Page) { pages += MenuPage.Rows(page).also { it.sections = page.sections.read(activity) } }

    override fun task(task: Setting.Task) {
        if (task.pick != null) { message = "This is in the game's settings, in Allulator."; return }   // there is no file picker over a game
        fun confirmed(text: String) {
            val question = task.confirm ?: return work(task, text)
            pages += MenuPage.Ask(task.title, question, task.title, task.danger) { work(task, text) }
        }
        val input = task.input ?: return confirmed("")
        pages += MenuPage.Type(input, task.inputValue, false) { confirmed(it) }
    }

    private fun work(task: Setting.Task, text: String) {
        val page = MenuPage.Work(task.title).also { it.main = main }
        pages += page
        worker.value.execute {
            val result = runCatching { task.run.run(activity.applicationContext, TaskInput(text, null), page) }
            main.post {
                pages.remove(page)
                val r = result.getOrNull()
                if (r == null || !r.ok) pages += MenuPage.Note(task.title, r?.message ?: "This did not work.") else if (r.message.isNotEmpty()) message = r.message
                read()
            }
        }
    }
}
