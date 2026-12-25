package com.allulator.retro

import android.view.Surface

/** The native side of a running game (host/host.cpp). One game for each process. */
internal object ConsoleHost {
    /** What the game says, on its own thread. Texts are UTF-8 bytes, as a core may say anything. */
    interface Listener {
        fun ready()
        fun failed(why: ByteArray)
        fun ended()
        fun message(text: ByteArray)
        /** @param heavy 0..65535, @param light the same */
        fun rumble(port: Int, heavy: Int, light: Int)
        /** Where the picture is in the window, in its pixels. */
        fun picture(x: Float, y: Float, w: Float, h: Float)
        /** The game begins to listen to the microphone. */
        fun microphone()
    }

    init { System.loadLibrary("alretro") }

    /**
     * @param paths core, game, system folder, save folder, the file for the core's own save memory, driver folder, driver file, the app's library folder, the log
     * @param options "key, value, key, value"
     * @param devices the kind of controller in each port, -1 for the core's own choice
     */
    @JvmStatic external fun nativeStart(listener: Listener, paths: Array<String>, options: Array<String>, devices: IntArray, surface: Surface?)
    @JvmStatic external fun nativeSurface(surface: Surface?)
    @JvmStatic external fun nativePause(on: Boolean)
    @JvmStatic external fun nativeSpeed(speed: Float)
    @JvmStatic external fun nativeReset()
    /** The cheat codes that count from now on, in the place of the ones before. */
    @JvmStatic external fun nativeCheats(codes: Array<String>)
    @JvmStatic external fun nativeQuit()
    @JvmStatic external fun nativePad(port: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int, l2: Int, r2: Int)
    /** A finger on the picture. @param x -32767 at its left, 32767 at its right, @param y the same from its top */
    @JvmStatic external fun nativeTouch(finger: Int, x: Int, y: Int, down: Boolean)
    /** How the screen is turned, in quarters, for the games that feel how the phone is held. */
    @JvmStatic external fun nativeTurned(quarters: Int)
    @JvmStatic external fun nativeOptions(options: Array<String>)
    /** @param lines [Values.lines] */
    @JvmStatic external fun nativeLook(filter: Int, aspect: Float, whole: Boolean, x: Float, y: Float, lines: Int)
    @JvmStatic external fun nativeSound(volume: Float, latency: Int)
    /** @return why it did not work, or empty */
    @JvmStatic external fun nativeSaveState(path: String): String
    @JvmStatic external fun nativeLoadState(path: String): String
    /** Pictures shown in the upper half, turns run in the lower one, since the last call. */
    @JvmStatic external fun nativeCounts(): Long
    @JvmStatic external fun nativeRate(): Double
    @JvmStatic external fun nativeSoundGaps(): Int
    @JvmStatic external fun nativeGpu(): String
    /** "at|count", or empty */
    @JvmStatic external fun nativeDiscs(): String
    @JvmStatic external fun nativeDisc(index: Int): Boolean
    @JvmStatic external fun nativeDefaults(): String
}
