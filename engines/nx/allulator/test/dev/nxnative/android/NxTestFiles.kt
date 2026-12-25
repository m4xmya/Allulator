package dev.nxnative.android

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Environment
import android.os.Process
import com.allulator.core.Found
import com.allulator.core.GameRef
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The permission to read all files, which Robolectric has no switch for. */
@Implements(Environment::class)
class ShadowFiles : ShadowEnvironment() {
    companion object {
        @Volatile var allowed = true
        @Implementation @JvmStatic fun isExternalStorageManager(): Boolean = allowed
    }
}

/** A phone that may read all files, with small games made here: the right headers and nothing else. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], shadows = [ShadowFiles::class])
abstract class NxTest {
    protected val ctx: Context get() = RuntimeEnvironment.getApplication()
    protected val storage: File get() = Environment.getExternalStorageDirectory()
    protected val folder: File get() = File(storage, "Games")

    protected val OLD = "00aa11bb22cc"   // a version of the shaders before this one

    /** Games whose shaders may be made while playing, and whose data has no further check */
    private val simple = Profile.all().filter { it.buildMap().isNotEmpty() && it.romfsChecks.isEmpty() && !ShaderLibs.requiresPreparation(it.titleId) && ShaderLibs.layerCovers(it.titleId, null) }
    protected val one = simple[0].titleId
    protected val two = simple[1].titleId

    @Before fun phone() {
        NxApp.init(RuntimeEnvironment.getApplication())
        ShadowFiles.allowed = true
        battery(80)
        NxSearch.forget()
        space(1L shl 34)
        NxLibrary.forgetAll()
        preparing(false)
        android(playing = false)
        folder.mkdirs()
        for (id in listOf(one, two)) NxLibrary.tried(ctx, id)   // the question before a game that nobody has tested has its own test
    }

    protected fun space(bytes: Long) {
        for (f in listOf(storage, AppStorage.root(ctx))) ShadowStatFs.registerStats(f.path, 1 shl 23, (bytes / 4096).toInt(), (bytes / 4096).toInt())
    }

    protected fun battery(percent: Int, plugged: Boolean = false) = ctx.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, percent).putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_PLUGGED, if (plugged) 1 else 0),
    )

    // ---- What Android lists ----

    private val activities get() = shadowOf(ctx.getSystemService(ActivityManager::class.java))

    /** As Android lists PackService while it works */
    protected fun preparing(yes: Boolean) = activities.setServices(if (yes) listOf(ActivityManager.RunningServiceInfo().apply { service = ComponentName(ctx, PackService::class.java) }) else emptyList())

    protected fun playing(yes: Boolean) = android(playing = yes)

    /** A game's process of any engine, on the screen or behind another app */
    protected fun process(name: String, importance: Int) = activities.setProcesses(listOf(ActivityManager.RunningAppProcessInfo(ctx.packageName + name, 4712, null).also { it.importance = importance }))

    /** The app's processes: the game's, and the app itself on the screen or behind another app */
    protected fun android(playing: Boolean, front: Boolean = true) = activities.setProcesses(listOfNotNull(
        ActivityManager.RunningAppProcessInfo(ctx.packageName, Process.myPid(), null).apply {
            importance = if (front) ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND else ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE
        },
        if (playing) ActivityManager.RunningAppProcessInfo(ctx.packageName + GameActivity.PROCESS, 4711, null) else null,
    ))

    /** The jobs PackService was asked to do since the last look */
    protected fun asked(): List<String> {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        return generateSequence { app.nextStartedService }.filter { it.component?.className == PackService::class.java.name && it.action == PackService.ACTION_START }.map { it.getStringExtra(PackService.EXTRA_JOB)!! }.toList()
    }

    // ---- Games ----

    protected fun title(id: String): String = Profile.of(id).name

    /** An unpacked game. [known] false: a version no profile has */
    protected fun dump(name: String, id: String, known: Boolean = true, at: File = folder): File {
        val d = File(at, name)
        val ids = Profile.of(id)?.buildMap()?.values?.first() ?: mapOf("main" to "00")
        File(d, "base/exefs").mkdirs()
        File(d, "base/exefs/main.npdm").writeBytes(npdm(id))
        for ((m, b) in ids) File(d, "base/exefs/$m").writeBytes(nso(if (known) b else "ff"))
        File(d, "base/romfs").mkdirs()
        File(d, "base/romfs/data.bin").writeBytes(ByteArray(64))
        return d
    }

    protected fun control(dump: File, title: String) = File(dump, "base/control").run {
        mkdirs()
        File(this, "control.nacp").writeBytes(ByteArray(0x4000).also { title.toByteArray().copyInto(it) })
        File(this, "icon_AmericanEnglish.dat").writeBytes(Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="))
    }

    private fun npdm(id: String) = ByteBuffer.allocate(0x100).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("META".toByteArray()); putInt(0x70, 0x80); position(0x80); put("ACI0".toByteArray()); putLong(0x90, java.lang.Long.parseUnsignedLong(id, 16))
    }.array()

    private fun nso(build: String) = ByteArray(0x100).also { b ->
        "NSO0".toByteArray().copyInto(b)
        build.chunked(2).forEachIndexed { i, h -> b[0x40 + i] = h.toInt(16).toByte() }
    }

    /** Prepared data for a dump: the code, and with [shaders] this version's shaders */
    protected fun pack(dir: File, dump: File, id: String, shaders: Boolean = false): File {
        val v = DumpLayout.newest(dump)
        val mods = (Profile.of(id).buildMap().values.first().keys + "main").distinct()
        dir.mkdirs()
        val rows = mutableListOf("format\t${Pack.FORMAT}", "target\tandroid", "title_id\t$id", "name\t${title(id)}", "version\t$v", "romfs\tbase/romfs", "modules\t${mods.joinToString(" ")}")
        for (m in mods) {
            rows += "build\t$m=" + DumpCheck.nsoBuildId(File(dump, "base/exefs/$m")).substring(0, 32)
            File(dir, "$m.patched.bin").writeBytes(ByteArray(16))
            File(dir, "$m.android.key").writeText("key")
        }
        File(dir, "pack.tsv").writeText(rows.joinToString("\n", postfix = "\n"))
        if (shaders) File(dir, "shaders/v-${BuildConfig.NX_DMSH_VK_CHAIN}").run {
            mkdirs()
            File(this, "dmsh_vk.lib").writeBytes(ByteArray(128))
            File(this, "inputs.tsv").writeText("inputs\t${Profile.of(id).shaderInputs}\n")
        }
        return dir
    }

    /** A shader file as the tools write it: its header, its entries and no shader code. The rest is how it differs from one that fits. [cut]: fewer bytes than its header says */
    protected fun library(at: File, id: String, chain: String = BuildConfig.NX_DMSH_VK_CHAIN, abi: String = BuildConfig.NX_DMSH_VK_ABI, inputs: String = Profile.of(id).shaderInputs, entries: Int = 1, cut: Boolean = false): File {
        val end = 128 + 64 * maxOf(entries, 1)
        val b = ByteBuffer.allocate(if (cut) 128 + 64 else end).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0, ShaderLibs.MAGIC).putInt(4, ShaderLibs.VERSION)
        for ((o, s) in mapOf(8 to "0123456789ab", 24 to chain, 40 to id, 56 to inputs, 116 to abi)) s.toByteArray().forEachIndexed { i, c -> b.put(o + i, c) }
        b.putInt(72, entries).putInt(76, 128).putLong(96, end.toLong())
        at.parentFile!!.mkdirs()
        at.writeBytes(b.array())
        return at
    }

    /** The engine of these tests works in a folder of its own; the real one in the game's prepared data */
    protected fun inPlace(job: String) = Job.read(File(job)).run {
        pack(ownPack(titleId()))
        save()
        NxLibrary.usePack(ctx, dump(), ownPack(titleId()))
    }

    /** The game's shaders are those of an earlier version of the app */
    protected fun outdated(pack: File, id: String) {
        val now = File(pack, "shaders/v-${BuildConfig.NX_DMSH_VK_CHAIN}")
        assertTrue(now.deleteRecursively())
        library(File(pack, "shaders/v-$OLD/dmsh_vk.lib"), id, chain = OLD)
        NxLibrary.forgetAll()
    }

    protected fun zip(at: File, from: File, under: String = ""): File {
        at.parentFile!!.mkdirs()
        ZipOutputStream(at.outputStream()).use { z ->
            for (f in from.walkTopDown().filter { it.isFile }) {
                z.putNextEntry(ZipEntry(under + f.relativeTo(from).invariantSeparatorsPath))
                z.write(f.readBytes())
                z.closeEntry()
            }
        }
        return at
    }

    protected fun ownPack(id: String): File = File(AppStorage.packs(ctx), id)

    /** An encrypted package as a console writes it: a readable list, and nothing readable in it */
    protected fun encrypted(name: String): File {
        val file = "0123456789abcdef0123456789abcdef.nca".toByteArray() + 0
        val b = ByteBuffer.allocate(0x10 + 0x18 + file.size + 0x1000).order(ByteOrder.LITTLE_ENDIAN)
        b.put("PFS0".toByteArray()).putInt(1).putInt(file.size).putInt(0).putLong(0).putLong(0x1000).putInt(0).putInt(0).put(file)
        while (b.hasRemaining()) b.put(0x5a)
        return File(folder, name).apply { writeBytes(b.array()) }
    }

    // ---- Through the bridge ----

    protected fun find(f: File): List<Found> = NxBridge.find(ctx, f)

    protected fun add(f: File): GameRef {
        val r = NxBridge.add(ctx, find(f).single(), Progress.None)
        assertNotNull(r.error, r.game)
        return r.game!!
    }

    protected fun games(): List<GameRef> = NxBridge.games(ctx)

    /** The game as the list has it now */
    protected fun now(key: String): GameRef = games().single { it.key == key }

    /** A game that is ready: its prepared data is there already */
    protected fun ready(name: String = "One", id: String = one, shaders: Boolean = true): GameRef {
        val d = dump(name, id)
        pack(ownPack(id), d, id, shaders)
        return add(d).also { asked() }
    }

    /** What PackService leaves when it is done with a job */
    protected fun finish(job: String) {
        val j = Job.read(File(job))
        val dir = ownPack(j.titleId())
        pack(dir, j.dump(), j.titleId(), true)
        j.pack(dir)
        j.state("done", null, null)
        j.save()
        preparing(false)
    }

    protected fun stop(job: String, state: String, reason: String = "", error: String = "") {
        Job.read(File(job)).run { state(state, reason, error); save() }
        preparing(false)
        after(job)
    }

    /** Past the moment a service gets to appear in Android's list */
    protected fun after(job: String) {
        val f = NxPrepare::class.java.getDeclaredField("asked").apply { isAccessible = true }
        (f.get(null) as MutableMap<*, *>).remove(File(job).path)
    }

    // ---- Settings ----

    protected fun rows(sections: List<SettingsSection>): List<Setting> = sections.flatMap { it.items }

    protected inline fun <reified T : Setting> row(sections: List<SettingsSection>, key: String): T {
        val all = rows(sections).filter { it.key == key }
        assertTrue("$key is there ${all.size} times", all.size == 1)
        return all[0] as T
    }

    protected fun page(sections: List<SettingsSection>, key: String): List<SettingsSection> = row<Setting.Page>(sections, key).sections.read(ctx)

    protected fun Setting.Task.go(text: String = "", path: String? = null): TaskResult = run.run(ctx, TaskInput(text, path), Progress.None)

    protected val names = Regex("winlator|ludashi|machlator|elden native|banananative|nxnative|\\bdump\\b|\\bpack\\b|romfs", RegexOption.IGNORE_CASE)

    /** Every row with every page opened, as path → row */
    protected fun all(sections: List<SettingsSection>, at: String = ""): Map<String, Setting> {
        val out = LinkedHashMap<String, Setting>()
        for (s in sections) for (r in s.items) {
            assertNull("two rows $at/${r.key}", out.put("$at/${r.key}", r))
            if (r is Setting.Page) out += all(r.sections.read(ctx), "$at/${r.key}")
        }
        return out
    }

    protected fun texts(sections: List<SettingsSection>): List<String> = sections.flatMap { s ->
        listOf(s.title, s.note) + s.items.flatMap { r ->
            listOf(r.title, r.note) + when (r) {
                is Setting.Choice -> r.options.flatMap { listOf(it.label, it.note) }
                is Setting.Task -> listOf(r.confirm.orEmpty(), r.value)
                is Setting.Page -> texts(r.sections.read(ctx))
                else -> emptyList()
            }
        }
    }

    /** What a row is: hundreds of games share most of theirs, so each kind is tried in the first game that has it */
    protected fun kind(path: String, row: Setting): String = "$path ${row.javaClass.simpleName} " + when (row) {
        is Setting.Choice -> row.options.map { it.value }
        is Setting.Range -> "${row.min} ${row.max} ${row.step}"
        else -> ""
    }

    /** Each value of each row is written, and the page read again shows it. @param seen the kinds of rows that were tried already */
    protected fun roundTrips(seen: MutableSet<String> = HashSet(), read: () -> List<SettingsSection>) {
        val start = all(read())
        for ((path, row) in start) if (seen.add(kind(path, row))) when (row) {
            is Setting.Toggle -> for (v in listOf(!row.value, row.value)) {
                row.set.set(v)
                val again = all(read())[path] ?: continue   // a switch may take its row away
                assertEquals(path, v, (again as Setting.Toggle).value)
            }
            is Setting.Choice -> {
                assertTrue("$path has no entry for ${row.value}", row.options.any { it.value == row.value })
                assertEquals("$path has an entry twice", row.options.size, row.options.map { it.value }.toSet().size)
                for (o in row.options.map { it.value } + row.value) {
                    row.set.set(o)
                    val again = all(read())[path] ?: continue
                    assertEquals(path, o, (again as Setting.Choice).value)
                }
            }
            is Setting.Range -> for (v in listOf(row.min, row.max, row.value)) {
                row.set.set(v)
                assertEquals(path, v, (all(read())[path] as Setting.Range).value)
            }
            is Setting.Text -> {
                row.set.set("A_B=1")
                assertEquals(path, "A_B=1", (all(read())[path] as Setting.Text).value)
                row.set.set(row.value)
                assertEquals(path, row.value, (all(read())[path] as Setting.Text).value)
            }
            else -> Unit
        }
    }
}
