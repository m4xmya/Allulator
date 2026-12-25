package com.allulator.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RawRes
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.pow
import kotlin.random.Random

/** What happened, not what it sounds like: each [SoundSet] has its own sound for it. */
enum class Cue {
    /** Home is there for the first time since the app was started. */
    BOOT,
    /** The focus, or the carousel's middle, is on the next thing. */
    MOVE,
    /** There is nothing further in that direction. */
    EDGE,
    /** A page or a choice opens, or a value is chosen. */
    SELECT,
    BACK,
    /** A game's sheet comes up. */
    SHEET,
    ON,
    OFF,
    /** A game starts. */
    LAUNCH,
    /** A controller was connected. Its beats are the ones of the picture that goes with it. */
    ENGAGE,
    /** Something the person waited for is done: a game was added, a file was installed. */
    DONE,
    /** Something did not work. */
    ERROR,
}

/** The name is what is saved. */
enum class SoundSet(val label: String) {
    NONE("Off"), WOOD("Wood"), GLASS("Glass"), PIXEL("Pixel");

    @RawRes internal fun of(cue: Cue): Int = when (this) {
        NONE -> 0
        WOOD -> when (cue) {
            Cue.BOOT -> R.raw.allulator_sound_wood_boot
            Cue.MOVE -> R.raw.allulator_sound_wood_move
            Cue.EDGE -> R.raw.allulator_sound_wood_edge
            Cue.SELECT -> R.raw.allulator_sound_wood_select
            Cue.BACK -> R.raw.allulator_sound_wood_back
            Cue.SHEET -> R.raw.allulator_sound_wood_sheet
            Cue.ON -> R.raw.allulator_sound_wood_on
            Cue.OFF -> R.raw.allulator_sound_wood_off
            Cue.LAUNCH -> R.raw.allulator_sound_wood_launch
            Cue.ENGAGE -> R.raw.allulator_sound_wood_engage
            Cue.DONE -> R.raw.allulator_sound_wood_done
            Cue.ERROR -> R.raw.allulator_sound_wood_error
        }
        GLASS -> when (cue) {
            Cue.BOOT -> R.raw.allulator_sound_glass_boot
            Cue.MOVE -> R.raw.allulator_sound_glass_move
            Cue.EDGE -> R.raw.allulator_sound_glass_edge
            Cue.SELECT -> R.raw.allulator_sound_glass_select
            Cue.BACK -> R.raw.allulator_sound_glass_back
            Cue.SHEET -> R.raw.allulator_sound_glass_sheet
            Cue.ON -> R.raw.allulator_sound_glass_on
            Cue.OFF -> R.raw.allulator_sound_glass_off
            Cue.LAUNCH -> R.raw.allulator_sound_glass_launch
            Cue.ENGAGE -> R.raw.allulator_sound_glass_engage
            Cue.DONE -> R.raw.allulator_sound_glass_done
            Cue.ERROR -> R.raw.allulator_sound_glass_error
        }
        PIXEL -> when (cue) {
            Cue.BOOT -> R.raw.allulator_sound_pixel_boot
            Cue.MOVE -> R.raw.allulator_sound_pixel_move
            Cue.EDGE -> R.raw.allulator_sound_pixel_edge
            Cue.SELECT -> R.raw.allulator_sound_pixel_select
            Cue.BACK -> R.raw.allulator_sound_pixel_back
            Cue.SHEET -> R.raw.allulator_sound_pixel_sheet
            Cue.ON -> R.raw.allulator_sound_pixel_on
            Cue.OFF -> R.raw.allulator_sound_pixel_off
            Cue.LAUNCH -> R.raw.allulator_sound_pixel_launch
            Cue.ENGAGE -> R.raw.allulator_sound_pixel_engage
            Cue.DONE -> R.raw.allulator_sound_pixel_done
            Cue.ERROR -> R.raw.allulator_sound_pixel_error
        }
    }

    companion object { val DEFAULT = WOOD }
}

interface Sounds {
    /**
     * @param pan -1 left to 1 right: a step to the right is heard a little to the right
     * @param rate the pitch: a little higher or lower with the place of what the step leads to
     */
    fun play(cue: Cue, pan: Float = 0f, rate: Float = 1f)

    /** How loud, in percent. The phone's own volume comes on top. */
    fun loud(percent: Int) = Unit

    /** Ends [cue] before its time, softly. Only the long ones can be ended. */
    fun stop(cue: Cue) = Unit

