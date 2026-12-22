package dev.nxnative.android;

import android.content.Context;
import android.view.InputDevice;

import com.allulator.core.Pads;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * "Controller buttons": which button of a controller is A, B, X and Y in the game (Prefs.xboxButtons), for every game, for one, and in the menu of a running game. Android names the four by
 * their place, as an Xbox pad has them (BUTTON_A is the bottom one), and the host takes them by place or by letter (DM_PAD_LABELLED, input_map.c). By letter the pictures a game
 * draws name the right button as they are. The two choices nx had before have letters of the game's button font exchanged (DM_XBOX_LABELS, hle_fs.c), which happens as the game loads it.
 */
final class PadButtons {
    private PadButtons() {}

    /** The stored values. 0 to 2 are nx's own and do what they did; LETTERS is new */
    static final int PLACES = 0, PLACES_REDRAWN = 1, LETTERS_AB = 2, LETTERS = 3;
    /** As they are listed */
    static final int[] ORDER = {PLACES, LETTERS, PLACES_REDRAWN, LETTERS_AB};

    static final String TITLE = "Controller buttons";
    private static final String[] NAMES = {"Nintendo places", "Nintendo places, Xbox pictures", "Xbox letters for A and B only", "Xbox letters"};
    private static final String[] NOTES = {
        "The right button is A, whatever is printed on it",
        "The right button is A, and where Allulator can change the game's button pictures they show the letter an Xbox controller has there",
        "The buttons marked A and B are A and B. X and Y keep their Nintendo places, and where Allulator can change their pictures they show the Xbox letter",
        "The button marked A is A, B is B, X is X and Y is Y. For controllers that have A at the bottom",
    };
    static final String MAPPED = "Your own button map is in use. It goes before this choice.";
    static final String XBOX = "The connected controller has Xbox letters: its A is at the bottom.";
    static final String PICTURES_LATER = "The button pictures in the game change at its next start.";

    static String name(int v) { return NAMES[v]; }
    static String note(int v) { return NOTES[v]; }

    /** DM_PAD_LABELLED: 0 by place, 1 by letter, 2 A and B by letter */
    static int labelled(int v) { return v == LETTERS ? 1 : v == LETTERS_AB ? 2 : 0; }

    /** The letters the host exchanges in the game's button font (hle_fs.c labels_on): 1 A and B, 2 X and Y, 3 both */
    static int redrawn(int v) { return v == PLACES_REDRAWN ? 3 : v == LETTERS_AB ? 2 : 0; }

    /** For the host's start */
    static List<String> env(int v) {
        List<String> env = new ArrayList<>();
        if (redrawn(v) != 0) env.add("DM_XBOX_LABELS=1");
        if (labelled(v) != 0) env.add("DM_PAD_LABELLED=" + labelled(v));
        return env;
    }

    /** For the host's start: these, and the sticks' dead zone if one is chosen for every game */
    static List<String> env(Context c, String titleId) {
        List<String> env = env(Prefs.xboxButtons(c, titleId));
        zone = deadZone(c);
        if (!zone.isEmpty()) env.add(DEAD_ZONE + zone);
        return env;
    }

    static final String DEAD_ZONE = "DM_PAD_DEADZONE=";
    /** What the running game has: its process runs only this one */
    private static String zone = "";

    /** A line for the running host when another dead zone was chosen since, else null */
    static String zoneChange(Context c) {
        String now = deadZone(c);
        if (now.equals(zone)) return null;
        zone = now;
        return "env " + DEAD_ZONE + now + "\n";
    }

    /** From 0 to 0.5, or empty: the host's own */
    static String deadZone(Context c) {
        Integer percent = Pads.chosenDeadZone(c);
        return percent == null ? "" : String.valueOf(percent / 100f);
    }

    /** For the running host: lines of its control file. The map goes with it, so that clearing one acts at once too */
    static String live(int v, String map) { return "env DM_PAD_LABELLED=" + labelled(v) + "\nenv DM_PAD_MAP=" + map + "\n"; }

    /** No button map for this game any more, also not the one for all games */
    static void clearMap(Context c, String titleId) { Prefs.padMap(c, titleId, Prefs.padMap(c).isEmpty() ? null : ""); }

    // ---- Only for a hint ----

    private static final int MICROSOFT = 0x045e;
    private static final Pattern NAMED = Pattern.compile("x-?box|xinput|x-input", Pattern.CASE_INSENSITIVE);

    static boolean xbox(int vendor, String name) { return vendor == MICROSOFT || name != null && NAMED.matcher(name).find(); }

    static boolean xboxConnected() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && (d.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD && xbox(d.getVendorId(), d.getName())) return true;
        }
        return false;
    }
}
