package com.K1rAQu.Machlator

import android.content.Context
import android.os.Build
import com.allulator.core.FilePick
import com.allulator.core.Option
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What is asked of a PC, all of it by the engine's native library: the tests answer in its place. */
internal open class PcCalls {
    open fun onWifi(ctx: Context): Boolean = NetHosts.onLocalNetwork(ctx)
    /** [address]: one to ask as well, "" for none. */
    open fun discover(address: String): List<FoundHost> = NetHosts.discover(1500, address)
    /** "" when it answers. This and the others give the runtime's "code: detail" ([NetHosts.reason]). */
    open fun check(h: NetHost): String = MachlatorJni.nativeNetCheck(h.addr, h.port, h.clientId, h.keyHex)
    open fun pairBegin(address: String, port: Int, phone: String): String = MachlatorJni.nativeNetPairBegin(address, port, phone)
    open fun pairFinish(handle: Int): String = MachlatorJni.nativeNetPairFinish(handle, 180_000)
    open fun pairCancel(handle: Int) = MachlatorJni.nativeNetPairCancel(handle)
    open fun browse(h: NetHost): String = MachlatorJni.nativeNetBrowse(h.addr, h.port, h.clientId, h.keyHex)
    open fun read(h: NetHost, root: String, path: String, max: Int): ByteArray? = MachlatorJni.nativeNetReadFile(h.addr, h.port, h.clientId, h.keyHex, root, path, max)
    open fun sync(h: NetHost, root: String, base: String, dir: File, app: String): String =
        MachlatorJni.nativeNetSyncGame(h.addr, h.port, h.clientId, h.keyHex, root, base, dir.absolutePath, app)
    open fun synced(out: LongArray) = MachlatorJni.nativeNetSyncProgress(out)
}

/**
 * Games that stay on a PC and are read over the local network ([NetHosts]): pairing, adding, and the check before a start. What [NetAddUi]
 * does with windows of its own. Nothing on the PC is ever changed: its program has no way to write.
 */
internal object MacPc {
    @Volatile var calls = PcCalls()
    private const val SCRIPT = "machlator_host.py"
    const val ASSET = "pc/$SCRIPT"
    private const val WHERE = "in Settings, under Storage, Games on your PC"

    /** A game in a shared folder of the PC. */
    class Shared(val root: String, val path: String) {
        val app = path.substringAfterLast('/')
        /** The folder that holds the .app, "" for the shared folder itself. */
        val base = path.substringBeforeLast('/', "")
        val name = app.dropLast(".app".length)
        fun isIn(e: GameEntry) = e.netRoot == root && e.netBase == base && File(e.appDir).name == app
    }

    fun row(ctx: Context): Setting = NetHosts.load(ctx).let { hosts ->
        Setting.Page("pc", "Games on your PC", "For Mac games. They stay on the PC and are read over Wi-Fi while you play.",
            if (hosts.isEmpty()) "" else hosts.singleOrNull()?.let { name(it) } ?: "${hosts.size} PCs") { c -> page(c) }
    }

    private fun name(h: NetHost) = h.name.ifEmpty { h.addr }

    /** Without the native library, as in a test or on a phone it was not made for, no PC is found. */
    private fun <T> asked(otherwise: T, ask: () -> T): T = try {
        ask()
    } catch (t: Throwable) {
        if (t is VirtualMachineError) throw t
        StoreLog.i("MLR_STORE", "PC: $t")
        otherwise
    }

    // ---- settings ----

