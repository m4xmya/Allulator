package dev.nxnative.android;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Invisible: a game of several programs asked for its next one (ProgramSwitch; Super Mario 3D All-Stars starts each of its games so). Waits for the game's process to end,
 * then starts the game's screen with that program. nx's own MainActivity did this.
 */
public final class NxRelaunch extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) finish(); else serve(getIntent());   // a screen that Android made again has started its program already
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        serve(i);
    }

    private void serve(Intent asked) { if (!ProgramSwitch.take(this, asked, this::finish)) finish(); }
}