    /** No sound: tests, previews, and the menu over a game until it has its own. */
    object None : Sounds { override fun play(cue: Cue, pan: Float, rate: Float) = Unit }
}

val LocalSounds = staticCompositionLocalOf<Sounds> { Sounds.None }

/**
 * Plays the interface's sounds. Main thread. It takes no audio focus, so the person's music goes on.
 *
 * They are the app's own sounds, as a game's are: the media volume moves them, and a phone on vibrate plays them, since vibrate is about
 * calls and messages. On silent there are none. (The design had them off on vibrate too. A phone can be on vibrate all the time, and then
 * its owner chooses between three sets of sounds and never hears one.)
 *
 * [set] when the app comes to the front and when the setting changes, [leave] when it goes to the back.
 */
class UiSounds(context: Context) : Sounds {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val end = Runnable { release() }
    private var pool: SoundPool? = null
    private val ids = IntArray(Cue.entries.size)
    private val ready = HashSet<Int>()
    private var loaded = SoundSet.NONE
    private var waiting: Cue? = null
    private var volume = volume(DEFAULT_LOUD)
    private var lastMove = 0L
    private var moving = 0
    private var engaging = 0

    /** Loads [to] in the background, in place of what was loaded. [hear] is played as soon as it is there: how a new choice sounds. */
    fun set(to: SoundSet, hear: Cue? = null) {
        main.removeCallbacks(end)
        if (to == loaded) return
        release()
        loaded = to
        waiting = hear
        if (to == SoundSet.NONE) return
        val made = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        ).build()
        pool = made
        made.setOnLoadCompleteListener { from, id, status ->
            if (from !== pool || status != 0) return@setOnLoadCompleteListener
            ready += id
            waiting?.takeIf { ids[it.ordinal] == id }?.let { waiting = null; play(it) }
        }
        for (cue in Cue.entries) ids[cue.ordinal] = made.load(app, to.of(cue), 1)
    }

    /** The app is left. A game's start is still heard to its end, then the memory is given back. */
    fun leave() {
        main.removeCallbacks(end)
        main.postDelayed(end, LEAVE_MS)
    }

    fun release() {
        pool?.release()
        pool = null
        ids.fill(0)
        ready.clear()
        waiting = null
        moving = 0
        engaging = 0
        loaded = SoundSet.NONE
    }

    override fun loud(percent: Int) { volume = volume(percent) }

    override fun play(cue: Cue, pan: Float, rate: Float) {
        val pool = pool ?: return
        if (audio.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        val id = ids[cue.ordinal]
        // the first sound is asked for before it is read; any other that is not there yet would only come late
        if (id !in ready) { if (cue == Cue.BOOT) waiting = cue; return }
        var speed = rate
        if (cue == Cue.MOVE) {
            // a held direction moves faster than the sound lasts: one at a time, and never the very same twice
            val now = SystemClock.uptimeMillis()
            if (now - lastMove < MOVE_GAP_MS) return
            lastMove = now
            if (moving != 0) pool.stop(moving)
            speed *= 0.98f + Random.nextFloat() * 0.04f
        }
        val p = pan.coerceIn(-1f, 1f) * 0.4f
        val stream = pool.play(id, volume * if (p > 0) 1 - p else 1f, volume * if (p < 0) 1 + p else 1f, if (cue == Cue.MOVE) 0 else 1, 0, speed)
        if (cue == Cue.MOVE) moving = stream
        if (cue == Cue.ENGAGE) engaging = stream
    }

    override fun stop(cue: Cue) {
        val from = pool ?: return
        val stream = engaging
        if (cue != Cue.ENGAGE || stream == 0) return
        engaging = 0
        for (step in 1..FADE_STEPS) main.postDelayed({
            val left = volume * (1 - step.toFloat() / FADE_STEPS)
            if (from === pool) { if (left > 0) from.setVolume(stream, left, left) else from.stop(stream) }
        }, step * FADE_MS / FADE_STEPS)
    }

    companion object {
        const val DEFAULT_LOUD = 80
        private const val MOVE_GAP_MS = 45L
        /** The longest start of a game lasts 2.9 s. */
        private const val LEAVE_MS = 3500L
        private const val FADE_MS = 80L
        private const val FADE_STEPS = 5

        /** An ear hears the lower half of a plain scale as nearly the same. */
        internal fun volume(percent: Int) = ((percent.coerceIn(0, 100) / 100f).pow(1.6f) * 1.25f).coerceAtMost(1f)
    }
}
