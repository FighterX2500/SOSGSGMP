package sosgsgmp.net;

/**
 * Who a Steam lobby's member change is about (Steam's {@code LobbyChatUpdate_t}, which steamworks4j 1.9.0 passes as
 * the lobby, the user changed and the user making the change). For a member that dropped off Steam ("Disconnected")
 * Steam has named this PC itself as the user changed, with the member gone as the one making the change: a host's
 * Steam log of a session where its joining PC's game died said its own ID disconnected. The member is therefore the
 * one of the two that isn't this PC; a change that names this PC only is about this PC, which the lobby's own
 * callbacks ({@code lobbyLost}, {@code lobbyEntered}) report, and is no member's. Plain Java.
 */
public final class LobbyMember {

    /** No member: the change is this PC's own. */
    public static final long NONE = 0;

    private LobbyMember() {
    }

    /** The member a change of {@code changed} made by {@code makingChange} is about, or {@link #NONE}; {@code self}: this PC. */
    public static long of(long self, long changed, long makingChange) {
        if (changed != NONE && changed != self)
            return changed;
        if (makingChange != NONE && makingChange != self)
            return makingChange;
        return NONE;
    }
}
