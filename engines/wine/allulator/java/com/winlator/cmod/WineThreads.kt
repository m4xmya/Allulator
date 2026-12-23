package com.winlator.cmod

import android.annotation.SuppressLint
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.ProcessHelper
import java.io.File
import kotlin.math.abs

/**
 * Keeps a game off the phone's fastest cores for as long as it holds its frame limit without them. At their highest speed those take
 * several times the power of the others for the same work, and that is most of the heat of a game that is limited to 30 or 60 frames
 * anyway. When the game falls behind, it gets every core back at once, and it takes longer until the next try.
 *
 * Windows' own services never need the fast cores.
 */
internal class WineThreads(private val phone: Phone) {
    /** @param cores their numbers as bits. Speeds in kHz: the highest there is, the highest that the phone allows now, the one now */
    data class Cluster(val cores: Int, val top: Long, val allowed: Long, val now: Long)

    /** What is asked of the phone, so that a test can answer. */
    interface Phone {
        fun clusters(): List<Cluster>
        /** Processor time of each thread so far, in hundredths of a second. */
        fun times(process: Int): Map<Int, Long>
        fun mask(thread: Int): Int
        fun mask(thread: Int, cores: Int)
        fun nanos(): Long
    }

    var calm = false
        private set
    private var good = 0
    private var same = 0
    private var nearest = 0
    /** The limit that is kept: the engine's, or the game's own. */
    private var held = 0
    private var bad = 0
    private var tries = 0
    private var notBefore = 0L
    private var lastNanos = 0L
    private var lastFrames = 0L
    private var last = emptyMap<Int, Long>()

    /**
     * Every two seconds.
     * @param all the cores the person gave the game
     * @param limit frames per second, 0 for none
     * @param frames that were shown so far
     * @param hold null: as described above. Otherwise what to do in any case
     */
    fun look(game: List<Int>, windows: List<Int>, all: Int, limit: Int, frames: Long, hold: Boolean? = null) {
        val clusters = phone.clusters()
        val fast = clusters.maxByOrNull { it.top } ?: return
        val others = clusters.filter { it !== fast }
        val slow = all and others.fold(0) { m, c -> m or c.cores }
        if (Integer.bitCount(slow) < FEWEST || slow == all) return
        for (p in windows) for (t in phone.times(p).keys) put(t, slow, all)

        val now = phone.nanos()
        val times = HashMap<Int, Long>().apply { for (p in game) putAll(phone.times(p)) }
        val seconds = (now - lastNanos) / 1e9f
        val fps = if (lastNanos == 0L || seconds <= 0f) 0f else (frames - lastFrames) / seconds
        val busiest = if (last.isEmpty() || seconds <= 0f) 1f else times.entries.maxOfOrNull { (t, v) -> last[t]?.let { v - it } ?: 0L }.let { (it ?: 0L) / 100f / seconds }
        lastNanos = now
        lastFrames = frames
        last = times
        if (times.isEmpty()) { calm = false; good = 0; return }

        val next = hold ?: decide(fps, limit, busiest, fast, others.maxBy { it.top }, now)
        if (next != calm) {
            calm = next
            good = 0
            bad = 0
        }
        for (t in times.keys) if (calm) put(t, slow, all) else put(t, all, slow)
    }

    /** A game with a limit in its own settings shows the same number of frames all the time. */
    private fun steady(fps: Float): Int {
        val near = USUAL.firstOrNull { abs(fps - it) <= it * 0.03f } ?: 0
        same = if (near != 0 && near == nearest) same + 1 else 0
        nearest = near
        return if (same >= 5) near else 0
    }

    private fun decide(fps: Float, given: Int, busiest: Float, fast: Cluster, mid: Cluster, now: Long): Boolean {
        val found = steady(fps)
        if (given > 0) held = given else if (!calm) held = found
        val limit = held
        if (limit !in 1..MOST) return false
        if (calm) {
            bad = if (fps < limit * 0.93f || mid.allowed < mid.top / 2) bad + 1 else 0
            if (bad < 2) return true
            tries++
            notBefore = now + FIRST_WAIT * (1L shl (tries - 1).coerceAtMost(4))
            return false
        }
        // the work of its busiest thread, done at the speed of the other cores: does it still fit into the time?
        val there = busiest * fast.now.coerceAtLeast(mid.allowed) / mid.allowed.coerceAtLeast(1)
        good = if (fps >= limit * 0.95f && mid.allowed >= mid.top / 2 && there < 0.85f) good + 1 else 0
        return good >= 3 && now >= notBefore
    }

    /** Only what is where we put it before, or where it was at first: a game may choose cores for a thread itself. */
    private fun put(thread: Int, cores: Int, from: Int) { if (phone.mask(thread) == from) phone.mask(thread, cores) }

    companion object {
        private const val FEWEST = 4
        private val USUAL = intArrayOf(30, 40, 45, 50, 60)
        /** Above this many frames there is no time to spare. */
        private const val MOST = 60
        private const val FIRST_WAIT = 30_000_000_000L

        /**
         * The game's setting: "0" for "only when needed", nothing or "1" for always. Not on by itself: in Stray at 30 frames, on a OnePlus 15 on
         * 23 December 2026, neither the heat nor the frames were different with it. That game leaves the fastest cores alone anyway.
         */
        const val ALWAYS = "allulatorFastCores"

        fun wanted(game: Shortcut) = game.getExtra(ALWAYS) == "0"

        /** For measuring on a phone, without a new build: `adb shell setprop debug.allulator.threads on` or `off`. */
        fun held(): Boolean? = when (property("debug.allulator.threads")) { "on" -> true; "off" -> false; else -> null }

        @SuppressLint("PrivateApi") private fun property(name: String): String = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as String
        }.getOrDefault("")

        val real = object : Phone {
            private val policies = File("/sys/devices/system/cpu/cpufreq").listFiles { f -> f.name.startsWith("policy") }.orEmpty().toList()

            override fun clusters() = policies.mapNotNull { dir ->
                runCatching {
                    fun number(name: String) = File(dir, name).readText().trim().toLong()
                    val cores = File(dir, "related_cpus").readText().trim().split(' ').fold(0) { m, c -> m or (1 shl c.toInt()) }
                    Cluster(cores, number("cpuinfo_max_freq"), number("scaling_max_freq"), number("scaling_cur_freq"))
                }.getOrNull()
            }

            override fun times(process: Int): Map<Int, Long> = HashMap<Int, Long>().apply {
                for (t in File("/proc/$process/task").list().orEmpty()) runCatching { put(t.toInt(), used(File("/proc/$process/task/$t/stat").readText())) }
            }

            override fun mask(thread: Int) = ProcessHelper.threadCores(thread)
            override fun mask(thread: Int, cores: Int) { ProcessHelper.threadCores(thread, cores) }
            override fun nanos() = System.nanoTime()
        }

        /** Its own and the system's time for it, from a thread's line in /proc. The name may have spaces and brackets. */
        fun used(stat: String): Long = stat.substringAfterLast(") ").split(' ').let { it[11].toLong() + it[12].toLong() }
    }
}
