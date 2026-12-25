package com.allulator.core

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.hardware.lights.Light
import android.hardware.lights.LightState
import android.hardware.lights.LightsManager
import android.hardware.lights.LightsRequest
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.CombinedVibration
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import java.lang.ref.WeakReference
import kotlin.math.max

/**
 * What a PlayStation controller has and others do not: triggers that push back, the fine vibration of its handles, and the light. Set once
 * for every game. It looks after the window in front by itself ([follow]); the engines only offer it a game's vibration ([rumble], [touch])
 * before they use the plain one.
 *
 * Android gives apps the light on every connection. The triggers and the fine vibration exist for them only on a cable.
 *
 * A Razer Kishi's own motors ([KishiMotors]) are looked after here too, so that the engines have one place to ask.
 */
object PadFeel {
    const val LEFT = "ps_trigger_left"
    const val RIGHT = "ps_trigger_right"
    /** Percent of the fine vibration. 0: the plain one. */
    const val FINE = "ps_fine"
    const val LIGHT = "ps_light"
    /** "<which plugging in>|<what the triggers were told>": every process has to know what another one told them. */
    private const val SENT = "ps_sent"
    /** The plugging in at which the person was asked whether Allulator may use the cable. */
    private const val ASKED = "ps_asked"

    /** Until the next one. */
    const val HOLD = 0

    private const val TAG = "PadFeel"
    private const val SHAKE_EVERY_MS = 30L
    private const val ARRIVED_MS = 4_000L
    /** What Linux gives the light by itself. */
    private const val BLUE = 0xFF000080.toInt()

    private lateinit var app: Application
    private var color: Int? = null
    private var window: WeakReference<Activity>? = null
    private val worker by lazy { Handler(HandlerThread("pad-feel").apply { start() }.looper) }

    // On the worker, except where it says otherwise
    private var on = false
    private val lights = HashMap<Int, LightsManager.LightsSession>()
    private var cable: DualSenseCable? = null
    private var failed: String? = null
    private enum class Triggers { UNPLUGGED, WAITING, TOLD, FAILED }
    @Volatile private var state = Triggers.UNPLUGGED
    /** Read by the engines' threads: the controller that has the fine vibration, and the ones that are Sony's. */
    @Volatile private var haptics: Pair<Int, PadHaptics>? = null
    @Volatile private var ours: Set<Int> = emptySet()
    @Volatile private var shakes = false
    @Volatile private var level = 0f
    /** A Razer Kishi's motors, which Android does not know of. */
    @Volatile private var kishi: KishiMotors? = null

    // ---- the window in front ----

    /** For the whole process. @param color of the platform whose games run in it, or null in the one with Allulator's own screens */
    fun follow(app: Application, color: Int?) {
        this.app = app
        this.color = color
        kishi = KishiMotors(app)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                window = WeakReference(a)
                worker.removeCallbacks(leave)
                worker.post(enter)
            }
            override fun onActivityPaused(a: Activity) {
                if (window?.get() !== a) return
                haptics?.second?.play { motors(0f, 0f, HOLD) }
                kishi?.hush()
                worker.postDelayed(leave, 500)   // another window of the same process may follow
            }
            override fun onActivityCreated(a: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
    }

    /** The platform of the game that is about to be shown, in a process that runs more than one. Before its window is in front. */
    fun platform(color: Int) { this.color = color }

