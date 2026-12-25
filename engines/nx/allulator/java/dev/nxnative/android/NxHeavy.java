package dev.nxnative.android;

import android.app.ActivityManager;
import android.content.Context;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a big game starts with until the player chooses something else. A game made for the Switch 2 is drawn for a console with a fan: Elden Ring at 1080p held the chips of a
 * phone at 104 degrees, and the phone then took the clock of its processor from 3.6 to 1.1 GHz. At 720p, made larger by SGSR 1 (GameUpscaler.MODE_DEFAULT), it stays at 50 to
 * 59. Every value here is a default of an ordinary row in the game's settings, so each can be raised there
 */
final class NxHeavy {
    private NxHeavy() {}

    static final String WINDOW = "1280x720";
    static final int FPS = 30;
    private static final String OCARINA = "0400486024DEC000", KART = "0400C3F00006E000", WEAVE = "04007EF01F8AE000", HOGWARTS = "04009570209F8000", PERSONA = "040091C0232EE000";

    /** Switch 2 games drawn flat, which cost a phone little: Hollow Knight: Silksong, Back to the Dawn, Mewgenics, Hades II */
    private static final Set<String> LIGHT = set("040013C00E930000", "040055202608A000", "04009B802881A000", "0400A00019DE0000");
    /**
     * Games whose profile asks for 60 frames although they were made for 30, or for 40 at most. The other games keep the rate they were made for: one that counts frames, or a
     * race made for 60, does not run right at half of it
     */
    private static final Set<String> RAISED = set(EldenResolution.TITLE_ID, HOGWARTS, PERSONA);
    /** Games that ran a phone out of memory: with 11 GB and 2 to 7 frames a second (Ocarina of Time), or until Android ended them (docs/reference/memory.md, Fire Emblem's profile) */
    private static final Set<String> MEMORY = set(OCARINA, KART, WEAVE);

    private static Set<String> set(String... ids) { return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(ids))); }

    /** A game made for the Switch 2 (its title IDs begin with 04) that is not one of the flat ones */
    static boolean is(String id) { return id != null && id.startsWith("04") && !LIGHT.contains(id); }

    /** The picture size it starts with, null when the profile decides: a light game, one with presets of its own, or one that offers no such size */
    static String window(String id, Profile p, String[] sizes) {
        if (!is(id) || p == null || !p.hasResolution() || !p.presets.isEmpty() || p.renderCfg() || p.sceneWindows() != null) return null;
        List<String> offered = Arrays.asList(p.windowChoices(sizes));
        return offered.contains(WINDOW) ? WINDOW : null;
    }

    /** The frame limit it starts with, 0 for the profile's own */
    static int fps(String id) { return RAISED.contains(id) ? FPS : 0; }

    /** RAM saver as the game starts with it: 2 for the games that ran out of memory, 1 for the other big ones on a phone with 12 GB or less, else 0 */
    static int memory(Context c, String id) { return MEMORY.contains(id) ? 2 : is(id) && small(c) ? 1 : 0; }

    private static boolean small(Context c) {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        return m.totalMem > 0 && m.totalMem <= 12L << 30;
    }

    /** The host's lines for RAM saver at a level. [chosen]: the player asked for it, and gets all of it */
    static List<String> memoryEnv(int level, boolean chosen, long free) {
        if (level <= 0) return Collections.emptyList();
        // Texture pools go to a file in the cache folder only where that much room is left: by itself this must not fill the phone
        String kinds = chosen || free >= 8L << 30 ? "shader,texture" : "shader";
        String[] env = {"DM_MEM_FILEBACK=1", "DM_MEM_FILEBACK_KINDS=" + kinds, "DM_VK_RAM_SAVER=" + level, "DM_VK_TEX_SOFT_LEVELS=1"};
        // The last one: Strong leaves two sizes of a texture out, which shows up close. By itself only the finest goes, which a 720p picture hardly uses
        return Arrays.asList(env).subList(0, chosen || level < 2 ? 3 : 4);
    }
}
