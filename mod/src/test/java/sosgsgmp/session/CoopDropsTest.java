package sosgsgmp.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Spec §5 Co-op: which joining PC the host drops so the city plays on. */
class CoopDropsTest {

    @Test
    void aSilentPcIsDroppedOnceLost() {
        CoopDrops d = new CoopDrops();
        d.playing(1, 0);
        assertNull(d.check(1, 100, 90, Departures.LOST_MS - 1, 10));
        assertEquals(CoopDrops.Why.SILENT, d.check(1, 100, 90, Departures.LOST_MS, 20));
    }

    @Test
    void aPcThatStandsStillWhileTheHostRunsAheadIsDroppedAfterTheStuckTime() {
        CoopDrops d = new CoopDrops();
        d.playing(1, 0);
        assertNull(d.check(1, 1000, 990, 0, 1_000), "it moves, and stands still from here");
        long behind = 990 + CoopDrops.BEHIND_STEPS;
        assertNull(d.check(1, behind, 990, 0, 2_000));
        assertNull(d.check(1, behind + 10, 990, 0, 1_000 + CoopDrops.STUCK_MS - 1));
        assertEquals(CoopDrops.Why.STUCK, d.check(1, behind + 10, 990, 0, 1_000 + CoopDrops.STUCK_MS));
    }

    @Test
    void aHoldOrAPauseStopsEveryPcAndDropsNobody() {
        CoopDrops d = new CoopDrops();
        d.playing(1, 0);
        assertNull(d.check(1, 1000, 990, 0, 1_000));
        // held for ten minutes: the host stands as near as ever
        assertNull(d.check(1, 1000, 990, 0, 600_000));
        // the hold ends: the host runs ahead while the PC still loads; its time counts from the hold's last check
        assertNull(d.check(1, 990 + CoopDrops.BEHIND_STEPS, 990, 0, 600_001));
        assertNull(d.check(1, 990 + CoopDrops.BEHIND_STEPS, 990, 0, 600_000 + CoopDrops.STUCK_MS - 1));
        assertEquals(CoopDrops.Why.STUCK, d.check(1, 990 + CoopDrops.BEHIND_STEPS, 990, 0, 600_000 + CoopDrops.STUCK_MS));
    }

    @Test
    void aSlowPcThatMovesIsNeverStuck() {
        CoopDrops d = new CoopDrops();
        d.playing(1, 0);
        for (int i = 0; i < 100; i++)
            assertNull(d.check(1, 5000 + 10 * i, 100 + i, 0, i * CoopDrops.STUCK_MS));
    }

    @Test
    void aNewcomerHasLongerForItsFirstHash() {
        CoopDrops d = new CoopDrops();
        d.playing(3, 1_000);
        assertNull(d.check(3, 760, -1, 0, 1_000 + CoopDrops.FIRST_HASH_MS - 1));
        assertEquals(CoopDrops.Why.STUCK, d.check(3, 760, -1, 0, 1_000 + CoopDrops.FIRST_HASH_MS));
    }

    @Test
    void aPcIsDroppedAtItsThirdDesyncAndAGonePcIsForgotten() {
        CoopDrops d = new CoopDrops();
        d.playing(2, 0);
        for (int i = 1; i < CoopDrops.DESYNCS; i++)
            assertFalse(d.desynced(2));
        assertTrue(d.desynced(2));
        d.gone(2);
        assertFalse(d.desynced(2));
        assertNull(d.check(2, 9000, -1, Departures.LOST_MS, 9_999_999), "a PC not playing is never dropped");
    }
}
