package com.allulator.retro

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.RelativeLayout
import com.allulator.core.AddResult
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.retro.Images.with
import com.allulator.ui.SideView
import com.allulator.vita.VitaCore
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libsdl.app.SDLActivity
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.vita3k.emulator.NativeLib
import org.vita3k.emulator.data.EmulatorConfig
import org.vita3k.emulator.data.NativeImeState

/** Adding, removing and starting the games of the PS Vita, which are installed. */
class VitaBridgeTest : ConsoleTest() {
    private val b get() = bridge(Console.VITA)
    private fun find(f: File) = b.find(ctx, f)
    private fun add(f: File): AddResult = b.add(ctx, find(f).single(), Progress.None)
    private fun app(id: String) = File(Dirs.vitaApps(ctx), id)

    @Test fun aGameIsInstalledAndNeedsItsFileNoMore() {
        val f = file("x.vpk").with(Images.vita())
        assertEquals("ALLU00001 · 6 KB", find(f).single().note)
        val g = add(f).game!!
        assertEquals("vita-ALLU00001", g.key)
        f.delete()
        assertEquals(GameStatus.READY, b.games(ctx).single().status)
        ShadowFiles.allowed = false
        assertTrue("its files are Allulator's own", b.play(ctx, g) is Launch.Start)
        app("ALLU00001").deleteRecursively()
        assertEquals(GameStatus.MISSING, b.games(ctx).single().status)
    }

    @Test fun aFolderAndAFullArchiveAreGamesToo() {
        for ((n, d) in Images.vitaFiles("dump/ALLU00002/", "ALLU00002", "Folder")) file(n).with(d)
        assertEquals("Folder", find(file("dump")).single().title)
        assertEquals("Folder", add(file("dump/ALLU00002")).game!!.title)
        val all = Images.vitaFiles("app/ALLU00003/", "ALLU00003", "Whole") + Images.vitaFiles("patch/ALLU00003/", "ALLU00003", "Whole", "01.02", "gp")
        val hit = find(file("all.zip").with(Images.zip(all))).single()
        assertTrue(hit.note, hit.note.endsWith("with its update"))
        assertNull(hit.problem)
        add(file("all.zip"))
        assertTrue(File(Dirs.vitaDrives(ctx), "ux0/patch/ALLU00003/eboot.bin").isFile)
    }

    @Test fun whatCannotBePlayedSaysWhy() {
        val locked = file("a.zip").with(Images.zip(Images.vitaFiles("app/PCSE00001/", "PCSE00001") + ("app/PCSE00001/sce_sys/package/head.bin" to ByteArray(9))))
        assertEquals(VitaFiles.ENCRYPTED, find(locked).single().problem)
        assertEquals(VitaFiles.ENCRYPTED, add(locked).error)
        assertEquals(VitaFiles.ENCRYPTED, find(file("b.pkg").with("\u007FPKG-and-more")).single().problem)
        val update = file("c.vpk").with(Images.zip(Images.vitaFiles(category = "gp", version = "01.01")))
        assertTrue(find(update).single().problem!!, "Add the game first" in find(update).single().problem!!)
        add(file("d.vpk").with(Images.vita()))
        assertEquals("the game of the update", "vita-ALLU00001", add(update).game!!.key)
        assertEquals(emptyList<Any>(), find(file("photos.zip").with(Images.zip(mapOf("a.jpg" to ByteArray(9))))))
        assertEquals(emptyList<Any>(), find(file("no.zip").with("nothing")))
    }

    @Test fun halfAGameDoesNotStay() {
        FakeTool.wrong = true
        val r = add(file("x.vpk").with(Images.vita()))
        assertTrue(r.error!!, "could not be installed" in r.error!!)
        assertFalse(app("ALLU00001").exists())
        assertTrue(b.games(ctx).isEmpty())
    }

