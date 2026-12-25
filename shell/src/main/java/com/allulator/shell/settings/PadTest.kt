package com.allulator.shell.settings

import android.content.Context
import android.hardware.input.InputManager
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.allulator.core.PadFeel
import com.allulator.core.Pads
import com.allulator.core.PlayStation
import com.allulator.ui.Radius
import com.allulator.ui.Space

/** The controller test: what is pressed and moved right now. While it is open the window sends it everything a controller does. */
class PadTest(private val ctx: Context, private val leave: () -> Unit) {
    /** The connected controllers, by name. */
    var pads by mutableStateOf<List<InputDevice>>(emptyList())
        private set
    val titles: List<String> get() = pads.map { it.name.orEmpty().ifEmpty { "Controller" } }

    val pressed = mutableStateMapOf<Int, Boolean>()
    /** The buttons drawn: the usual ones, and the others that this phone has seen. */
    var buttons by mutableStateOf(Pads.usual + Pads.extra(ctx))
        private set
    var last by mutableStateOf<Int?>(null)
        private set
    var left by mutableStateOf(Offset.Zero)
        private set
    var right by mutableStateOf(Offset.Zero)
        private set
    var triggers by mutableStateOf(0f to 0f)
        private set
    private var used by mutableStateOf(0)

    fun look() { pads = Pads.connected() }

    private val names get() = pads.firstOrNull { it.id == used }?.let(PlayStation::names) ?: Pads.names()

    /** As it is called on the controller in hand. */
    fun name(button: Int): String = Pads.name(ctx, button, names)

    /** What the button does in a game, when that was changed. */
    fun does(button: Int): String? = Pads.map(ctx)[button]?.let { to ->
        if (to == Pads.NOTHING) "Nothing" else if (to == KeyEvent.KEYCODE_BUTTON_MODE) "Allulator's menu" else name(to)
    }

    val deadZone: Float get() = (Pads.chosenDeadZone(ctx) ?: 0) / 100f

