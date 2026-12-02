package sosgsgmp.session;

import java.util.HashMap;
import java.util.Map;

/**
 * Host, co-op (spec §5 Co-op): which joining PC is dropped so the shared city plays on. A PC whose connection goes
 * silent is dropped once silent for {@link Departures#LOST_MS}, as long as a lost player holds every PC in own-city mode;
 * a PC whose connection stays alive but whose game makes no progress while the host is ahead of it (a frozen game, a
 * load that never ends) once it has stood still so for {@link #STUCK_MS}, or {@link #FIRST_HASH_MS} for one that has
 * just joined and hashed nothing yet; and a PC that desynced {@link #DESYNCS} times in the session. A dropped player
 * can join the running game again. Plain Java; the host's session feeds it the engine's figures.
 */
public final class CoopDrops {

    /** A PC standing still this long while the host is {@link #BEHIND_STEPS} past it is dropped. */
    public static final long STUCK_MS = 30_000;
    /** A PC that just joined has this long to load the host's game and make its first hash. */
    public static final long FIRST_HASH_MS = 120_000;
    /**
     * Steps the host must be past a PC before that PC counts as holding it back: more than a paused or held game's PCs
     * are apart (a hash interval or two), well under the host's pace lead (SOSGSGMP EnginePlay, 1000 steps).
     */
    public static final long BEHIND_STEPS = 300;
    /** The desyncs after which a PC is dropped instead of resynced once more. */
    public static final int DESYNCS = 3;

    /** Why a PC is dropped. */
    public enum Why {
        SILENT, STUCK, DESYNCS
    }

    /** A PC's progress as last seen: its last step, and since when, in the host's ms. */
    private static final class Seen {
        long step;
        long sinceMs;
        int desyncs;

        Seen(long step, long sinceMs) {
            this.step = step;
            this.sinceMs = sinceMs;
        }
    }

    private final Map<Integer, Seen> pcs = new HashMap<>();

    /** PC {@code pc} plays from {@code nowMs} on: one there at the start, or one that joined. */
    public void playing(int pc, long nowMs) {
        pcs.put(pc, new Seen(-1, nowMs));
    }

    /** PC {@code pc} left or was dropped. */
    public void gone(int pc) {
        pcs.remove(pc);
    }

    /**
     * Whether PC {@code pc} is to be dropped now, and why: the host at {@code hostStep}, the PC's hashes at
     * {@code peerStep} (-1 before its first), its connection silent for {@code silentMs}; null when it stays.
     */
    public Why check(int pc, long hostStep, long peerStep, long silentMs, long nowMs) {
        Seen s = pcs.get(pc);
        if (s == null)
            return null;
        if (silentMs >= Departures.LOST_MS)
            return Why.SILENT;
        // the time counts only while it stands still and the host is ahead: a hold or a pause stops every PC alike
        boolean behind = peerStep < 0 || hostStep - peerStep >= BEHIND_STEPS;
        if (peerStep != s.step || !behind) {
            s.step = peerStep;
            s.sinceMs = nowMs;
            return null;
        }
        return nowMs - s.sinceMs >= (peerStep < 0 ? FIRST_HASH_MS : STUCK_MS) ? Why.STUCK : null;
    }

    /** PC {@code pc} desynced again: whether that makes {@link #DESYNCS}, so it is dropped rather than resynced. */
    public boolean desynced(int pc) {
        Seen s = pcs.get(pc);
        return s != null && ++s.desyncs >= DESYNCS;
    }
}
