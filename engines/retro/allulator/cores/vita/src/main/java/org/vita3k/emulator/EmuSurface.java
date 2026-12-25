package org.vita3k.emulator;

import android.content.Context;
import android.view.SurfaceHolder;

import org.libsdl.app.SDLSurface;

/** The picture. The core has to know from it when there is something to draw on (upstream's class without its touch buttons). */
public class EmuSurface extends SDLSurface {
    public EmuSurface(Context context) { super(context); }

    @Override public void surfaceCreated(SurfaceHolder holder) { setSurfaceStatus(true); super.surfaceCreated(holder); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { setSurfaceStatus(false); super.surfaceDestroyed(holder); }

    public native void setSurfaceStatus(boolean surfacePresent);
}
