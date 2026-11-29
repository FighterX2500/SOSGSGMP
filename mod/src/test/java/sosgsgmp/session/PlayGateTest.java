package sosgsgmp.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The game over the network stops calling the engine once this PC's session ended under it (a co-op Leave, say). */
class PlayGateTest {

    @Test
    void theFrameRunsBeforeTheStartAndWhileTheEngineRuns() {
        PlayGate g = new PlayGate();
        assertTrue(g.open());
        assertTrue(g.after(false, true), "loaded, not started");
        assertTrue(g.after(true, true), "playing");
        assertTrue(g.open());
    }

    @Test
    void anEngineThatEndsInPlayStopsTheFrameForGood() {
        PlayGate g = new PlayGate();
        g.after(true, true);
        assertFalse(g.after(true, false), "the player left: the engine ended");
        assertFalse(g.open());
        assertFalse(g.after(true, true), "for good, whatever comes after");
    }

    @Test
    void noEngineBeforePlayIsNoEnd() {
        assertTrue(new PlayGate().after(false, false), "a setup that hasn't started its engine");
    }
}
