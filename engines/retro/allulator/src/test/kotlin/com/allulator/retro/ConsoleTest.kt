package com.allulator.retro

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Environment
import android.view.Surface
import com.allulator.core.Found
import com.allulator.core.GameRef
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import com.allulator.retro.Images.with
import java.io.File
import java.util.zip.ZipFile
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.util.ReflectionHelpers

/** The permission to read all files, which Robolectric has no switch for. */
@Implements(Environment::class)
class ShadowFiles : ShadowEnvironment() {
    companion object {
        @Volatile var allowed = true
        @Implementation @JvmStatic fun isExternalStorageManager(): Boolean = allowed
    }
}

/** The running console, as the window talks to it: writes down what it is told. */
@Implements(ConsoleHost::class)
internal class ShadowHost {
    companion object {
        val told = ArrayList<String>()
        var paths: List<String> = emptyList()
        var options: Map<String, String> = emptyMap()
        var wrong = ""
        var discs = ""
        private fun tell(what: String) { synchronized(told) { told += what } }
        private fun map(o: Array<String>) = o.toList().chunked(2).associate { it[0] to it[1] }

        /** The object, without its library. */
        @JvmStatic @Implementation fun __staticInitializer__() = ReflectionHelpers.setStaticField(ConsoleHost::class.java, "INSTANCE", ReflectionHelpers.callConstructor(ConsoleHost::class.java))
        @JvmStatic @Implementation fun nativeStart(listener: ConsoleHost.Listener, paths: Array<String>, options: Array<String>, devices: IntArray, surface: Surface?) {
            this.paths = paths.toList(); this.options = map(options); tell("start ${devices.joinToString(",")}")
        }
        @JvmStatic @Implementation fun nativeSurface(surface: Surface?) = tell("surface ${surface != null}")
        @JvmStatic @Implementation fun nativePause(on: Boolean) = tell("pause $on")
        @JvmStatic @Implementation fun nativeSpeed(speed: Float) = tell("speed $speed")
        @JvmStatic @Implementation fun nativeReset() = tell("reset")
        @JvmStatic @Implementation fun nativeCheats(codes: Array<String>) = tell("cheats ${codes.joinToString("|")}")
        @JvmStatic @Implementation fun nativeQuit() = tell("quit")
        @JvmStatic @Implementation fun nativePad(port: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int, l2: Int, r2: Int) = tell("pad $port ${buttons.toString(16)} $lx $ly $rx $ry $l2 $r2")
        @JvmStatic @Implementation fun nativeOptions(options: Array<String>) { this.options = map(options); tell("options") }
        @JvmStatic @Implementation fun nativeLook(filter: Int, aspect: Float, whole: Boolean, x: Float, y: Float, lines: Int) = tell("look $filter $aspect $whole $lines")
        @JvmStatic @Implementation fun nativeTouch(finger: Int, x: Int, y: Int, down: Boolean) = tell("touch $finger $x $y $down")
        @JvmStatic @Implementation fun nativeTurned(quarters: Int) = tell("turned $quarters")
        @JvmStatic @Implementation fun nativeSound(volume: Float, latency: Int) = tell("sound $volume $latency")
        @JvmStatic @Implementation fun nativeSaveState(path: String): String { tell("save ${File(path).name}"); if (wrong.isEmpty()) File(path).with("state"); return wrong }
        @JvmStatic @Implementation fun nativeLoadState(path: String): String { tell("load ${File(path).name}"); return wrong }
        @JvmStatic @Implementation fun nativeCounts(): Long = (30L shl 32) or 60L
        @JvmStatic @Implementation fun nativeRate(): Double = 60.0
        @JvmStatic @Implementation fun nativeSoundGaps(): Int = 0
        @JvmStatic @Implementation fun nativeGpu(): String = "A GPU"
        @JvmStatic @Implementation fun nativeDiscs(): String = discs
        @JvmStatic @Implementation fun nativeDisc(index: Int): Boolean { tell("disc $index"); return true }
    }
}

/** The PS Vita core as it installs: puts things where it does, by the same rules. */
internal object FakeTool {
    var wrong = false
    val told = ArrayList<String>()

