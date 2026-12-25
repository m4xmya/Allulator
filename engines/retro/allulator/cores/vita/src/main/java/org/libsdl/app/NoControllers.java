package org.libsdl.app;

/** Allulator reads the controllers itself, the same for every console, so SDL must not find them a second time. */
public final class NoControllers extends SDLJoystickHandler {
    private NoControllers() { }

    /** Before SDL's window is made. */
    public static void use() { SDLControllerManager.mJoystickHandler = new NoControllers(); }

    @Override public void pollInputDevices() { }
}
