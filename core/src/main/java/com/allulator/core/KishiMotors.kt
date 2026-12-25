package com.allulator.core

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import kotlin.concurrent.thread

/**
 * The motors of a Razer Kishi with "Sensa HD" (V3 Pro, V3 Pro XL and others with the same interface). Android shows such a controller without
 * any motor: they are on a USB interface of their own, which takes [KishiFrame]s. Its buttons and sticks stay with Android.
 *
 * Its rules, found out by others: it gets frames and nothing else, for a question or a setting makes it deaf until it is plugged in again; one
 * frame every 30 ms while something shakes, one without strength at the end, and nothing at rest, or it does not sleep and then goes deaf too.
 * Only one app at a time can have the interface: Razer's own app is the other one that wants it.
 */
internal class KishiMotors(private val app: Application) {
    private enum class State { NONE, NOT_ALLOWED, ALLOWED, BUSY, OPEN }
    @Volatile private var state = State.NONE
    /** Read by the engines' threads: the controllers that it is. */
    @Volatile private var ours: Set<Int> = emptySet()
    @Volatile private var line: Line? = null
    private var device: UsbDevice? = null
    private var again = 0L

    private val usb: UsbManager? get() = app.getSystemService(UsbManager::class.java)
    private val shared get() = SharedDefaults.prefs(app)

    /** What is connected now. @param ask whether the phone may ask the person now: at most once for each plugging in */
    @Synchronized fun look(pads: List<InputDevice>, ask: Boolean) {
        val manager = usb
        val mine = pads.filter { it.vendorId == RAZER }
        val now = if (mine.isEmpty() || manager == null || !on(shared)) null else find(manager)
        if (now == null) { letGo(); return }
        ours = mine.map { it.id }.toSet()
        if (now.deviceName != device?.deviceName) { close(); again = 0; state = State.NONE }
        device = now
        if (line != null) return
        state = if (!manager!!.hasPermission(now)) State.NOT_ALLOWED else if (state == State.BUSY) State.BUSY else State.ALLOWED
        if (state != State.NOT_ALLOWED || !ask) return
        val plug = "${Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)}:${now.deviceName}"
        if (shared.getString(ASKED, null) == plug) return
        shared.edit().putString(ASKED, plug).commit()
        question(manager, now)
    }

    /** The answer needs no receiver: the question is a window of its own, and the one under it comes to the front again after it. */
    private fun question(manager: UsbManager, d: UsbDevice) =
        manager.requestPermission(d, PendingIntent.getBroadcast(app, 0, Intent("${app.packageName}.USB").setPackage(app.packageName), PendingIntent.FLAG_MUTABLE))

    @Synchronized fun letGo() { close(); ours = emptySet(); device = null; state = State.NONE }

    private fun close() { line?.close(); line = null; if (state == State.OPEN) state = State.ALLOWED }

    fun has(id: Int): Boolean = id in ours && state != State.NOT_ALLOWED

    /** The window goes away. */
    fun hush() { line?.play(KishiFrame.STILL, PadFeel.HOLD) }

    /** @param ms how long, or [PadFeel.HOLD]. @return whether the controller shakes by itself now. If not, something else has to */
    fun play(id: Int, feel: KishiFrame.Feel, ms: Int): Boolean {
        if (id !in ours) return false
        val to = line?.takeIf { it.alive } ?: open() ?: return false
        to.play(feel, ms)
        return to.answers
    }

    /** At the first vibration, and not before: until then Razer's own app may have it. */
    @Synchronized private fun open(): Line? {
        line?.let { if (it.alive) return it else close() }
        val d = device ?: return null
        if (state == State.NOT_ALLOWED || state == State.NONE || SystemClock.uptimeMillis() < again) return null
        val made = try { usb?.let { Line.open(it, d) } } catch (e: RuntimeException) { Log.w(TAG, e); null }   // it was pulled out just now
        line = made
        state = if (made != null) State.OPEN else State.BUSY
        if (made == null) again = SystemClock.uptimeMillis() + AGAIN_MS
        return made
    }

    /** For the page where a controller is tried. @return what the person can do, or null: it is none of these, or it shakes */
    @Synchronized fun trouble(id: Int): String? {
        val d = device
        if (id !in ours || d == null) return null
        return when {
            state == State.NOT_ALLOWED -> { usb?.let { question(it, d) }; "Allow Allulator to use the controller, then try again." }
            state == State.BUSY -> "Another app uses the controller's vibration, most likely Razer Nexus. Close it, then plug the controller in again."
            line?.answers == false -> "The controller does not answer. Plug it in again."
            else -> null
        }
    }

