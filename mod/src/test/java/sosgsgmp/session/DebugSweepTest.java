package sosgsgmp.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import sosdet.DevEntry;
import sosgsgmp.session.DebugSweep.Kind;
import sosgsgmp.session.DebugSweep.Plan;
import sosgsgmp.session.DebugSweep.Press;

/** The order of the autopilot's debug panel sweep and its tally (plan debug-panel-sync.md, stage 6). */
class DebugSweepTest {

    private static final DevEntry CRASH = entry(DevEntry.GENERAL, "crash", DevEntry.ACTION, DevEntry.OFF);
    private static final DevEntry CREDITS = entry(DevEntry.GENERAL, "add credits", DevEntry.ACTION, DevEntry.CITY);
    private static final DevEntry STATS = entry(DevEntry.GENERAL, "show stats", DevEntry.TOGGLE, DevEntry.LOCAL);
    private static final DevEntry WAR = entry(DevEntry.GENERAL, "total war", DevEntry.ACTION, DevEntry.WORLD);
    private static final DevEntry RAIDERS = entry(DevEntry.WORLD_PANEL, "raider spawn", DevEntry.ACTION, DevEntry.WORLD);
    private static final DevEntry PAINT = entry(DevEntry.WORLD_PANEL, "paint: water", DevEntry.PLACER, DevEntry.ARMS_TOOL);
    private static final DevEntry BATTLE = entry(DevEntry.WORLD_PANEL, "battle create", DevEntry.PLACER, DevEntry.OFF);
    private static final DevEntry COMP = entry(DevEntry.CITY_PANEL, DebugSweep.COMP_DEBUG, DevEntry.ACTION, DevEntry.CITY);
    private static final DevEntry INVADE = entry(DevEntry.CITY_PANEL, "invade small", DevEntry.ACTION, DevEntry.CITY);
    private static final DevEntry ROOMJOBS = entry(DevEntry.CITY_PANEL, "show roomjobs", DevEntry.ACTION, DevEntry.LOCAL);
    private static final DevEntry HUMANS = entry(DevEntry.CITY_PANEL, "humanoid: citizen", DevEntry.PLACER, DevEntry.ARMS_TOOL);

    /** Every panel's entries as the engine lists them: panel by panel would do, but any order of panels must. */
    private static final List<DevEntry> ALL = List.of(COMP, INVADE, ROOMJOBS, HUMANS, RAIDERS, PAINT, BATTLE, CRASH,
            CREDITS, STATS, WAR);

    private static DevEntry entry(int panel, String key, int kind, int cls) {
        return new DevEntry(panel, key, kind, cls);
    }

    private static List<String> order(Plan plan) {
        return plan.presses().stream().map(p -> p.kind() + " " + p.entry().key()).toList();
    }

    @Test
    void panelsInTurnThenPlacersThenCheckboxesBackThenCompDebugOnAndOff() {
        Plan plan = DebugSweep.plan(ALL, true);
        assertEquals(List.of("PRESS add credits", "PRESS show stats", "PRESS total war", "PRESS raider spawn",
                "PRESS invade small", "PRESS show roomjobs", "PLACE paint: water", "PLACE humanoid: citizen",
                "AGAIN show stats", "PRESS comp debug", "AGAIN comp debug"), order(plan));
    }

    @Test
    void entriesOffInMultiplayerAreNeverPressed() {
        Plan plan = DebugSweep.plan(ALL, true);
        assertEquals(2, plan.off());
        assertTrue(plan.presses().stream().noneMatch(p -> p.entry().cls() == DevEntry.OFF));
    }

    @Test
    void compDebugIsTurnedOffAgainAfterItsSteps() {
        List<Press> presses = DebugSweep.plan(ALL, true).presses();
        Press last = presses.get(presses.size() - 1);
        assertEquals(new Press(COMP, Kind.AGAIN, DebugSweep.COMP_DEBUG_STEPS), last);
        for (Press p : presses.subList(0, presses.size() - 1))
            assertEquals(0, p.waitSteps(), p.toString());
    }

    @Test
    void withoutItsOwnCityAPcPressesNoCityEntry() {
        Plan plan = DebugSweep.plan(ALL, false);
        assertEquals(List.of("PRESS show stats", "PRESS total war", "PRESS raider spawn", "PLACE paint: water",
                "AGAIN show stats"), order(plan));
        assertEquals(5, plan.notOwnCity(), "add credits and the city panel's four");
    }

    @Test
    void theTallyCountsEachResultAndNamesTheRefusedAndUnknown() {
        DebugSweep tally = new DebugSweep();
        Plan plan = DebugSweep.plan(ALL, true);
        List<Press> p = plan.presses();
        tally.count(p.get(0), DevEntry.SENT);
        tally.count(p.get(1), DevEntry.RAN);
        tally.count(p.get(2), DevEntry.REFUSED);
        tally.count(p.get(4), DevEntry.UNKNOWN);
        tally.count(p.get(6), DebugSweep.PENDING);
        assertEquals(1, tally.count(DevEntry.SENT));
        assertEquals(1, tally.count(DebugSweep.PENDING));
        assertEquals(List.of("refused general/total war", "unknown city/invade small"), tally.problems());
        assertEquals("\"sent\":1,\"ran\":1,\"refused\":1,\"unknown\":1,\"pending\":1,\"off\":2,\"notOwnCity\":0,"
                + "\"problems\":\"refused general/total war; unknown city/invade small\"", tally.fields(plan));
        assertThrows(IllegalArgumentException.class, () -> tally.count(p.get(0), 7));
    }

    @Test
    void aKeyWithQuotesStaysOneJsonString() {
        assertEquals("say \\\"hi\\\" \\\\o/", DebugSweep.json("say \"hi\" \\o/"));
    }
}