    private fun page(ctx: Context): List<SettingsSection> {
        val wifi = calls.onWifi(ctx)
        val near = near()
        val mine = NetHosts.load(ctx).map { h -> near.firstOrNull { it.id == h.id }?.let { moved(ctx, h, it) } ?: h }
        val others = near.filter { n -> mine.none { it.id == n.id } }
        return listOf(
            SettingsSection(Topic.STORAGE, "Your PCs", mine.map { h ->
                Setting.Page("pc ${h.id}", name(h), "Its games, and whether it can be reached.", if (near.any { it.id == h.id }) "Found" else "") { c -> pcPage(c, h.id) }
            }),
            SettingsSection(Topic.STORAGE, "Add a PC", listOfNotNull(
                if (wifi) null else Setting.Info("pc_no_wifi", "The phone is not on Wi-Fi", "PCs can only be found on the network they share with the phone."),
            ) + others.map { f ->
                Setting.Task("pc_pair ${f.id}", "Pair with ${f.name.ifEmpty { f.addr }}", "Found on your network at ${f.addr}.") { c, _, p -> pair(c, f, p) }
            } + listOf(
                Setting.Task("pc_search", "Search again", if (near.isEmpty()) "No PC was found. Is the program below running there?" else "",
                    run = { _, _, _ -> lookAgain(); TaskResult.done() }),
                Setting.Task("pc_address", "Pair by address", "When the PC is not found by itself.",
                    input = "Address of the PC, like 192.168.1.20") { c, input, p -> pairAt(c, input.text.trim(), p) },
            )),
            SettingsSection(Topic.STORAGE, "The program for the PC", listOf(
                Setting.Task("pc_program", "Save the PC program to the phone",
                    "A small file that lends the phone your Mac games, for reading only. Copy it to the PC afterwards.",
                    pick = FilePick("Pick a folder for the program", true)) { c, input, _ ->
                    input.path?.let { saveProgram(c, File(it)) } ?: TaskResult.failed("Pick a folder.")
                },
                Setting.Info("pc_how", "How to start it", "The PC needs Python 3. Open a terminal in the folder with the file and type python, the file's name, and in " +
                    "quotes the folder with your Mac games. " +
                    "Leave the window open: it asks for the code when you pair. If Windows asks about the network, allow it."),
            )),
            SettingsSection(Topic.STORAGE, "Space on the phone", listOf(cache(ctx))),
        ).filter { it.items.isNotEmpty() }
    }

    /** Looking takes a second and a half, and a page is read again after every change on it: what was found counts for a while. */
    @Volatile private var seen: Pair<Long, List<FoundHost>>? = null

    private fun near(): List<FoundHost> {
        seen?.let { (at, found) -> if (System.nanoTime() - at < 60_000_000_000L) return found }
        return asked(emptyList()) { calls.discover("") }.also { if (it.isNotEmpty()) seen = System.nanoTime() to it }
    }

    fun lookAgain() { seen = null }

    /** The router may have given the PC another address since. */
    private fun moved(ctx: Context, h: NetHost, now: FoundHost): NetHost {
        val n = h.copy(addr = now.addr, port = now.port, name = now.name.ifEmpty { h.name })
        if (n != h) NetHosts.put(ctx, n)
        return n
    }

    private fun cache(ctx: Context): Setting {
        val now = NetHosts.cacheLimitMb(ctx)
        val gives = sizeText(NetHosts.effectiveLimit(now, NetHosts.freeBytes(ctx)))
        return Setting.Choice("pc_cache", "Kept on the phone, per game", "What was played is kept, so the PC is asked less. Now up to $gives.",
            (NetHosts.CACHE_OPTIONS_MB + now).distinct().map {
                if (it == NetHosts.CACHE_AUTO) Option("0", "Automatic", "Half of the free space, 4 to 32 GB") else Option("$it", "${it / 1024} GB")
            }, "$now") {
            v -> v.toIntOrNull()?.let { NetHosts.setCacheLimitMb(ctx, it) }
        }
    }

    private fun pcPage(ctx: Context, id: String): List<SettingsSection> {
        val h = NetHosts.find(ctx, id) ?: return emptyList()
        val (now, wrong) = reach(ctx, h)
        val text = if (wrong.isEmpty()) asked("err\t") { calls.browse(now) } else "err\t$wrong"
        val lines = text.lines().drop(1).map { it.split('\t') }
        val roots = lines.filter { it.size >= 2 && it[0] == "root" }.map { it[1] }
        val games = lines.filter { it.size >= 3 && it[0] == "app" && it[2].endsWith(".app", true) }.map { Shared(it[1], it[2]) }.sortedBy { it.name.lowercase() }
        val have = GameLibrary.load(ctx).filter { it.netHost == id }
        val none = when {
            !text.startsWith("ok") -> Setting.Info("pc_away $id", "The PC can't be reached", words(text.substringAfter('\t')))
            roots.isEmpty() -> Setting.Info("pc_empty $id", "The PC shares no folder", "Start its program with the folder of your Mac games.")
            games.isEmpty() -> Setting.Info("pc_empty $id", "No Mac games were found", "Looked in ${roots.joinToString()} and four folders deep.")
            else -> null
        }
        return listOf(
            SettingsSection(Topic.STORAGE, "Games on ${name(now)}", listOfNotNull(none) + games.map { g ->
                val added = have.any { g.isIn(it) }
                Setting.Task("pc_game $id ${g.root}/${g.path}", g.name,
                    if (added) "In your library. Read it again after it changed on the PC." else "Add to library. It is in ${g.root}/${g.base}".trimEnd('/') + ".",
                    if (added) "Added" else "") { c, _, p -> add(c, id, g, p) }
            }),
            SettingsSection(Topic.STORAGE, "This PC", listOf(
                Setting.Task("pc_check $id", "Check the connection", "At ${now.addr}.") { c, _, _ -> checkNow(c, id) },
                Setting.Task("pc_forget $id", "Forget this PC", "Its games stay in the library, but don't start until it is paired again.", danger = true,
                    confirm = "Forget ${name(now)}?",
                    run = { c, _, _ -> NetHosts.forget(c, id); TaskResult.done("Forgotten") }),
            )),
        )
    }

