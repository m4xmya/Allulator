package dev.nxnative.android

import android.content.Context
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File

/** The players a Switch 2 game knows, each with saves of their own (Users). A running game has read the list at its start, so it only changes while none is open. */
internal object NxPlayers {
    private const val OPEN = "A Switch 2 game is open. Close it first, then change the players."

    fun section(ctx: Context): SettingsSection {
        val all = Users.list(ctx)
        val note = if (all.size == 1) "Each player has their own saves in Switch 2 games" else "Switch 2 games start with this player"
        return SettingsSection(Topic.SAVES, "Players", listOf(Setting.Page("nx.players", "Players", note, chosen(ctx).name) { page(it) }))
    }

    private fun page(ctx: Context): List<SettingsSection> {
        val all = Users.list(ctx)
        val now = chosen(ctx)
        val open = NxLibrary.gameOpen(ctx)
        val first = mutableListOf<Setting>()
        if (open) first += Setting.Info("nx.players.open", "Nothing can be changed now", OPEN)
        else if (all.size > 1) first += Setting.Choice("nx.players.start", "Games start with", "Back up, restore and import use this player's save too", all.map { Option(it.uid, it.name) }, now.uid) {
            if (!NxLibrary.gameOpen(ctx)) Users.setDefault(ctx, it)
        }
        val rows = all.map { u -> Setting.Page("nx.player." + u.uid, u.name, saves(ctx, u), if (all.size > 1 && u.uid == now.uid) "Games start with this one" else "") { player(it, u.uid) } } +
            if (open || all.size >= Users.MAX) emptyList() else listOf(Setting.Task("nx.players.add", "Add a player", "Starts every game from the beginning", input = "Name") { c, input, _ ->
                named(c, input.text, null) { name ->
                    if (Users.add(c, name) == null) TaskResult.failed("There is room for ${Users.MAX} players.")
                    else TaskResult.done("$name is added. Choose under \"Games start with\" who plays.")
                }
            })
        return listOfNotNull(
            if (first.isEmpty()) null else SettingsSection(Topic.SAVES, "Who plays", first),
            SettingsSection(Topic.SAVES, "Players", rows, "Some games also ask at their start who plays."),
        )
    }

    private fun player(ctx: Context, uid: String): List<SettingsSection> {
        val u = Users.list(ctx).firstOrNull { it.uid == uid } ?: return emptyList()
        if (NxLibrary.gameOpen(ctx)) return listOf(SettingsSection(Topic.SAVES, u.name, listOf(Setting.Info("nx.players.open", "Nothing can be changed now", OPEN))))
        val rows = mutableListOf<Setting>()
        rows += Setting.Task("nx.player.rename", "Name", "The saves stay", u.name, input = "Name", inputValue = u.name) { c, input, _ ->
            named(c, input.text, uid) { name ->
                Users.rename(c, uid, name)
                TaskResult.done()
            }
        }
        rows += if (uid == Users.FIRST) Setting.Info("nx.player.first", "The first player stays", "The games' own saves belong to this player, so it cannot be deleted.") else Setting.Task(
            "nx.player.delete", "Delete this player", "The saves are not deleted", danger = true,
            confirm = "${u.name} is taken off the list. ${saves(ctx, u)}. The saves stay on the phone, but no game uses them any more, not even for a new player with the same name. " +
                "To keep playing them, choose this player first and export the saves you need.",
        ) { c, _, _ ->
            if (NxLibrary.gameOpen(c)) return@Task TaskResult.failed(OPEN)
            Users.remove(c, uid)
            TaskResult.done("${u.name} is deleted. The saves are still on the phone.")
        }
        return listOf(SettingsSection(Topic.SAVES, u.name, rows))
    }

    /** Checks a name before [use] gets it as the games will show it */
    private fun named(ctx: Context, typed: String, uid: String?, use: (String) -> TaskResult): TaskResult {
        val name = Users.clean(typed)
        return when {
            NxLibrary.gameOpen(ctx) -> TaskResult.failed(OPEN)
            name.isEmpty() -> TaskResult.failed("Type a name.")
            Users.list(ctx).any { it.uid != uid && it.name.equals(name, true) } -> TaskResult.failed("There is a player with this name already.")
            else -> use(name)
        }
    }

    private fun saves(ctx: Context, u: Users.User): String = when (val n = Game.load(ctx).distinctBy { it.titleId }.count { NxSaves.hasSave(Users.saveDir(Folders.save(ctx, it), u.uid)) }) {
        0 -> "No saves yet"
        1 -> "Has a save in 1 game"
        else -> "Has saves in $n games"
    }

    fun chosen(ctx: Context): Users.User = Users.defaultUid(ctx).let { d -> Users.list(ctx).first { it.uid == d } }

    /** The player whose save is meant, null while there is only one and nobody needs to be told */
    fun whose(ctx: Context): String? = if (Users.list(ctx).size > 1) chosen(ctx).name else null

    /** Whose save a backup was made of, null while there is only one player */
    fun of(ctx: Context, b: SaveStore.Backup): String? {
        val all = Users.list(ctx)
        if (all.size == 1) return null
        val uid = Regex("_user_([0-9a-f]{32})$").find(File(b.source).name)?.groupValues?.get(1) ?: Users.FIRST
        return all.firstOrNull { it.uid == uid }?.name ?: "a deleted player"
    }
}
