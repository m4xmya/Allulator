package com.allulator.vita;

/** What Allulator asks of the PS Vita core beside upstream's own {@code NativeLib} (native/allulator.cpp). One core for each process. */
public final class VitaCore {
    /** What a game does to the motors of a controller. */
    public interface Rumble {
        /** @param heavy 0 to 65535, @param light the same; both until the next call */
        void rumble(int port, int heavy, int light);
    }

    /** Called on the game's own thread. */
    public static volatile Rumble listener;

    private VitaCore() { }

    /** For a process without a window. */
    public static void load() { System.loadLibrary("vitacore"); bind(); }

    public static native void bind();
    /** The first player's controller. On the game's thread, once SDL is there. */
    public static native void plugIn();
    /** @param buttons one bit for each, @param lx the sticks from -32767 to 32767, @param l2 the triggers from 0 to 32767 */
    public static native void pad(int port, int buttons, int lx, int ly, int rx, int ry, int l2, int r2);
    /** Whether a finger on the picture is one on the back of the console. */
    public static native void back(boolean on);
    public static native int fps();
    /** Upstream's {@code isAppRunning} already says yes while it is still loading. */
    public static native boolean running();
    /** The name of the GPU, or empty while no game runs. */
    public static native String gpu();
    /** Whether the game's file of cheats counts. A running game gets the ones that are in it now. */
    public static native void cheats(boolean on);
    /** @return how many parts of it were installed: the game, an update, extra content */
    public static native int installFolder(String path);

    /** Called by the core. */
    static void rumble(int port, int heavy, int light) {
        final Rumble to = listener;
        if (to != null) to.rumble(port, heavy, light);
    }
}
