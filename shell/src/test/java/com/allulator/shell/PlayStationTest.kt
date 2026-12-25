package com.allulator.shell

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.allulator.core.EngineId
import com.allulator.core.PadFeel
import com.allulator.core.PadNames
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.allulator.core.Topic
import com.allulator.shell.settings.topicPage
import com.allulator.shell.start.AGREEMENT_VERSION
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowUsbManager
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** A PlayStation controller: its own names everywhere, its page, and what goes down the cable and when. */
@Config(shadows = [Plugged::class, Socket::class, Wire::class])
class PlayStationTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @After fun unplug() { Plugged.pads = emptyList(); Wire.log.clear(); Wire.listens = false; Socket.questions = 0 }

    @Test fun theNamesAreThoseOnTheController() {
        fun names() = listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_MODE).map { Pads.name(app, it) }
        val xbox = listOf("A", "Y", "LB", "RT", "View", "Menu", "Logo button")
        assertEquals(xbox, names())
        for (product in listOf(0x0CE6, 0x0DF2)) {
            Plugged.pads = listOf(pad(1, 0x054C, product))
            assertEquals(listOf("Cross", "Triangle", "L1", "R2", "Create", "Options", "PS button"), names())
        }
        for (product in listOf(0x05C4, 0x09CC)) {
            Plugged.pads = listOf(pad(1, 0x054C, product))
            assertEquals(listOf("Cross", "Triangle", "L1", "R2", "Share", "Options", "PS button"), names())
        }
        assertEquals(PadNames.DUALSHOCK, Pads.names())
        assertEquals(listOf("\u2715", "R1", "Share", "L3"), listOf("A", "RB", "View", "L3").map(Pads::cap))
        // two kinds at once: one set of names has to do
        Plugged.pads = listOf(pad(1, 0x054C, 0x0CE6), pad(2, 0x045E, 0x0B12))
        assertEquals(xbox, names())
        assertEquals("A", Pads.cap("A"))
    }

    @Test fun thePage() {
        Plugged.pads = listOf(pad(1, 0x054C, 0x0CE6))
        AppPrefs(app).agreement = AGREEMENT_VERSION
        val now = Executor { it.run() }
        val model = Model(app, listOf(FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor")), About("1", "", emptyList()), Workers(now) { now }) { true }
        model.activity = compose.activity
        model.prepare()
        compose.setContent { AllulatorUi(model) { } }
        compose.waitForIdle()
        fun tap(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }
        compose.runOnIdle { model.open(model.topicPage(app, Topic.CONTROLS)) }
        compose.waitForIdle()
        compose.onNodeWithText("The PS button, or Create and Options held together").performScrollTo().assertIsDisplayed()
        tap("PlayStation controller")
        picture("playstation")
        tap("Right trigger, R2")
        picture("playstation-trigger")
        tap("Click")
        assertEquals("CLICK", SharedDefaults.prefs(app).getString(PadFeel.RIGHT, null))
        compose.runOnIdle { model.back() }
        compose.waitForIdle()
        tap("Try your controller")
        compose.runOnIdle { model.padTest!!.key(KeyEvent(1, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_X, 0, 0, 1, 0, 0, InputDevice.SOURCE_GAMEPAD)) }
        compose.waitForIdle()
        picture("playstation-test")
        compose.onNodeWithText("Last pressed: Square").performScrollTo().assertIsDisplayed()
        tap("Change the buttons")
        compose.onNodeWithText("Cross, Circle, Square and Triangle").assertIsDisplayed()
    }

    /** One test for the whole life of it: it is one object for the process. */
    @Test fun theTriggersAreToldOnceAndOnlyWithPermission() {
        val shared = SharedDefaults.prefs(app)
        val usb = shadowOf(app.getSystemService(UsbManager::class.java))
        val device = dualSense("/dev/bus/usb/001/005")
        fun choose(value: String) = ((PadFeel.sections(app).first().items.first { it.key == PadFeel.LEFT }) as Setting.Choice).set.set(value)
        fun look() { settle(); }
        Plugged.pads = listOf(pad(1, 0x054C, 0x0CE6))
        usb.addOrUpdateUsbDevice(device, false)
        PadFeel.follow(app, null)
        val window = Robolectric.buildActivity(Activity::class.java).setup()
        look()
        assertEquals(0, Socket.questions)   // nothing is chosen, so nobody is asked
        assertTrue(Wire.log.isEmpty())

        choose("FIRM"); look()
        assertEquals(1, Socket.questions)
        // the person says no: the window comes back, and they are left alone
        window.pause().resume(); look()
        assertEquals(1, Socket.questions)
        assertTrue(Wire.log.isEmpty())
        // they choose it again and say yes
        choose("FIRM"); look()
        assertEquals(2, Socket.questions)
        usb.addOrUpdateUsbDevice(device, true)
        window.pause().resume(); look()
        val firm = "02 0c 00 00 00 00 00 00 00 00 00 05 00 00 00 00 00 00 00 00 00 00 21 fe 03 b0 6d db 36 00 00 00 00"
        assertEquals(listOf("ask", "claim", "bulk $firm", "release", "close"), Wire.log)
        // the driver brings it back as a new controller
        Wire.log.clear()
        Plugged.pads = listOf(pad(2, 0x054C, 0x0CE6))
        window.pause().resume(); look()
        assertTrue(Wire.log.isEmpty())

        // one that listens past the driver never goes away, and follows the game
        Wire.listens = true
        choose("SHAKE"); look()
        assertFalse("claim" in Wire.log)
        assertEquals("past 02 0c 00 00 00 00 00 00 00 00 00 05 00 00 00 00 00 00 00 00 00 00 05 00 00 00 00 00 00 00 00 00 00", Wire.log.last())   // the game is quiet
        assertFalse(PadFeel.rumble(2, 1f, 0.2f, 0))   // no fine vibration here: the plain one is the engine's
        look()
        assertTrue(Wire.log.last(), Wire.log.last().startsWith("past 02 0c 00 00 00 00 00 00 00 00 00 05 00 00 00 00 00 00 00 00 00 00 26 fe 03 f8 ff ff 3f 00 00 1e"))
        assertFalse(PadFeel.rumble(7, 1f, 1f, 0))   // another controller's

        // out it goes, and in again: that is another time
        Wire.listens = false
        choose("CLICK"); look()
        usb.removeUsbDevice(device)
        Plugged.pads = emptyList()
        window.pause().resume(); look()
        Wire.log.clear()
        usb.addOrUpdateUsbDevice(dualSense("/dev/bus/usb/001/006"), true)
        Plugged.pads = listOf(pad(3, 0x054C, 0x0CE6))
        window.pause().resume(); look()
        assertEquals(listOf("ask", "claim", "bulk", "release", "close"), Wire.log.map { it.substringBefore(' ') })
        val said = (PadFeel.sections(app)[1].items.last() as Setting.Task).run.run(app, TaskInput("", null), Work("")).message
        assertEquals("Plain vibration. Pull the triggers now.", said)

        // one that takes nothing is not tried again and again
        Wire.log.clear()
        Wire.takes = false
        choose("LIGHT"); look()
        window.pause().resume(); look()
        assertEquals(1, Wire.log.count { it == "claim" })
        assertEquals(1, Wire.log.count { it == "release" })
        Wire.takes = true
        window.pause(); look()
        assertFalse(shared.getString("ps_sent", "")!!.endsWith("LIGHT OFF"))
    }

    /** The Kishi's motors are not Android's: they are asked for by their own interface, at the first vibration, and get nothing but frames. */
    @Test fun aKishiShakesByItselfAndOnlyThroughItsHaptics() {
        val usb = shadowOf(app.getSystemService(UsbManager::class.java))
        val first = kishi("/dev/bus/usb/001/007")
        Plugged.pads = listOf(pad(20, 0x1532, 0x0724))
        usb.addOrUpdateUsbDevice(first, false)
        PadFeel.follow(app, 0xFF00FF)
        val window = Robolectric.buildActivity(Activity::class.java).setup()
        settle()
        assertEquals(1, Socket.questions)
        assertFalse(PadFeel.rumble(20, 1f, 1f, 0))   // not allowed: the phone vibrates
        window.pause().resume(); settle()
        assertEquals(1, Socket.questions)   // once for each plugging in
        assertEquals("Allow Allulator to use the controller, then try again.", PadFeel.trouble(20))
        assertEquals(2, Socket.questions)   // unless the person tries it

        usb.addOrUpdateUsbDevice(first, true)
        window.pause().resume(); settle()
        assertTrue(Wire.log.isEmpty())   // nothing is taken from other apps before a game vibrates
        assertTrue(PadFeel.rumble(20, 1f, 1f, 0))
        val both = "bulk 02 13 00 01 0e 3d fc 57 e2 bf 15 f8 a3 fa 3f d1 fe 8f f4 60"
        waitFor { Wire.log.count { it == both } >= 2 }
        assertTrue(PadFeel.hasOwn(20))
        assertFalse(PadFeel.hasOwn(21))
        assertTrue(PadFeel.rumble(20, 0f, 0f, 0))
        val still = "bulk 02 13 00 01 0e 3d 00 50 02 80 14 00 a2 02 30 11 80 8c 04 60"
        waitFor { Wire.log.lastOrNull { it.startsWith("bulk") } != both }
        val said = Wire.log.size
        Thread.sleep(150)
        assertEquals(said, Wire.log.size)   // at rest nothing is sent, so that it can sleep
        assertEquals("claim 4", Wire.log.first())
        assertEquals(1, Wire.log.count { it.startsWith("bulk") && it != both })
        assertEquals(null, PadFeel.trouble(20))

        // a dull touch and a sharp one are not the same height
        PadFeel.touch(20, 32 / 63f, 1f)
        waitFor { "bulk 02 13 00 01 0e 3d 81 1c 08 e0 47 02 33 02 38 11 c0 8e 04 60" in Wire.log }

        // the window goes away: it is quiet and free for others
        window.pause(); settle()
        waitFor { Wire.log.last() == "close" }
        assertEquals("release", Wire.log[Wire.log.size - 2])

        // another app has it
        Wire.log.clear()
        Wire.free = false
        window.resume(); settle()
        assertFalse(PadFeel.rumble(20, 1f, 1f, 0))
        assertTrue(PadFeel.trouble(20)!!.startsWith("Another app uses"))
        assertEquals(1, Wire.log.count { it.startsWith("claim") })
        Wire.free = true

        // one that does not answer: the phone takes over
        usb.removeUsbDevice(first)
        usb.addOrUpdateUsbDevice(kishi("/dev/bus/usb/001/008"), true)
        window.pause().resume(); settle()
        Wire.answers = false
        PadFeel.rumble(20, 1f, 1f, 0)
        waitFor { !PadFeel.rumble(20, 1f, 1f, 0) }
        Wire.answers = true
        waitFor { PadFeel.rumble(20, 1f, 1f, 0) }

        // off: it is left alone
        (PadFeel.ownRow(app) as Setting.Toggle).set.set(false); settle()
        assertFalse(PadFeel.rumble(20, 1f, 1f, 0))
        (PadFeel.ownRow(app) as Setting.Toggle).set.set(true); settle()
        Plugged.pads = emptyList()
        assertEquals(null, PadFeel.ownRow(app))
        window.pause(); settle()
    }

    private fun waitFor(what: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!what()) { check(System.nanoTime() < end) { Wire.log.takeLast(5).joinToString("\n") }; Thread.sleep(10) }
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        for (l in ShadowLooper.getAllLoopers()) if (l != Looper.getMainLooper() && l.thread.isAlive) shadowOf(l).idleFor(java.time.Duration.ofSeconds(1))
    }

    private fun pad(id: Int, vendor: Int, product: Int): InputDevice {
        val kind = Class.forName("android.view.InputDevice\$Builder")
        val b = kind.getDeclaredConstructor().newInstance()
        fun set(name: String, type: Class<*>, v: Any) = kind.getMethod(name, type).invoke(b, v)
        set("setId", Int::class.java, id)
        set("setName", String::class.java, when (vendor) { 0x054C -> "DualSense Wireless Controller"; 0x1532 -> "Razer Razer Kishi V3 Pro"; else -> "Xbox Wireless Controller" })
        set("setVendorId", Int::class.java, vendor)
        set("setProductId", Int::class.java, product)
        set("setDescriptor", String::class.java, "pad$id")
        set("setSources", Int::class.java, InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)
        return kind.getMethod("build").invoke(b) as InputDevice
    }

    /** As the controller tells it: three interfaces of sound, and one with a way in and a way out. */
    private fun dualSense(name: String) = usbDevice(name, 0x054C, 0x0CE6, listOf(face(0, 1), face(1, 1), face(2, 1), face(3, 3, null, 0x84, 0x03)))

    /** A Kishi V3 Pro, as Android lists it. */
    private fun kishi(name: String) = usbDevice(name, 0x1532, 0x0724, listOf(face(0, 3, null, 0x81), face(1, 3, null, 0x82), face(2, 3, "Razer Notify (*)", 0x83), face(3, 3, "Razer Protocol2.5", 0x02), face(4, 3, "Razer HD Haptics Specifications", 0x84, 0x04)))

    private fun face(id: Int, kind: Int, name: String? = null, vararg ends: Int): UsbInterface {
        val int = Int::class.java
        val points = ends.map { ReflectionHelpers.callConstructor(UsbEndpoint::class.java, ClassParameter(int, it), ClassParameter(int, 3), ClassParameter(int, 64), ClassParameter(int, 6)) }
        return ReflectionHelpers.callConstructor(UsbInterface::class.java, ClassParameter(int, id), ClassParameter(int, 0), ClassParameter(String::class.java, name), ClassParameter(int, kind), ClassParameter(int, 0), ClassParameter(int, 0))
            .also { ReflectionHelpers.callInstanceMethod<Any?>(it, "setEndpoints", ClassParameter(Array<android.os.Parcelable>::class.java, points.toTypedArray<android.os.Parcelable>())) }
    }

    private fun usbDevice(name: String, vendor: Int, product: Int, faces: List<UsbInterface>): UsbDevice {
        val int = Int::class.java
        val whole = ReflectionHelpers.callConstructor(UsbConfiguration::class.java, ClassParameter(int, 1), ClassParameter(String::class.java, null), ClassParameter(int, 0), ClassParameter(int, 250))
        ReflectionHelpers.callInstanceMethod<Any?>(whole, "setInterfaces", ClassParameter(Array<android.os.Parcelable>::class.java, faces.toTypedArray<android.os.Parcelable>()))
        val text = String::class.java
        val reader = Class.forName("android.hardware.usb.IUsbSerialReader")
        val yes = Boolean::class.java
        return ReflectionHelpers.callConstructor(UsbDevice::class.java, ClassParameter(text, name), ClassParameter(int, vendor), ClassParameter(int, product), ClassParameter(int, 0), ClassParameter(int, 0), ClassParameter(int, 0),
            ClassParameter(text, "Maker"), ClassParameter(text, "Controller"), ClassParameter(text, "1"), ClassParameter(Array<UsbConfiguration>::class.java, arrayOf(whole)), ClassParameter(reader as Class<Any>, ReflectionHelpers.createNullProxy(reader)),
            ClassParameter(yes, true), ClassParameter(yes, true), ClassParameter(yes, false), ClassParameter(yes, false), ClassParameter(yes, false))
    }
}

