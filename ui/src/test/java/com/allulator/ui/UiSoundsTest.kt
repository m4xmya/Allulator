package com.allulator.ui

import android.app.Application
import android.media.AudioManager
import android.media.SoundPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSoundPool

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UiSoundsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val boot = R.raw.allulator_sound_wood_boot

    private fun UiSounds.pool(): ShadowSoundPool =
        Shadow.extract(UiSounds::class.java.getDeclaredField("pool").apply { isAccessible = true }.get(this) as SoundPool)

    /** The first sound is asked for before it is read, as at the start of the app. */
    private fun heardAt(ringer: Int): Boolean {
        audio.ringerMode = ringer
        val sounds = UiSounds(app)
        sounds.set(SoundSet.WOOD)
        val pool = sounds.pool()
        sounds.play(Cue.BOOT)
        pool.notifyResourceLoaded(boot, true)
        return pool.wasResourcePlayed(boot).also { sounds.release() }
    }

    @Test fun onVibrateTheAppIsHeardAndOnSilentItIsNot() {
        assertTrue(heardAt(AudioManager.RINGER_MODE_NORMAL))
        assertTrue(heardAt(AudioManager.RINGER_MODE_VIBRATE))
        assertFalse(heardAt(AudioManager.RINGER_MODE_SILENT))
    }

    @Test fun theLongOneCanBeEnded() {
        val sounds = UiSounds(app)
        sounds.set(SoundSet.WOOD)
        val pool = sounds.pool()
        val engage = R.raw.allulator_sound_wood_engage
        pool.notifyResourceLoaded(engage, true)
        sounds.stop(Cue.ENGAGE)   // nothing plays yet
        sounds.play(Cue.ENGAGE)
        sounds.stop(Cue.LAUNCH)   // another one
        assertTrue(UiSounds::class.java.getDeclaredField("engaging").apply { isAccessible = true }.getInt(sounds) != 0)
        sounds.stop(Cue.ENGAGE)
        assertEquals(0, UiSounds::class.java.getDeclaredField("engaging").apply { isAccessible = true }.getInt(sounds))
        sounds.release()          // in the middle of its fade
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(1, pool.getResourcePlaybacks(engage).size)
    }

    @Test fun howLoud() {
        val sounds = UiSounds(app)
        sounds.set(SoundSet.WOOD)
        val pool = sounds.pool()
        pool.notifyResourceLoaded(R.raw.allulator_sound_wood_select, true)
        fun loud(percent: Int): Float {
            pool.clearPlayed()
            sounds.loud(percent)
            sounds.play(Cue.SELECT)
            return pool.getResourcePlaybacks(R.raw.allulator_sound_wood_select).single().leftVolume
        }
        assertEquals(0f, loud(0), 0f)
        assertEquals(0.875f, loud(80), 0.01f)
        assertEquals(1f, loud(100), 0f)
        sounds.release()
    }
}
