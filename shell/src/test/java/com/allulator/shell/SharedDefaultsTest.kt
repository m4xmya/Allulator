package com.allulator.shell

import android.content.Context
import android.content.SharedPreferences
import com.allulator.core.SharedDefaults
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SharedDefaultsTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    /** The first setting after an installation: the file is looked at a few times, the setting is made, and looked at again. @return how often it was forgotten */
    private fun forgotten(open: (String) -> SharedPreferences) = (1..400).count { n ->
        repeat(6) { open("fresh$n") }
        open("fresh$n").edit().putInt("a", n).commit()
        Thread.sleep(1)
        open("fresh$n").getInt("a", 0) != n
    }

    /** With Android's own way (getSharedPreferences and MODE_MULTI_PROCESS) it was 64 times of 400 */
    @Test fun theFirstSettingOfAFreshInstallationStays() = assertEquals(0, forgotten { SharedDefaults.open(ctx, it) })
}