/** What is connected. */
@Implements(InputDevice::class)
class Plugged {
    companion object {
        var pads: List<InputDevice> = emptyList()
        @JvmStatic @Implementation fun getDeviceIds(): IntArray = pads.map { it.id }.toIntArray()
        @JvmStatic @Implementation fun getDevice(id: Int): InputDevice? = pads.firstOrNull { it.id == id }
    }
}

@Implements(UsbManager::class)
class Socket : ShadowUsbManager() {
    @Implementation fun requestPermission(device: UsbDevice, answer: PendingIntent) { questions++ }
    companion object { var questions = 0 }
}

/** The controller at the other end: what it was told. */
@Implements(UsbDeviceConnection::class)
class Wire {
    private var kishi = false
    @Implementation fun claimInterface(face: UsbInterface, force: Boolean): Boolean {
        kishi = face.name != null
        log += if (kishi) "claim ${face.id}" else "claim"
        if (!kishi) assertEquals(3, face.id)
        return free
    }
    @Implementation fun releaseInterface(face: UsbInterface): Boolean { log += "release"; return true }
    @Implementation fun close() { log += "close" }
    @Implementation fun bulkTransfer(end: UsbEndpoint, b: ByteArray, size: Int, wait: Int): Int {
        if (kishi && end.address == 0x84) { if (answers) { b[0] = 1; b[4] = 0x0E }; return if (answers) 20 else -1 }
        log += "bulk ${hex(b)}"
        assertEquals(if (kishi) 0x04 else 0x03, end.address)
        return if (takes) size else -1
    }
    @Implementation fun controlTransfer(type: Int, request: Int, value: Int, index: Int, b: ByteArray, size: Int, wait: Int): Int {
        if (type == 0xA0 && request == 1 && value == 0x320 && index == 3) { log += "ask"; if (listens) b[0] = 0x20; return if (listens) size else -1 }
        if (type == 0x20 && request == 9 && value == 0x202 && index == 3) { log += "past ${hex(b)}"; return if (listens) size else -1 }
        return -1
    }
    /** Up to the end of the triggers. */
    private fun hex(b: ByteArray) = b.take(33).joinToString(" ") { "%02x".format(it) }
    companion object { val log = java.util.Collections.synchronizedList(ArrayList<String>()); var listens = false; var takes = true; @Volatile var answers = true; var free = true }
}