    fun run(ctx: Context, method: String, file: File, say: String, progress: Progress): String? {
        told += "$method ${file.name}"
        progress.step(say, 50)
        when (method) {
            VitaTool.FIRMWARE -> { val part = if ("PSP2" in file.name) "sa0" else "vs0"; File(Dirs.vitaDrives(ctx), "$part/sys/external/libhttp.suprx").with("x"); return "3.74" }
            VitaTool.LICENCE -> return "1"
        }
        for (c in VitaFiles.of(file)) {
            val to = File(Dirs.vitaDrives(ctx), "ux0/${when (c.kind) { VitaContent.Kind.GAME -> "app"; VitaContent.Kind.UPDATE -> "patch"; VitaContent.Kind.EXTRA -> "addcont" }}/${c.id}")
            if (to.exists()) continue
            if (file.isDirectory) { file.copyRecursively(to, overwrite = true); continue }
            ZipFile(file).use { z ->
                val base = z.entries().toList().first { it.name.endsWith("sce_sys/param.sfo") && Sfo.read(z.getInputStream(it).readBytes()).let { s -> s["TITLE_ID"] == c.id && s["CATEGORY"].orEmpty() == category(c) } }.name.removeSuffix("sce_sys/param.sfo")
                for (e in z.entries()) if (e.name.startsWith(base) && !(wrong && e.name.endsWith("eboot.bin"))) File(to, e.name.removePrefix(base)).with(z.getInputStream(e).readBytes())
            }
        }
        return if (wrong) "" else "1"
    }

    private fun category(c: VitaContent) = when (c.kind) { VitaContent.Kind.GAME -> "gd"; VitaContent.Kind.UPDATE -> "gp"; VitaContent.Kind.EXTRA -> "ac" }
}

/** A phone that may read all files, with small games made here. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], shadows = [ShadowFiles::class, ShadowHost::class], instrumentedPackages = ["com.allulator.retro.ConsoleHost"])
abstract class ConsoleTest {
    @get:Rule val tmp = TemporaryFolder()
    protected val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Before fun phone() {
        ShadowFiles.allowed = true
        Resolution.told = 0   // the computer's own clock says nothing about a phone
        ctx.applicationInfo.nativeLibraryDir = "/lib"
        ShadowHost.told.clear()
        ShadowHost.wrong = ""
        ShadowHost.discs = ""
        Dirs.root(ctx).deleteRecursively()
        VitaTool.run = FakeTool::run
        FakeTool.wrong = false
        FakeTool.told.clear()
    }

    protected fun file(name: String) = File(tmp.root, name)
    protected fun image(console: Console): ByteArray = when (console) { Console.PS1 -> Images.ps1(); Console.PS2 -> Images.ps2(); Console.PSP -> Images.psp(); Console.VITA -> Images.vita()
        Console.N64 -> Images.n64(); Console.DS -> Images.ds(); Console.N3DS -> Images.n3ds(); Console.GAMECUBE -> Images.gc(); Console.GBC -> Images.gb(); Console.GBA -> Images.gba() }
    protected fun ending(console: Console): String = when (console) { Console.PS1 -> "bin"; Console.VITA -> "vpk"; Console.N64 -> "z64"; Console.DS -> "nds"; Console.N3DS -> "3ds"; Console.GBC -> "gbc"; Console.GBA -> "gba"; else -> "iso" }
    internal fun bridge(console: Console) = ConsoleBridge.all[console.ordinal]

    protected fun add(console: Console, file: File = file("Night Ferry (USA).${ending(console)}").with(image(console))): GameRef {
        val found: Found = bridge(console).find(ctx, file).single()
        val r = bridge(console).add(ctx, found, Progress.None)
        return r.game ?: throw AssertionError(r.error)
    }
    internal fun game(ref: GameRef): Game = Library.find(ctx, ref.key)!!

    /** As the system lists it while a game runs. */
    protected fun gameRuns(yes: Boolean) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        shadowOf(am).setProcesses(if (yes) listOf(ActivityManager.RunningAppProcessInfo(ctx.packageName + RetroEnd.PROCESS, 4711, null)) else emptyList())
    }

    protected fun ps2Bios(file: File = file("scph.bin")): File =
        file.with(ByteArray(4 shl 20).also { "RESET\u0000\u0000\u0000".toByteArray().copyInto(it, 9000); "ROMVER\u0000\u0000".toByteArray().copyInto(it, 9016) })

    protected fun rows(all: List<SettingsSection>): List<Setting> = all.flatMap { it.items }
    protected fun List<SettingsSection>.row(key: String): Setting = rows(this).firstOrNull { it.key == key } ?: throw AssertionError("no row $key among ${rows(this).map { it.key }}")
    protected fun Setting.run(path: File? = null, text: String = ""): TaskResult = (this as Setting.Task).run.run(ctx, TaskInput(text, path?.path), Progress.None)
    protected fun Setting.open(): List<SettingsSection> = (this as Setting.Page).sections.read(ctx)
}
