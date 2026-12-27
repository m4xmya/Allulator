package com.winlator.cmod

import android.app.Application
import android.content.Context
import android.os.Environment
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameRef
import com.allulator.core.Progress
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.lsfg.LosslessScaling
import com.winlator.cmod.ui.UiStrings
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.xenvironment.ImageFsInstaller
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Implements(value = GPUInformation::class, isInAndroidSdk = false)
class ShadowGpu {
    companion object {
        @Implementation @JvmStatic fun __staticInitializer__() = Unit
        @Implementation @JvmStatic fun getRenderer(driver: String?, context: Context?): String = "Adreno (TM) 740"
        @Implementation @JvmStatic fun isDriverSupported(driver: String?, context: Context?): Boolean = true
        @Implementation @JvmStatic fun invalidateStartupDriverCache() = Unit
    }
}

@Implements(value = LosslessScaling::class, isInAndroidSdk = false)
class ShadowLossless {
    companion object {
        var status = LosslessScaling.STATUS_NOT_INSTALLED
        @Implementation @JvmStatic fun __staticInitializer__() = Unit
        @Implementation @JvmStatic fun getStatus(context: Context?, half: Boolean): Int = status
    }
}

/** A phone with Windows support in place: the image, a runtime and one environment, all without their real files. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], shadows = [ShadowGpu::class, ShadowLossless::class])
abstract class WineTest {
    @get:Rule val tmp = TemporaryFolder()
    protected val ctx: Context get() = RuntimeEnvironment.getApplication()
    protected val storage: File get() = Environment.getExternalStorageDirectory()
    protected val runtime: String = WineInfo.MAIN_WINE_VERSION.identifier()

    @Before fun phone() {
        ShadowLossless.status = LosslessScaling.STATUS_NOT_INSTALLED
        UiStrings.install(ctx)
        val image = ImageFs.find(ctx)
        image.createImgVersionFile(ImageFsInstaller.LATEST_VERSION.toInt())
        File(image.rootDir, "opt/$runtime/bin").mkdirs()
        environment(1, "Environment 1")
    }

    @After fun gate() {
        for (id in 1..5) { ContainerSessionGate.stop(id); ContainerSessionGate.edited(id) }
        ContainerSessionGate.maintained()
    }

    protected fun environment(id: Int, name: String, wine: String = runtime): File {
        val dir = File(ImageFs.find(ctx).rootDir, "home/${ImageFs.USER}-$id")
        File(dir, ".wine/drive_c/windows/system32").mkdirs()
        File(dir, ".container").writeText(WineSetup.defaults(name, wine, "arm64ec" in wine).put("id", id).put("drives", "").toString())
        return dir
    }

    /** The smallest file that looks like a Windows program. */
    protected fun exe(file: File, megabytes: Int = 0, machine: Int = 0x8664): File {
        file.parentFile!!.mkdirs()
        val head = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        head.put(0, 'M'.code.toByte()).put(1, 'Z'.code.toByte()).putInt(0x3c, 128)
        head.put(128, 'P'.code.toByte()).put(129, 'E'.code.toByte()).putShort(132, machine.toShort())
        file.writeBytes(head.array())
        if (megabytes > 0) RandomAccessFile(file, "rw").use { it.setLength(megabytes.toLong() shl 20) }
        return file
    }

    protected fun found(program: File, title: String) = Found(EngineId.WINDOWS, program.absolutePath, title)

    protected fun add(program: File, title: String): GameRef {
        val r = WineBridge.add(ctx, found(program, title), Progress.None)
        assertNull(r.error)
        return r.game!!
    }

    protected fun game(key: String): GameRef = WineBridge.games(ctx).first { it.key == key }
}
