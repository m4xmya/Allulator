package com.winlator.cmod.core;

/**
 * Serializes prefix mutations with Wine startup. Leases last only for the operation/session.
 * Allulator: the game runs in a process of its own, so what one of the two processes does is also a lock for the other (GameProcess).
 */
public final class ContainerSessionGate {
    private static final java.util.Set<Integer> sessions = new java.util.HashSet<>();
    private static final java.util.Set<Integer> edits = new java.util.HashSet<>();
    private static boolean maintenance;
    private static int transfers;
    private ContainerSessionGate() {}
    public static synchronized boolean start(int id) {
        if (maintenance || edits.contains(id) || sessions.contains(id)) return false;
        if (!GameProcess.hold(1000)) return false;
        sessions.add(id); return true;
    }
    /** The lock stays until the game's process ends: it still has saves to copy. */
    public static synchronized void stop(int id) { sessions.remove(id); }
    public static synchronized boolean edit(int id) {
        if (maintenance || sessions.contains(id) || edits.contains(id) || !GameProcess.hold(0)) return false;
        edits.add(id); return true;
    }
    public static synchronized void edited(int id) { if (edits.remove(id)) GameProcess.release(); }
    public static synchronized boolean hasActiveSessions() { return !sessions.isEmpty() || GameProcess.heldElsewhere(); }
    public static synchronized boolean anyBusy() { return maintenance || !sessions.isEmpty() || !edits.isEmpty() || GameProcess.heldElsewhere(); }
    public static synchronized boolean maintain() {
        if (anyBusy() || transfers > 0 || !GameProcess.hold(0)) return false;
        maintenance = true; return true;
    }
    public static synchronized boolean transfer() {
        if (maintenance) return false;
        transfers++; return true;
    }
    public static synchronized void transferred() { if (transfers > 0) transfers--; }
    public static synchronized void maintained() { if (maintenance) GameProcess.release(); maintenance = false; }
}
