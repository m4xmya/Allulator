package com.K1rAQu.Machlator

/**
 * The shaders that are still being made while the game is played already: on a first run, or when the player did not wait for them at the
 * start. Until they are done the game can stutter and the processor is warm, and nothing else on the screen says why.
 */
internal class ShaderWork {
    private var busy = 0
    private var quiet = 0
    private var told = false

    /** [stats]: MachlatorJni.nativeGetPipelineStats, about once a second. @return how many are left, null when there is nothing to say */
    fun look(stats: LongArray): Int? {
        val left = left(stats)
        if (left >= MANY) busy++ else if (left == 0) quiet++
        if (left > 0) quiet = 0
        if (left == 0 && quiet >= QUIET) busy = 0
        return left.takeIf { busy >= LASTING && it > 0 }
    }

    /** Once in a run: with the numbers over the game off, this is the only word about it. */
    fun tell(): Boolean = busy >= LASTING && !told && run { told = true; true }

    companion object {
        /** A few are made all the time and disturb nobody. */
        const val MANY = 8
        const val LASTING = 2
        private const val QUIET = 3

        /** In the making (drawing, computing) and waiting (asked for by the game, the rest: with what the start left over). */
        fun left(stats: LongArray): Int = (stats[0] + stats[1] + stats[2] + stats[3]).coerceIn(0, 99_999).toInt()
    }
}
