package dev.nxnative.android

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Environment
import com.allulator.core.Found
import com.allulator.core.GameRef
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import org.junit.Assert.assertNotNull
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

    /** Games whose shaders may be made while playing, and whose data has no further check */
    private val simple = Profile.all().filter { it.buildMap().isNotEmpty() && it.romfsChecks.isEmpty() && !ShaderLibs.requiresPreparation(it.titleId) && ShaderLibs.layerCovers(it.titleId, null) }
    protected val one = simple[0].titleId
    protected val two = simple[1].titleId

    @Before fun phone() {
        NxApp.init(RuntimeEnvironment.getApplication())
        ShadowFiles.allowed = true
        space(1L shl 34)
        NxLibrary.forgetAll()
        preparing(false)
        playing(false)
        folder.mkdirs()
    }

    protected fun space(bytes: Long) {
        for (f in listOf(storage, AppStorage.root(ctx))) ShadowStatFs.registerStats(f.path, 1 shl 23, (bytes / 4096).toInt(), (bytes / 4096).toInt())
    }

    // ---- What Android lists ----

    private val activities get() = shadowOf(ctx.getSystemService(ActivityManager::class.java))

    /** As Android lists PackService while it works */
    protected fun preparing(yes: Boolean) = activities.setServices(if (yes) listOf(ActivityManager.RunningServiceInfo().apply { service = ComponentName(ctx, PackService::class.java) }) else emptyList())

    protected fun playing(yes: Boolean) =
        activities.setProcesses(if (yes) listOf(ActivityManager.RunningAppProcessInfo(ctx.packageName + GameActivity.PROCESS, 4711, null)) else emptyList())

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

    protected fun Setting.Task.go(text: String = "", path: String? = null): TaskResult = run.run(ctx, TaskInput(text, path), Progress.None)
}
