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
            Cue.DONE -> R.raw.allulator_sound_pixel_done
            Cue.ERROR -> R.raw.allulator_sound_pixel_error
        }
    }

    companion object { val DEFAULT = WOOD }
}

interface Sounds {
    /** @param pan -1 left to 1 right: a step to the right is heard a little to the right */
    fun play(cue: Cue, pan: Float = 0f)

    /** No sound: tests, previews, and the menu over a game until it has its own. */
    object None : Sounds { override fun play(cue: Cue, pan: Float) = Unit }
}

val LocalSounds = staticCompositionLocalOf<Sounds> { Sounds.None }

/**
 * Plays the interface's sounds. Main thread. It takes no audio focus, so the person's music goes on, and it is silent when the phone is.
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
    private var lastMove = 0L
    private var moving = 0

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
        loaded = SoundSet.NONE
    }

    override fun play(cue: Cue, pan: Float) {
        val pool = pool ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val id = ids[cue.ordinal]
        // the first sound is asked for before it is read; any other that is not there yet would only come late
        if (id !in ready) { if (cue == Cue.BOOT) waiting = cue; return }
        var rate = 1f
        if (cue == Cue.MOVE) {
            // a held direction moves faster than the sound lasts: one at a time, and never the very same twice
            val now = SystemClock.uptimeMillis()
            if (now - lastMove < MOVE_GAP_MS) return
            lastMove = now
            if (moving != 0) pool.stop(moving)
            rate = 0.98f + Random.nextFloat() * 0.04f
        }
        val p = pan.coerceIn(-1f, 1f) * 0.4f
        val stream = pool.play(id, if (p > 0) 1 - p else 1f, if (p < 0) 1 + p else 1f, if (cue == Cue.MOVE) 0 else 1, 0, rate)
        if (cue == Cue.MOVE) moving = stream
    }

    private companion object {
        const val MOVE_GAP_MS = 45L
        /** The longest start of a game lasts 2.9 s. */
        const val LEAVE_MS = 3500L
    }
}