    /** @return true: it was a controller's */
    fun key(e: KeyEvent): Boolean {
        val ofPad = e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK) || KeyEvent.isGamepadButton(e.keyCode)
        if (!ofPad || e.isSystem && e.keyCode != KeyEvent.KEYCODE_BACK) return false
        val button = if (e.keyCode == KeyEvent.KEYCODE_BACK) KeyEvent.KEYCODE_BUTTON_SELECT else Pads.button(e)
        used = e.deviceId
        val down = e.action == KeyEvent.ACTION_DOWN
        if (down) pressed[button] = true else pressed.remove(button)
        if (down && e.repeatCount == 0) {
            last = button
            Pads.met(ctx, button)
            buttons = Pads.usual + Pads.extra(ctx)
        }
        if (button == KeyEvent.KEYCODE_BUTTON_B && !e.isCanceled && !down && e.eventTime - e.downTime >= HOLD_MS) leave()
        return true
    }

    fun motion(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return false
        used = e.deviceId
        left = Offset(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y))
        val (x, y) = Pads.right(e.device, e.source)
        right = Offset(e.getAxisValue(x), e.getAxisValue(y))
        triggers = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) to maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        val hat = e.getAxisValue(MotionEvent.AXIS_HAT_X) to e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        for ((code, on) in listOf(KeyEvent.KEYCODE_DPAD_LEFT to (hat.first < -0.5f), KeyEvent.KEYCODE_DPAD_RIGHT to (hat.first > 0.5f), KeyEvent.KEYCODE_DPAD_UP to (hat.second < -0.5f), KeyEvent.KEYCODE_DPAD_DOWN to (hat.second > 0.5f)))
            if (on) { if (pressed.put(code, true) == null) last = code } else pressed.remove(code)
        return true
    }

    /** @return what to say when nothing moves, or null */
    fun vibrate(): String? {
        val strength = Pads.rumble(ctx)
        if (strength == 0) return "Vibration is off."
        val device = pads.firstOrNull { it.id == used } ?: pads.firstOrNull() ?: return "No controller is connected."
        if (PadFeel.rumble(device.id, strength / 100f, strength / 100f, 500)) return null
        PadFeel.trouble(device.id)?.let { return it }
        val own = device.vibratorManager.takeIf { it.vibratorIds.isNotEmpty() }
        val motors = own ?: ctx.getSystemService(VibratorManager::class.java)
        motors.vibrate(CombinedVibration.createParallel(VibrationEffect.createOneShot(500, (255 * strength / 100).coerceAtLeast(1))))
        return if (own != null) null else "Allulator finds no motors in this controller, so the phone vibrates, in games too."
    }

    companion object {
        const val HOLD_MS = 800L
        val PAD = listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PadTestScreen(test: PadTest, back: () -> Unit, change: () -> Unit, say: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    DisposableEffect(test) {
        test.look()
        val inputs = ctx.getSystemService(InputManager::class.java)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = test.look()
            override fun onInputDeviceRemoved(id: Int) = test.look()
            override fun onInputDeviceChanged(id: Int) = test.look()
        }
        inputs.registerInputDeviceListener(listener, null)
        onDispose { inputs.unregisterInputDeviceListener(listener) }
    }
    Column(Modifier.fillMaxSize().background(scheme.background), horizontalAlignment = Alignment.CenterHorizontally) {
        PageTitle("Try your controller", back)
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s),
            Arrangement.spacedBy(Space.l),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(if (test.pads.isEmpty()) "No controller is connected" else test.titles.joinToString("\n"), style = MaterialTheme.typography.titleMedium, color = scheme.onBackground)
                Text(
                    if (test.pads.isEmpty()) "Plug it in, or pair it in the phone's Bluetooth settings." else "Press every button once, also those on the back. Hold ${test.name(KeyEvent.KEYCODE_BUTTON_B)} to leave.",
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
                )
            }
            Row(Modifier.fillMaxWidth().clip(Radius.card).background(scheme.surfaceContainer).padding(Space.l), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Stick("Left stick", test.left, test.deadZone, test.triggers.first, test.name(KeyEvent.KEYCODE_BUTTON_L2))
                Stick("Right stick", test.right, test.deadZone, test.triggers.second, test.name(KeyEvent.KEYCODE_BUTTON_R2))
            }
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s), Arrangement.spacedBy(Space.s)) {
                (test.buttons + PadTest.PAD).forEach { b -> Key(test.name(b), test.does(b), test.pressed.containsKey(b)) }
            }
            Text(test.last?.let { "Last pressed: ${test.name(it)}" } ?: "Nothing was pressed yet", style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                FilledTonalButton(change) { Text("Change the buttons") }
                FilledTonalButton({ test.vibrate()?.let(say) }) { Text("Vibrate") }
            }
        }
    }
}

@Composable
private fun Key(name: String, does: String?, on: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) scheme.primary else scheme.surfaceContainer).padding(horizontal = Space.m, vertical = Space.s),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall, color = if (on) scheme.onPrimary else scheme.onSurface)
        if (does != null) Text(does, style = MaterialTheme.typography.bodySmall, color = if (on) scheme.onPrimary else scheme.onSurfaceVariant)
    }
}

/** A stick as a dot in its circle, with its dead zone, and the trigger of its side below. */
@Composable
private fun Stick(name: String, at: Offset, zone: Float, trigger: Float, triggerName: String) {
    val scheme = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Canvas(Modifier.size(104.dp)) {
            val r = size.minDimension / 2 - 8.dp.toPx()
            drawCircle(scheme.outline, r, style = Stroke(2.dp.toPx()))
            if (zone > 0f) drawCircle(scheme.surfaceContainerHighest, r * zone)
            drawCircle(scheme.primary, 8.dp.toPx(), center + Offset(at.x.coerceIn(-1f, 1f), at.y.coerceIn(-1f, 1f)) * r)
        }
        Text(name, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        Box(Modifier.size(width = 104.dp, height = 6.dp)) { LinearProgressIndicator({ trigger.coerceIn(0f, 1f) }, Modifier.fillMaxSize(), drawStopIndicator = {}) }
        Text(triggerName, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}