    private val inputs get() = app.getSystemService(InputManager::class.java)
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val usb: UsbManager? get() = app.getSystemService(UsbManager::class.java)

    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = soon()
        override fun onInputDeviceRemoved(id: Int) = soon()
        override fun onInputDeviceChanged(id: Int) = Unit
    }
    private val outputs = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = soon()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = soon()
    }

    private val enter = Runnable {
        if (!on) {
            on = true
            inputs.registerInputDeviceListener(devices, worker)
            audio.registerAudioDeviceCallback(outputs, worker)
        }
        look.run()
    }
    private val leave = Runnable {
        if (!on) return@Runnable
        on = false
        inputs.unregisterInputDeviceListener(devices)
        audio.unregisterAudioDeviceCallback(outputs)
        worker.removeCallbacks(look)
        worker.removeCallbacks(askKishi)
        letGo()
        kishi?.letGo()
    }

    private fun letGo() {
        ours = emptySet()
        haptics?.second?.stop()
        haptics = null
        // Android turns a light off with the last one who asked for it. The process with Allulator's own screens goes on asking, so that the
        // light is what it was when a game ends
        if (color != null) { lights.values.forEach { runCatching { it.close() } }; lights.clear() }
        if (shakes) { level = 0f; tellLevel() }
        shakes = false
        cable?.close()
        cable = null
    }

    /** A controller comes as several devices, one after the other. */
    private fun soon() {
        worker.removeCallbacks(look)
        worker.postDelayed(look, 300)
    }

    /** A setting is another one now. */
    private fun changed() { if (::app.isInitialized) worker.post(look) }

    private val look = Runnable {
        if (!on) return@Runnable
        val all = Pads.connected()
        // Among Allulator's own screens the question waits until the controller's arrival was shown
        kishi?.look(all, ask = color != null)
        if (color == null) { worker.removeCallbacks(askKishi); worker.postDelayed(askKishi, ARRIVED_MS) }
        val pads = all.filter(PlayStation::isOne)
        if (pads.isEmpty()) { letGo(); state = Triggers.UNPLUGGED; return@Runnable }
        ours = pads.map { it.id }.toSet()
        for (part in listOf({ fine(pads) }, { light(pads) }, { tellTriggers() })) {
            try { part() } catch (e: RuntimeException) { Log.w(TAG, e) }   // it was pulled out just now
        }
    }

    private val askKishi = Runnable { if (on) kishi?.look(Pads.connected(), ask = true) }

    // ---- light ----

    private fun light(pads: List<InputDevice>) {
        // Asking for the light has a second use. Plain vibration switches the fine one off inside the controller, and what Android sends for the
        // light switches it on again
        val wanted = color?.takeIf { SharedDefaults.prefs(app).getBoolean(LIGHT, true) }?.let(PlayStation::light) ?: BLUE
        lights.keys.filter { id -> pads.none { it.id == id } }.forEach { lights.remove(it)?.close() }
        for (pad in pads) {
            val bar: Light = pad.lightsManager.lights.firstOrNull { it.hasRgbControl() } ?: continue
            val request = LightsRequest.Builder().addLight(bar, LightState.Builder().setColor(wanted).build()).build()
            lights.getOrPut(pad.id) { pad.lightsManager.openSession() }.requestLights(request)
        }
    }

    // ---- triggers ----

    private fun feel(key: String) = TriggerFeel.of(SharedDefaults.prefs(app).getString(key, null))

    private fun tellTriggers() {
        val manager = usb ?: return
        val device = DualSenseCable.find(manager)
        if (device == null) { cable?.close(); cable = null; shakes = false; state = Triggers.UNPLUGGED; return }
        val shared = SharedDefaults.prefs(app)
        // a number that counts up with every plugging in, and starts again when the phone does
        val plug = "${Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)}:${device.deviceName}"
        val left = feel(LEFT)
        val right = feel(RIGHT)
        val wanted = TriggerStep.wanted(left, right)
        val sent = shared.getString(SENT, null)?.split('|')?.takeIf { it.size == 2 && it[0] == plug }?.get(1)
        val allowed = manager.hasPermission(device)
        when (TriggerStep.next(wanted, sent, allowed, shared.getString(ASKED, null) == plug)) {
            TriggerStep.ASK -> {
                shared.edit().putString(ASKED, plug).commit()
                state = Triggers.WAITING
                // The answer needs no receiver: the question is a window of its own, and this one comes to the front again after it
                manager.requestPermission(device, PendingIntent.getBroadcast(app, 0, Intent("${app.packageName}.USB").setPackage(app.packageName), PendingIntent.FLAG_MUTABLE))
                return
            }
            // Once is enough when it does not take it: every try may send the controller away for a moment, and its coming back leads here again
            TriggerStep.SEND -> if (failed != "$plug|$wanted") {
                val line = cable ?: DualSenseCable.open(manager, device).also { cable = it }
                val took = line?.send(DualSenseReport.triggers(left.effect(), right.effect())) == true
                state = if (took) Triggers.TOLD else Triggers.FAILED
                if (took) shared.edit().putString(SENT, "$plug|$wanted").commit() else failed = "$plug|$wanted"
            }
            TriggerStep.NOTHING -> state = if (wanted == sent) Triggers.TOLD else Triggers.WAITING
        }
        // A trigger that shakes with the game is told all the time. That only goes where the driver does not notice
        val follows = state == Triggers.TOLD && allowed && (left == TriggerFeel.SHAKE || right == TriggerFeel.SHAKE)
        if (follows && cable == null) cable = DualSenseCable.open(manager, device)
        shakes = follows && cable?.quiet == true && tellLevel()
        if (!shakes) { cable?.close(); cable = null }
    }

    private fun shake(strength: Float, ms: Int) {
        if (!shakes) return
        if (strength != level) { level = strength; if (!worker.hasCallbacks(tell)) worker.postDelayed(tell, SHAKE_EVERY_MS) }
        worker.removeCallbacks(rest)
        if (strength > 0f && ms > 0) worker.postDelayed(rest, ms.toLong())
    }

    private val rest = Runnable { shake(0f, HOLD) }
    private val tell = Runnable { if (shakes) tellLevel() }

    /** @return whether the controller took it */
    private fun tellLevel(): Boolean = level.let { cable?.past(DualSenseReport.triggers(feel(LEFT).effect(it), feel(RIGHT).effect(it))) == true }

    // ---- vibration ----

    private fun fine(pads: List<InputDevice>) {
        val strength = SharedDefaults.prefs(app).getInt(FINE, 100)
        // with two of them nothing says which one the sound belongs to
        val pad = pads.singleOrNull()?.takeIf { PlayStation.feels(it.vendorId, it.productId) && strength > 0 && usb?.let(DualSenseCable::find) != null }
        val was = haptics
        if (pad == null) { was?.second?.stop(); haptics = null; return }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val same = was != null && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.id == was.second.device.id }
        val now = if (same) was!!.second else { was?.second?.stop(); PadHaptics.start(audio) }
        now?.strength = strength
        haptics = now?.let { pad.id to it }
    }

    /**
     * A game's two motors, 0 to 1, already as strong as the person has it. @param ms how long, or [HOLD]
     * @return whether the controller has it now. If not, it is for Android's own vibration
     */
    @JvmStatic fun rumble(device: Int, heavy: Float, light: Float, ms: Int): Boolean =
        kishi?.play(device, KishiFrame.motors(heavy, light), ms) == true || fine(device, max(heavy, light), ms) { motors(heavy, light, ms) }

    /** A Switch 2 game's vibration: how strong and how sharp, 0 to 1. As [rumble]. */
    @JvmStatic fun touch(device: Int, strength: Float, sharp: Float): Boolean =
        kishi?.play(device, KishiFrame.touch(strength, sharp), HOLD) == true || fine(device, strength, HOLD) { touch(strength, sharp, HOLD) }

    /** Whether it shakes in a way that Android does not know of, so that a phone without a motor is no reason to leave the vibration out. */
    @JvmStatic fun hasOwn(device: Int): Boolean = kishi?.has(device) == true

    /** Why it does not shake although it could, and what to do. null: nothing is wrong. May ask for the permission. */
    fun trouble(device: Int): String? = kishi?.trouble(device)

    /** The row for a controller with such motors, or null. */
    fun ownRow(ctx: Context): Setting? = KishiMotors.row(ctx, ::changed)

    private fun fine(device: Int, strength: Float, ms: Int, play: HapticWave.() -> Unit): Boolean {
        if (device !in ours) return false
        shake(strength, ms)
        val (id, handles) = haptics ?: return false
        if (id != device || !handles.works) return false
        handles.play(play)
        return true
    }

    // ---- the page ----

    fun page(): Setting.Page {
        val pads = Pads.connected().filter(PlayStation::isOne)
        return Setting.Page("ps_page", "PlayStation controller", "", if (pads.isEmpty()) "" else "Connected") { sections(it) }
    }

    fun sections(ctx: Context): List<SettingsSection> {
        val shared = SharedDefaults.prefs(ctx)
        fun trigger(key: String, title: String) = Setting.Choice(key, title, "", TriggerFeel.entries.map { Option(it.name, it.label, it.note) }, TriggerFeel.of(shared.getString(key, null)).name) {
            shared.edit().putString(key, it).remove(ASKED).commit()   // who chooses this may be asked again
            changed()
        }
        val fine = shared.getInt(FINE, 100)
        return listOf(
            SettingsSection(Topic.CONTROLS, "Triggers", listOf(trigger(LEFT, "Left trigger, L2"), trigger(RIGHT, "Right trigger, R2")),
                "Only for a DualSense with its cable. When you plug it in, the phone asks whether Allulator may use it. The feel stays until you unplug it."),
            SettingsSection(Topic.CONTROLS, "Vibration and light", listOf(
                Setting.Choice(FINE, "Fine vibration", "Needs the cable. Over Bluetooth the controller has only the plain one",
                    listOf(Option("0", "Off", "The plain one, always"), Option("50", "Soft"), Option("100", "Normal"), Option("150", "Strong")), "$fine") { shared.edit().putInt(FINE, it.toInt()).commit(); changed() },
                Setting.Toggle(LIGHT, "Light in the platform's colour during a game", "", shared.getBoolean(LIGHT, true)) { shared.edit().putBoolean(LIGHT, it).commit(); changed() },
                Setting.Task("ps_try", "Try the vibration and the triggers") { c, _, _ -> tryIt(c) },
            )),
        )
    }

    private fun tryIt(ctx: Context): TaskResult {
        val pad = Pads.connected().firstOrNull(PlayStation::isOne) ?: return TaskResult.failed("No PlayStation controller is connected.")
        val said = ArrayList<String>()
        val strength = Pads.rumble(ctx) / 100f
        if (strength == 0f) said += "Vibration is off."
        else {
            var handles = true
            for ((heavy, light) in listOf(1f to 0f, 0f to 1f, 0.7f to 0.7f)) {
                handles = rumble(pad.id, heavy * strength, light * strength, 400) && handles
                if (!handles) runCatching { plain(pad, heavy * strength, light * strength) }   // it may be pulled out in the middle
                Thread.sleep(600)
            }
            said += if (handles && haptics?.second?.works == true) "Fine vibration, through the cable." else "Plain vibration."
        }
        if (PlayStation.feels(pad.vendorId, pad.productId)) {
            val shared = SharedDefaults.prefs(ctx)
            said += when {
                state == Triggers.UNPLUGGED -> "The triggers need the cable."
                listOf(LEFT, RIGHT).all { TriggerFeel.of(shared.getString(it, null)) == TriggerFeel.OFF } -> "The triggers are off."
                state == Triggers.WAITING -> "The phone has not let Allulator use the cable. Choose the feel of a trigger again, and allow it."
                state == Triggers.FAILED -> "The controller did not take the feel of the triggers."
                shakes -> "The triggers shake with the vibration."
                else -> "Pull the triggers now."
            }
        }
        return TaskResult.done(said.joinToString(" "))
    }

    private fun plain(pad: InputDevice, heavy: Float, light: Float) {
        val motors = pad.vibratorManager
        val ids = motors.vibratorIds.sorted()
        val both = CombinedVibration.startParallel()
        var any = false
        for ((id, v) in ids.zip(if (ids.size > 1) listOf(heavy, light) else listOf(max(heavy, light)))) {
            if (v > 0f) { both.addVibrator(id, VibrationEffect.createOneShot(400, (v * 255).toInt().coerceIn(1, 255))); any = true }
        }
        if (any) motors.vibrate(both.combine())
    }
}
