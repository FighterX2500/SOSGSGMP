package sosgsgmp.session;

/**
 * Whether the game over the network still runs its frame on this PC. The game keeps every after-update action until it
 * leaves the game for the menu, so the per-frame work must stop by itself once this PC's engine session has ended under
 * it (a co-op player's Leave, a save that ended the session, Return to the last save, a close): nothing may call the
 * engine after that. Before the game starts the engine runs at step 0 already, so only an end after play counts. Plain Java.
 */
public final class PlayGate {

    private boolean over;

    /**
     * After a frame: {@code playing}, the session plays; {@code engineActive}, this PC's engine session still runs.
     * Returns whether the next frame runs; once false, false for good.
     */
    public boolean after(boolean playing, boolean engineActive) {
        if (playing && !engineActive)
            over = true;
        return !over;
    }

    /** Whether the frame runs. */
    public boolean open() {
        return !over;
    }
}