    @Test fun anotherVersionTakesThePlaceOfTheFirst() {
        add(file("1.vpk").with(Images.vita()))
        val own = File(app("ALLU00001"), "own.txt").with("kept by the game beside its program")
        add(file("1.vpk"))
        assertTrue("the same one is left alone", own.isFile)
        add(file("2.vpk").with(Images.zip(Images.vitaFiles(version = "02.00"))))
        assertEquals("02.00", VitaFiles.about(app("ALLU00001"))["APP_VER"])
        assertFalse(own.exists())
        // Homebrew that was built again
        val again = Images.vitaFiles(version = "02.00") + ("eboot.bin" to ByteArray(7) { 9 })
        add(file("3.vpk").with(Images.zip(again)))
        assertEquals(7, File(app("ALLU00001"), "eboot.bin").length())
        assertEquals(1, b.games(ctx).size)
        assertFalse(Dirs.vitaReplaced(ctx).exists() || Dirs.vitaReplaced(ctx, true).exists())
    }

    @Test fun aBrokenNewVersionLeavesTheOldOne() {
        add(file("1.vpk").with(Images.vita()))
        FakeTool.wrong = true
        assertTrue(add(file("2.vpk").with(Images.zip(Images.vitaFiles(version = "02.00")))).error != null)
        assertEquals("01.00", VitaFiles.about(app("ALLU00001"))["APP_VER"])
        assertEquals(GameStatus.READY, b.games(ctx).single().status)
        // The app itself ended on the way
        app("ALLU00001").renameTo(File(Dirs.vitaReplaced(ctx), "app/ALLU00001").apply { parentFile!!.mkdirs() })
        File(app("ALLU00001"), "sce_sys/half.bin").with("h")
        assertTrue(add(file("2.vpk")).error != null)
        assertEquals("01.00", VitaFiles.about(app("ALLU00001"))["APP_VER"])
        assertFalse(File(app("ALLU00001"), "sce_sys/half.bin").exists())
    }

    @Test fun removedWithoutItsFilesItCanBePutBack() {
        val g = add(file("x.vpk").with(Images.vita())).game!!
        val save = File(Dirs.vitaDrives(ctx), "ux0/user/00/savedata/ALLU00001/a.bin").with("s")
        assertNull(b.remove(ctx, g, false))
        assertTrue(b.settings(ctx).row("vita_unlisted").open().row("vita_back ALLU00001").run().ok)
        assertEquals("Night Ferry", b.games(ctx).single().title)
        assertTrue(b.settings(ctx).flatMap { it.items }.none { it.key == "vita_unlisted" })
        assertTrue("installed" in b.removableFiles(ctx, g)!!)
        assertNull(b.remove(ctx, g, true))
        assertFalse(app("ALLU00001").exists())
        assertTrue("what the person played stays", save.isFile)
    }

    @Test fun gamesOfTheShopNeedTheSystemFiles() {
        val g = add(file("x.vpk").with(Images.vita("PCSE00009"))).game!!
        val fix = (b.play(ctx, g) as Launch.Blocked).fix!!
        assertFalse(fix.run(file("no.pup").with("nothing")).ok)
        assertEquals("Installed. Still missing: the fonts", fix.run(file("PSVUPDAT.PUP").with("SCEUF")).message)
        assertTrue(b.play(ctx, g) is Launch.Blocked)
        assertEquals("Everything is there now", fix.run(file("PSP2UPDAT.PUP").with("SCEUF")).message)
        assertTrue(b.play(ctx, g) is Launch.Start)
        // Its modules can be chosen now
        val v = Values(ctx, Console.VITA, null)
        (Rows(ctx, v).everything().row("module libhttp") as Setting.Toggle).set.set(true)
        assertArrayEquals(arrayOf("libhttp"), VitaConfig.of(ctx, v).lleModules)
        assertTrue(b.settings(ctx).row("vita_system_delete").run().ok)
        assertTrue(b.play(ctx, g) is Launch.Blocked)
    }

    @Test fun theOtherProcessCanReadWhoToTell() {
        var told = 0
        val r = VitaTool.plain(object : android.os.ResultReceiver(null) { override fun onReceiveResult(code: Int, data: android.os.Bundle?) { told = code } })
        assertEquals(android.os.ResultReceiver::class.java, r.javaClass)
        // Robolectric's own send never goes through the parcel
        val there = ReflectionHelpers.getField<Any>(r, "mReceiver")
        ReflectionHelpers.callInstanceMethod<Unit>(there, "send", ReflectionHelpers.ClassParameter.from(Int::class.java, 42), ReflectionHelpers.ClassParameter.from(android.os.Bundle::class.java, null))
        assertEquals(42, told)
    }