    /** The way to the interface, and the thread that keeps the frames coming. */
    private class Line(private val usb: UsbDeviceConnection, private val face: UsbInterface, private val out: UsbEndpoint, private val back: UsbEndpoint) {
        private val lock = Object()
        private var want = KishiFrame.STILL
        private var until = Long.MAX_VALUE
        @Volatile var alive = true
            private set
        /** It has played what it got last. */
        @Volatile var answers = true
            private set

        init { thread(name = "kishi", isDaemon = true, priority = Thread.MAX_PRIORITY) { run() } }

        fun play(feel: KishiFrame.Feel, ms: Int) = synchronized(lock) {
            want = feel
            until = if (ms > 0) SystemClock.uptimeMillis() + ms else Long.MAX_VALUE
            lock.notifyAll()
        }

        fun close() = synchronized(lock) { alive = false; lock.notifyAll() }

        private fun run() {
            var shaking = false
            var unheard = 0
            var next = 0L
            try {
                while (true) {
                    val now = synchronized(lock) {
                        if (SystemClock.uptimeMillis() >= until) want = KishiFrame.STILL
                        while (alive && want.still && !shaking) lock.wait()
                        if (alive) want else KishiFrame.STILL
                    }
                    if (now.still && !shaking) break   // closed at rest
                    val wait = next - SystemClock.uptimeMillis()
                    if (wait > 0) Thread.sleep(wait)
                    next = SystemClock.uptimeMillis() + KishiFrame.MS
                    val frame = KishiFrame.bytes(now)
                    if (usb.bulkTransfer(out, frame, frame.size, WAIT_MS) != frame.size) { Log.i(TAG, "it takes no more"); break }
                    val answer = ByteArray(64)
                    unheard = if (KishiFrame.isAnswer(answer, usb.bulkTransfer(back, answer, answer.size, KishiFrame.MS))) 0 else unheard + 1
                    answers = unheard < DEAF
                    shaking = !now.still
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, e)
            } finally {
                alive = false
                usb.releaseInterface(face)
                usb.close()
            }
        }

        companion object {
            fun open(manager: UsbManager, device: UsbDevice): Line? {
                val face = haptics(device) ?: return null
                val ends = (0 until face.endpointCount).map(face::getEndpoint)
                val usb = manager.openDevice(device) ?: return null
                if (!usb.claimInterface(face, true)) { Log.i(TAG, "another app has it"); usb.close(); return null }
                return Line(usb, face, ends.first { it.direction == UsbConstants.USB_DIR_OUT }, ends.first { it.direction == UsbConstants.USB_DIR_IN })
            }
        }
    }

    companion object {
        const val OWN = "kishi_motors"
        private const val ASKED = "kishi_asked"
        private const val TAG = "PadFeel"
        private const val RAZER = 0x1532
        private const val WAIT_MS = 100
        private const val AGAIN_MS = 3_000L
        /** Frames without an answer, a second of them, until the phone vibrates instead. They go on: it may hear again. */
        private const val DEAF = 33

        /** By its name: anything sent to one of the others could change the controller. */
        private fun haptics(d: UsbDevice): UsbInterface? = (0 until d.interfaceCount).map(d::getInterface).firstOrNull { f ->
            f.interfaceClass == UsbConstants.USB_CLASS_HID && f.name.orEmpty().startsWith("Razer HD Haptics") &&
                (0 until f.endpointCount).map { f.getEndpoint(it).direction }.toSet().size == 2
        }

        private fun find(manager: UsbManager): UsbDevice? = manager.deviceList.values.firstOrNull { it.vendorId == RAZER && haptics(it) != null }

        private fun on(shared: android.content.SharedPreferences) = shared.getBoolean(OWN, true)

        /** The row for it, while such a controller is connected or it is off. */
        fun row(app: android.content.Context, changed: () -> Unit): Setting? {
            val shared = SharedDefaults.prefs(app)
            if (on(shared) && (Pads.connected().none { it.vendorId == RAZER } || app.getSystemService(UsbManager::class.java)?.let(::find) == null)) return null
            return Setting.Toggle(OWN, "Vibration in the Razer Kishi", "Close Razer Nexus first. Off: the phone vibrates", on(shared)) { shared.edit().putBoolean(OWN, it).commit(); changed() }
        }
    }
}
