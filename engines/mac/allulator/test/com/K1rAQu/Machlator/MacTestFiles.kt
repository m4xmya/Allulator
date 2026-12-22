package com.K1rAQu.Machlator

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Environment
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.Base64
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
import org.robolectric.shadows.ShadowStatFs

/** The permission to read all files, which Robolectric has no switch for. */
@Implements(Environment::class)
class ShadowFiles : ShadowEnvironment() {
    companion object {
        @Volatile var allowed = true
        @Implementation @JvmStatic fun isExternalStorageManager(): Boolean = allowed
    }
}

/** A phone that may read all files, with small Mac apps and disk images made here. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], shadows = [ShadowFiles::class])
abstract class MacTest {
    @get:Rule val tmp = TemporaryFolder()
    protected val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Before fun phone() {
        mayReadFiles(true)
        ShadowStatFs.registerStats(Environment.getExternalStorageDirectory(), 1 shl 22, 1 shl 21, 1 shl 21)
        MacSearch.forget()
        MacBridge.started(ctx)
    }

    protected fun mayReadFiles(yes: Boolean) { ShadowFiles.allowed = yes }

    /** As the system lists it while a game runs. */
    protected fun gameRuns(yes: Boolean) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        shadowOf(am).setProcesses(if (yes) listOf(ActivityManager.RunningAppProcessInfo(ctx.packageName + GameActivity.PROCESS, 4711, null)) else emptyList())
    }

    protected fun app(dir: File, name: String, id: String = "com.test.${name.filter { it.isLetterOrDigit() }}", cpu: Int = MachO.CPU_ARM64, title: String = name): File {
        val app = File(dir, "$name.app")
        for ((path, data) in appFiles(name, id, cpu, title)) File(app, path).apply { parentFile!!.mkdirs(); writeBytes(data) }
        return app
    }

    protected fun appFiles(name: String, id: String, cpu: Int = MachO.CPU_ARM64, title: String = name): Map<String, ByteArray> = mapOf(
        "Contents/Info.plist" to plist(mapOf("CFBundleExecutable" to name, "CFBundleIdentifier" to id, "CFBundleName" to title, "CFBundleDisplayName" to title,
            "CFBundleShortVersionString" to "1.2")).toByteArray(),
        "Contents/MacOS/$name" to machO(cpu),
        "Contents/Resources/data.bin" to ByteArray(20_000) { (it * 7).toByte() },
    )

    private fun plist(m: Map<String, String>) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<plist version=\"1.0\"><dict>" +
        m.entries.joinToString("") { (k, v) -> "<key>$k</key><string>$v</string>" } + "</dict></plist>"

    protected fun machO(cpu: Int): ByteArray = ByteBuffer.allocate(4096).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0xFEEDFACF.toInt()).putInt(cpu)
        .putInt(0).putInt(MachO.MH_EXECUTE).array()

    /** A disk image with an HFS+ volume, unpacked chunks and no checksum: [files] by their path in the volume. */
    protected fun dmg(file: File, files: Map<String, ByteArray>): File {
        val volume = hfs(files)
        val sectors = volume.size / 512
        val mish = ByteBuffer.allocate(204 + 2 * 40).put("mish".toByteArray()).putInt(1).putLong(0).putLong(sectors.toLong()).putLong(0)
        mish.putInt(200, 2)
        mish.position(204)
        mish.putInt(1).putInt(0).putLong(0).putLong(sectors.toLong()).putLong(0).putLong(volume.size.toLong())
        mish.putInt(-1).putInt(0).putLong(sectors.toLong()).putLong(0).putLong(0).putLong(0)
        val xml = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<plist version=\"1.0\"><dict><key>resource-fork</key><dict><key>blkx</key><array><dict><key>Name</key>" +
            "<string>disk image (Apple_HFS : 1)</string><key>Data</key><data>${Base64.getEncoder().encodeToString(mish.array())}</data></dict></array></dict></dict></plist>").toByteArray()
        val koly = ByteBuffer.allocate(512).put("koly".toByteArray()).putInt(4).putInt(512).putInt(1)
        koly.putLong(24, 0).putLong(32, volume.size.toLong()).putLong(216, volume.size.toLong()).putLong(224, xml.size.toLong())
        file.outputStream().use { it.write(volume); it.write(xml); it.write(koly.array()) }
        return file
    }

    private fun hfs(files: Map<String, ByteArray>): ByteArray {
        val block = 4096
        val node = 8192
        val dirs = LinkedHashMap<String, Int>()
        dirs[""] = 2
        for (path in files.keys) path.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.forEach { d -> dirs.getOrPut(d) { 16 + dirs.size } }
        fun key(path: String) = ByteArrayOutputStream().also { o ->
            val name = path.substringAfterLast('/')
            DataOutputStream(o).run { writeShort(6 + name.length * 2); writeInt(dirs.getValue(path.substringBeforeLast('/', ""))); writeShort(name.length); writeChars(name) }
        }.toByteArray()
        val records = ArrayList<ByteArray>()
        for ((d, id) in dirs) if (d.isNotEmpty()) records += key(d) + ByteBuffer.allocate(88).putShort(0, 1).putInt(8, id).putShort(42, 0x41ED).array()
        val leaves = (dirs.size + files.size) / 8 + 1
        val catalogBlocks = (1 + leaves) * node / block
        var at = 1 + catalogBlocks
        val data = ByteArrayOutputStream()
        var id = 1000
        for ((path, bytes) in files) {
            val blocks = (bytes.size + block - 1) / block
            val r = ByteBuffer.allocate(248).putShort(0, 2).putInt(8, id++).putShort(42, 0x81ED.toShort())
            r.putLong(88, bytes.size.toLong()).putInt(100, blocks)
            if (blocks > 0) r.putInt(104, at).putInt(108, blocks)
            records += key(path) + r.array()
            data.write(bytes.copyOf(blocks * block))
            at += blocks
        }
        val out = ByteBuffer.allocate(at * block)
        out.put(1024, "H+".toByteArray()).putInt(1024 + 32, files.size).putInt(1024 + 36, dirs.size - 1).putInt(1024 + 40, block).putInt(1024 + 44, at)
        out.putLong(1024 + 272, (1L + leaves) * node).putInt(1024 + 284, catalogBlocks).putInt(1024 + 288, 1).putInt(1024 + 292, catalogBlocks)
        out.put(block + 8, 1).putInt(block + 24, 1).putShort(block + 32, node.toShort())
        records.chunked(8).let { groups -> groups.forEachIndexed { i, group ->
            val base = block + node * (1 + i)
            out.putInt(base, if (i + 1 < groups.size) i + 2 else 0).put(base + 8, (-1).toByte()).putShort(base + 10, group.size.toShort())
            var p = 14
            group.forEachIndexed { n, r ->
                out.putShort(base + node - 2 * (n + 1), p.toShort())
                out.put(base + p, r)
                p += r.size
            }
            out.putShort(base + node - 2 * (group.size + 1), p.toShort())
        } }
        out.put((1 + catalogBlocks) * block, data.toByteArray())
        return out.array()
    }
}