    private fun checkNow(ctx: Context, id: String): TaskResult {
        val h = NetHosts.find(ctx, id) ?: return TaskResult.failed("This PC is not paired any more.")
        val began = System.nanoTime()
        val (_, wrong) = reach(ctx, h)
        val ms = (System.nanoTime() - began) / 1_000_000
        return if (wrong.isNotEmpty()) TaskResult.failed(words(wrong)) else TaskResult.done("${name(h)} answers, in $ms ms." +
            if (calls.onWifi(ctx)) "" else " But the phone is not on Wi-Fi.")
    }

    // ---- pairing ----

    private fun pairAt(ctx: Context, address: String, progress: Progress): TaskResult {
        if (address.isEmpty() || address.any { it.isWhitespace() }) return TaskResult.failed("Type the address of the PC. Its program shows it when it starts.")
        progress.step("Looking for $address", -1)
        val port = address.substringAfter(':', "").toIntOrNull()
        val host = address.substringBefore(':')
        val f = asked(emptyList()) { calls.discover(host) }.firstOrNull { it.addr == host } ?: FoundHost("", "", host, port ?: NetHost.DEFAULT_PORT)
        return pair(ctx, f, progress)
    }

    private fun pair(ctx: Context, f: FoundHost, progress: Progress): TaskResult {
        progress.step("Asking the PC", -1)
        val phone = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" ")
        val begun = asked("err\t") { calls.pairBegin(f.addr, f.port, phone) }.split('\t')
        val handle = begun.getOrNull(1)?.toIntOrNull()
        if (begun[0] != "ok" || begun.size < 5 || handle == null) return TaskResult.failed(words(begun.drop(1).joinToString("\t")))
        val code = begun[2].let { if (it.length == 6) it.take(3) + " " + it.drop(3) else it }
        val name = begun[4].ifEmpty { f.name.ifEmpty { f.addr } }
        val finish = FutureTask(Callable { asked("err\t") { calls.pairFinish(handle) } })
        thread(name = "mac-pc-pair") { finish.run() }
        var stopped = false
        while (!finish.isDone) {
            if (!stopped && progress.cancelled()) {
                stopped = true
                asked(Unit) { calls.pairCancel(handle) }
            }
            progress.step(if (stopped) "Stopping" else "Type this code on $name: $code", -1)
            runCatching { finish.get(200, TimeUnit.MILLISECONDS) }
        }
        val end = finish.get().split('\t')
        if (end[0] != "ok" || end.size < 3) return if (stopped) TaskResult.done() else TaskResult.failed(words(end.drop(1).joinToString("\t")))
        NetHosts.put(ctx, NetHost(begun[3], name, f.addr, f.port, end[1], end[2]))
        return TaskResult.done("Paired with $name. Open it to add its games.")
    }

    // ---- adding a game ----

    private fun add(ctx: Context, hostId: String, g: Shared, progress: Progress): TaskResult {
        val known = NetHosts.find(ctx, hostId) ?: return TaskResult.failed("This PC is not paired any more.")
        progress.step("Asking the PC", -1)
        val (h, wrong) = reach(ctx, known)
        if (wrong.isNotEmpty()) return TaskResult.failed(words(wrong))
        val plist = asked(null) { calls.read(h, g.root, g.path + "/Contents/Info.plist", 4 shl 20) } ?: return TaskResult.failed("The game could not be read from the PC.")
        val id = (runCatching { Plist.parseDict(plist) }.getOrNull()?.get("CFBundleIdentifier") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "noid.${g.name}"
        val old = GameLibrary.find(ctx, id)
        if (old != null && !old.isNet) return TaskResult.failed("${MacPrefs.name(ctx, old)} is already in your library, with its files on the phone. Remove it first to " +
            "play the one on the PC.")
        if (old != null && GameRemoval.gameRunning(ctx) && MacPrefs.started(ctx) == id) return TaskResult.failed("Quit the running game first.")
        /** Only what this call brought: a game that was there before keeps its files. */
        fun undo() {
            if (old != null) return
            GameRemoval.deleteTree(GameLibrary.netCacheDir(ctx, id))
            GameLibrary.gameDir(ctx, id).delete()  // goes only when it is empty: a removed game's saves may be in it
        }

        val sync = FutureTask(Callable { asked("err\t") { calls.sync(h, g.root, g.base, GameLibrary.gameDir(ctx, id), g.app) } })
        thread(name = "mac-pc-sync") { sync.run() }
        val at = LongArray(2)
        while (!sync.isDone) {
            asked(Unit) { calls.synced(at) }
            // The runtime can't stop in the middle: it is a matter of seconds, the large files stay on the PC.
            if (progress.cancelled()) progress.step("Stopping", -1)
            else progress.step("Reading ${g.name}", if (at[1] > 0) (at[0] * 100 / at[1]).toInt().coerceIn(0, 100) else -1)
            runCatching { sync.get(200, TimeUnit.MILLISECONDS) }
        }
        val failed = sync.get()
        if (failed.isNotEmpty()) { undo(); return TaskResult.failed(words(failed.removePrefix("err\t"))) }
        if (progress.cancelled()) { undo(); return TaskResult.done() }
        val b = runCatching { MacBundles.inspect(File(GameLibrary.netTreeDir(ctx, id), g.app)) }.getOrNull()
        val why = when {
            b == null -> "The game could not be read from the PC."
            b.bundleId != id -> "The game changed on the PC while it was read. Try again."
            else -> b.problem?.let { MacLaunch.plain(it) }
        }
        if (why != null) { undo(); return TaskResult.failed(why) }
        MacPrefs.migrate(ctx, GameLibrary.addNet(ctx, b!!, h.id, g.root, g.base))
        return TaskResult.done("${b.name} was added. The first start takes longer.")
    }

    // ---- before a start ----

    /** What stands in the way of a game on a PC, and whether it may be tried all the same; null when the PC answers. */
    fun check(ctx: Context, e: GameEntry, anyway: Boolean): Pair<String, Boolean>? {
        val h = NetHosts.find(ctx, e.netHost) ?: return "This game is on a PC that is not paired with the phone any more. Pair it again $WHERE." to false
        if (!anyway && !calls.onWifi(ctx)) return "This game is on ${name(h)}, and the phone is not on Wi-Fi. Without it the PC can hardly be reached, and the game " +
            "would use up your mobile data." to true
        val (_, wrong) = reach(ctx, h)
        return if (wrong.isEmpty()) null else "${name(h)} can't be reached. ${words(wrong)}" to false
    }

    /** Asks the PC, and looks for it when it is not where it was. The second is "" when it answers, else the runtime's code. */
    private fun reach(ctx: Context, h: NetHost): Pair<NetHost, String> = asked(h to "unreachable") {
        val first = calls.check(h)
        val moved = if (first.startsWith("unreachable")) calls.discover("").firstOrNull { it.id == h.id && (it.addr != h.addr || it.port != h.port) } else null
        if (moved == null) h to first
        else h.copy(addr = moved.addr, port = moved.port).let { n -> n to calls.check(n).also { if (it.isEmpty()) NetHosts.put(ctx, n) } }
    }

    private fun words(error: String): String {
        if (error.isNotEmpty()) StoreLog.i("MLR_STORE", "PC: $error")
        return when (error.substringBefore(':').trim()) {
            "unreachable" -> "Is its program running, and are the PC and the phone on the same Wi-Fi? A firewall on the PC may block it too."
            "unknown_phone", "auth_failed" -> "It does not know this phone any more. Pair it again $WHERE."
            "refused" -> "The code was not right. Try again."
            "timeout" -> "The code was not typed on the PC in time. Try again."
            "version" -> "Its program is of another version. Save it to the phone again and put it in the place of the old one."
            "no_root" -> "It does not share the folder of this game any more."
            "bad_reply" -> "Something else answers at this address, not the program for the PC."
            else -> "The PC reported an error."
        }
    }

    // ---- the program ----

    private fun saveProgram(ctx: Context, dir: File): TaskResult = try {
        val out = File(dir, SCRIPT)
        val part = File(dir, "$SCRIPT.part")
        ctx.assets.open(ASSET).use { i -> part.outputStream().use { i.copyTo(it) } }
        // An older copy of the very same program gives way.
        if (!part.renameTo(out)) { part.delete(); throw IOException("rename") }
        TaskResult.done("Saved. On the PC, type: python $SCRIPT \"D:\\Games\"")
    } catch (e: IOException) {
        StoreLog.i("MLR_STORE", "PC program: $e")
        TaskResult.failed("The file could not be written there.")
    }
}
