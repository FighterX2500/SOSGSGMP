package sosgsgmp.session;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import sosgsgmp.session.DebugSweep.Panel;

/** The autopilot's single-entry debug panel commands, as the command file's words (plan debug-panel-sync.md). */
class DebugCommandTest {

    private static DebugCommand parse(String line) {
        return DebugCommand.parse(line.trim().split("\\s+"));
    }

    @Test
    void aPressTakesThePanelAndTheRestOfTheLineAsTheKey() {
        DebugCommand c = parse("debugpress general Add Credits");
        assertEquals(new DebugCommand(Panel.GENERAL, "add credits", null), c);
        assertFalse(c.place());
        assertNull(c.area());
        assertEquals(new DebugCommand(Panel.CITY, "event: race war", null), parse("debugpress city Event:  race war"));
        assertEquals(new DebugCommand(Panel.WORLD, "total war", null), parse("debugpress World Total War"),
                "the panel's word in any case, as the key");
    }

    @Test
    void aPlaceTakesItsAreaBeforeTheKey() {
        DebugCommand c = parse("debugplace world 120 64 3 2 paint: water");
        assertTrue(c.place());
        assertEquals(Panel.WORLD, c.panel());
        assertEquals("paint: water", c.key());
        assertArrayEquals(new int[] {120, 64, 3, 2}, c.area());
        assertEquals(64, c.area()[1]);
    }

    @Test
    void theAreaCantBeChangedFromOutside() {
        DebugCommand c = parse("debugplace city 1 2 3 4 x");
        c.area()[0] = 99;
        assertEquals(1, c.area()[0]);
    }

    @Test
    void badCommandsFailWithTheirUsage() {
        assertUsage("debugpress general", "debugpress general|world|city");
        assertUsage("debugpress market add credits", "no panel 'market'");
        assertUsage("debugplace general 1 2 3 4 x", "no placer panel 'general'");
        assertUsage("debugplace city 1 2 3 x", "debugplace world|city");
        assertUsage("debugplace city 1 two 3 4 x", "'two' is not a tile number");
        assertUsage("debugplace city 1 2 0 4 x", "an area of 0 by 4 tiles");
        assertUsage("debugsweep city x", "not debugpress or debugplace");
    }

    private static void assertUsage(String line, String part) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> parse(line));
        assertTrue(e.getMessage().contains(part), e.getMessage());
    }
}