    /** Every setting of the list is a field of the core's, and one that is left alone has the core's own value. */
    @Test fun everySettingReachesTheCore() {
        val v = Values(ctx, Console.VITA, null)
        val usual = EmulatorConfig()
        val now = VitaConfig.of(ctx, v)
        val ours = setOf("frontCameraType", "backCameraType", "frontCameraColor", "backCameraColor", "logLevel")
        for (o in v.options) {
            val f = EmulatorConfig::class.java.getField(o.key.removePrefix("vita3k_"))
            if (f.name !in ours) assertEquals(f.name, f.get(usual), f.get(now))
            for (x in o.values) { v[o.key] = x.value; assertEquals(o.key, x.value, "${f.get(VitaConfig.of(ctx, v))}") }
        }
        v[Values.VOLUME] = "35"
        assertEquals(35, VitaConfig.of(ctx, v).audioVolume)
    }
}

@Implements(SDLActivity::class, isInAndroidSdk = false)
class ShadowSdl : org.robolectric.shadows.ShadowActivity() {
    @Implementation fun loadLibraries() = Unit

    companion object {
        @JvmStatic @Implementation fun nativeGetVersion(): String = listOf("MAJOR", "MINOR", "MICRO").joinToString(".") { "${ReflectionHelpers.getStaticField<Int>(SDLActivity::class.java, "SDL_${it}_VERSION")}" }
        @JvmStatic @Implementation fun onNativeTouch(device: Int, finger: Int, action: Int, x: Float, y: Float, p: Float) { ShadowVita.told += "touch $finger $action %.2f %.2f".format(java.util.Locale.US, x, y) }
    }
}

@Implements(VitaCore::class, isInAndroidSdk = false)
class ShadowVita {
    companion object {
        val told = ArrayList<String>()
        @JvmStatic @Implementation fun pad(port: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int, l2: Int, r2: Int) { told += "pad $port ${buttons.toString(16)}" }
        @JvmStatic @Implementation fun back(on: Boolean) { told += "back $on" }
        @JvmStatic @Implementation fun cheats(on: Boolean) { told += "cheats $on" }
        @JvmStatic @Implementation fun fps(): Int = 30
        var running = true
        @JvmStatic @Implementation fun running(): Boolean = running
        @JvmStatic @Implementation fun gpu(): String = "A GPU"
    }
}

@Implements(NativeLib::class, isInAndroidSdk = false)
class ShadowNative {
    @Implementation fun init(path: String): Boolean = true.also { ShadowVita.told += "init ${File(path).name}" }
    @Implementation fun isInitialized() = true
    @Implementation fun isAppRunning() = true
    @Implementation fun isAppPaused() = false
    @Implementation fun saveSettings(id: String?, c: EmulatorConfig): IntArray { config = c; ShadowVita.told += "settings"; return IntArray(0) }
    @Implementation fun setPauseReasonEnabled(reason: Int, on: Boolean): Boolean { ShadowVita.told += "pause $on"; return true }
    @Implementation fun requestAppQuit(): Boolean { ShadowVita.told += "quit"; return true }
    @Implementation fun submitIme(): Boolean { ShadowVita.told += "submit"; return true }

    companion object { var config = EmulatorConfig() }
}

/** The window of a running PS Vita game, without its core. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w924dp-h424dp-land-xxhdpi", shadows = [ShadowFiles::class, ShadowHost::class, ShadowSdl::class, ShadowVita::class, ShadowNative::class],
    instrumentedPackages = ["com.allulator.retro.ConsoleHost", "org.libsdl.app", "org.vita3k.emulator.NativeLib", "org.vita3k.emulator.Emulator", "org.vita3k.emulator.EmuSurface", "com.allulator.vita"])
class VitaWindowTest : ConsoleTest() {
    private lateinit var a: VitaActivity
    private val told get() = ShadowVita.told
    private fun idle(ms: Long = 0) { shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }
    private fun settle() { ReflectionHelpers.getField<java.util.concurrent.ExecutorService>(a, "worker").submit {}.get(20, TimeUnit.SECONDS); idle() }
    private fun menu() = VitaMenu(a, a.over.game).sections()

    private fun open() {
        told.clear()
        val g = add(Console.VITA)
        // SDL ends the process of a second window: on the phone each game has a process of its own
        ReflectionHelpers.setStaticField(SDLActivity::class.java, "mActivityCreated", false)
        a = Robolectric.buildActivity(VitaActivity::class.java, Intent(ctx, VitaActivity::class.java).putExtra(RetroActivity.GAME, g.key)).setup().get()
        layout()
        idle(500)
        layout()
    }
    private fun layout() { a.window.decorView.run { forceLayout(); measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY)); layout(0, 0, W, H) }; idle() }

    private fun picture(): List<Int> = (ReflectionHelpers.getStaticField<View>(SDLActivity::class.java, "mSurface").layoutParams as RelativeLayout.LayoutParams).run { listOf(leftMargin, topMargin, width, height) }

    @Test fun theCoreGetsItsSettingsFirst() {
        open()
        Values(ctx, Console.VITA, a.over.game.id).let { it["vita3k_resolutionMultiplier"] = "2.0"; it[Values.CHEATS] = "_V1 Speed\n\$0200 1 2" }
        told.clear()
        assertTrue(ReflectionHelpers.callInstanceMethod<Boolean>(a, "prepare"))
        assertEquals(listOf("init vita", "settings", "cheats true"), told)
        assertEquals(2f, ShadowNative.config.resolutionMultiplier)
        assertEquals("_V1 Speed\n\$0200 1 2\n", Dirs.vitaCheats(ctx, "ALLU00001").readText())
        assertArrayEquals(arrayOf("-r", "ALLU00001"), ReflectionHelpers.callInstanceMethod<Array<String>>(a, "getArguments"))
    }

    @Test fun thePictureHasTheConsolesShape() {
        assertEquals(listOf(264, 0, 2245, 1272), VitaActivity.rectangle(2772f, 1272f, 0f, false, false).map { it.toInt() })
        assertEquals(listOf(527, 0, 2245, 1272), VitaActivity.rectangle(2772f, 1272f, 0f, false, true).map { it.toInt() })
        assertEquals(listOf(0, 0, 2772, 1272), VitaActivity.rectangle(2772f, 1272f, -1f, false, false).map { it.toInt() })
        assertEquals(listOf(426, 92, 1920, 1088), VitaActivity.rectangle(2772f, 1272f, 0f, true, false).map { it.toInt() })
        open()
        assertEquals(listOf(264, 0, 2245, 1272), picture())
        (menu().row(Values.SHAPE) as Setting.Choice).set.set("-1")
        assertEquals(listOf(0, 0, 2772, 1272), picture())
    }

    /** SDL's thread waits in [VitaActivity.ended] until the person has read it. */
    private fun ends(): String? {
        val t = kotlin.concurrent.thread { ReflectionHelpers.callInstanceMethod<Unit>(a, "ended", ReflectionHelpers.ClassParameter.from(Int::class.java, 0)) }
        Thread.sleep(300); idle()
        val box = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()?.takeIf { it.isShowing }
        val said = box?.let { shadowOf(it).title.toString() }
        assertEquals("it waits", box != null, t.isAlive && !a.isFinishing)
        box?.dismiss()
        idle(); t.join(5_000); idle()
        assertFalse(t.isAlive)
        assertTrue(a.isFinishing)
        return said
    }

    @Test fun aGameThatDoesNotStartIsTold() {
        ShadowVita.running = false
        try { open(); assertEquals(View.VISIBLE, a.over.words.visibility); assertEquals("${a.over.game.shown} could not start", ends()) } finally { ShadowVita.running = true }
    }

    @Test fun aGameThatEndsAtOnceIsTold() { open(); assertEquals("${a.over.game.shown} closed by itself", ends()) }

    @Test fun aGameThatIsOverIsJustClosed() { open(); android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.elapsedRealtime() + 60_000); assertEquals(null, ends()) }

    @Test fun backOpensAndClosesTheMenu() {
        open()
        fun press() { for (action in listOf(0, 1)) a.dispatchKeyEvent(android.view.KeyEvent(action, android.view.KeyEvent.KEYCODE_BACK)); idle(500) }
        press()
        assertTrue(a.over.menu.isOpen)
        press()
        assertFalse(a.over.menu.isOpen)
        assertFalse(a.isFinishing)
    }

    @Test fun fingersOnThePictureAreTheGames() {
        open()
        val pad = a.over.pad
        fun touch(action: Int, x: Float, y: Float) { val e = MotionEvent.obtain(0, 0, action, x, y, 0); pad.dispatchTouchEvent(e); e.recycle() }
        told.clear()
        val (px, _, w, h) = picture()
        touch(MotionEvent.ACTION_DOWN, px + w * 0.5f, h * 0.25f)
        touch(MotionEvent.ACTION_MOVE, px + w * 0.4f, h * 0.25f)
        touch(MotionEvent.ACTION_UP, px + w * 0.4f, h * 0.25f)
        assertEquals(listOf("touch 0 0 0.50 0.25", "touch 0 2 0.40 0.25", "touch 0 1 0.40 0.25"), told.filter { it.startsWith("touch") })
        val all = ReflectionHelpers.getField<List<PadView.Control>>(pad, "controls").associateBy { it.key }
        assertFalse("a handheld without the second pair", "l2" in all)
        told.clear()
        all.getValue("cross").let { touch(MotionEvent.ACTION_DOWN, it.x, it.y); touch(MotionEvent.ACTION_UP, it.x, it.y) }
        assertEquals(listOf("pad 0 1", "pad 0 0"), told)
        all.getValue("back").let { touch(MotionEvent.ACTION_DOWN, it.x, it.y); touch(MotionEvent.ACTION_UP, it.x, it.y) }
        assertTrue("$told", "back true" in told)
        assertTrue((menu().row("back") as Setting.Toggle).value)
        (menu().row("vita3k_pstvMode") as Setting.Toggle).set.set(true)
        assertTrue("l2" in ReflectionHelpers.getField<List<PadView.Control>>(pad, "controls").map { it.key })
    }

    @Test fun theMenuStopsItAndSettingsCountAtOnce() {
        open()
        assertEquals("pause false", told.last { it.startsWith("pause") })
        a.over.menu.open(); idle(500)
        assertEquals("pause true", told.last { it.startsWith("pause") })
        (menu().row(Values.VOLUME) as Setting.Range).set.set(40)
        settle()
        assertEquals(40, ShadowNative.config.audioVolume)
        assertTrue(menu().flatMap { it.items }.none { it.key in setOf("fast", Values.FAST, Values.KEEP_PLACE, Values.FILTER, Values.LATENCY, "state_save") })
        a.over.menu.close(); idle(500)
        assertEquals("pause false", told.last { it.startsWith("pause") })
        assertTrue(a.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B, 0, 0, 5, 0, 0, InputDevice.SOURCE_GAMEPAD)))
        assertEquals("pad 0 100", told.last())
        a.leave(); settle()
        assertTrue("quit" in told)
        assertTrue(Dirs.left(ctx).isFile)
    }

    @Test fun whatIsTypedIsShownAboveTheKeyboard() {
        open()
        a.setKeyboardActive(true); idle(100)
        assertEquals(View.GONE, a.over.pad.visibility)
        a.updateNativeImeState(true, false, "Hello", 0, 0, 3, false, "Enter"); idle()
        assertEquals("Hel|lo", ReflectionHelpers.getField<android.widget.TextView>(a, "typed").text)
        val strip = ReflectionHelpers.getField<ViewGroup>(a, "typing")
        assertEquals(View.VISIBLE, strip.visibility)
        layout(); shot("vita-typing")
        strip.getChildAt(1).performClick(); idle()
        assertTrue("submit" in told)
        a.setKeyboardActive(false); a.clearNativeImeState(); idle(100)
        assertEquals(View.GONE, strip.visibility)
        assertEquals(View.VISIBLE, a.over.pad.visibility)
    }

    @Test fun picturesOfTheWindow() {
        SharedDefaults.prefs(ctx).edit().putInt(SharedDefaults.SIDE_BARS, SideView.STATS).commit()
        open()
        idle(2300); layout(); shot("vita")
        a.over.values[Values.TOUCH] = "off"
        for (s in 1..3) { a.over.values[Values.SIDES] = "$s"; a.over.applyAll(); layout(); shot("vita-side$s") }
        a.over.values[Values.TOUCH] = "on"; a.over.editTouch(); layout(); shot("edit-vita")
    }

    private fun shot(name: String) {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        a.window.decorView.draw(Canvas(b))
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { Bitmap.createScaledBitmap(b, W / 2, H / 2, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object { const val W = 2772; const val H = 1272 }
}
