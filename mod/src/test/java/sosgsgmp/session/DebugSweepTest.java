package sosgsgmp.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import sosgsgmp.session.DebugSweep.Button;
import sosgsgmp.session.DebugSweep.Cls;
import sosgsgmp.session.DebugSweep.Entry;
import sosgsgmp.session.DebugSweep.Kind;
import sosgsgmp.session.DebugSweep.Plan;
import sosgsgmp.session.DebugSweep.Panel;
import sosgsgmp.session.DebugSweep.Press;
import sosgsgmp.session.DebugSweep.Result;

/** The order of the autopilot's debug panel sweep and its tally (plan debug-panel-sync.md, stage 6). */
class DebugSweepTest {

    private static final Entry CRASH = entry(Panel.GENERAL, "crash", Button.ACTION, Cls.OFF);
    private static final Entry CREDITS = entry(Panel.GENERAL, "add credits", Button.ACTION, Cls.CITY);
    private static final Entry STATS = entry(Panel.GENERAL, "show stats", Button.TOGGLE, Cls.LOCAL);
    private static final Entry WAR = entry(Panel.GENERAL, "total war", Button.ACTION, Cls.WORLD);
    private static final Entry RAIDERS = entry(Panel.WORLD, "raider spawn", Button.ACTION, Cls.WORLD);
    private static final Entry PAINT = entry(Panel.WORLD, "paint: water", Button.PLACER, Cls.ARMS_TOOL);
    private static final Entry BATTLE = entry(Panel.WORLD, "battle create", Button.PLACER, Cls.OFF);
    private static final Entry COMP = entry(Panel.CITY, DebugSweep.COMP_DEBUG, Button.ACTION, Cls.CITY);
    private static final Entry INVADE = entry(Panel.CITY, "invade small", Button.ACTION, Cls.CITY);
    private static final Entry ROOMJOBS = entry(Panel.CITY, "show roomjobs", Button.ACTION, Cls.LOCAL);
    private static final Entry HUMANS = entry(Panel.CITY, "humanoid: citizen", Button.PLACER, Cls.ARMS_TOOL);

    /** Every panel's entries as the engine lists them: panel by panel would do, but any order of panels must. */
    private static final List<Entry> ALL = List.of(COMP, INVADE, ROOMJOBS, HUMANS, RAIDERS, PAINT, BATTLE, CRASH,
            CREDITS, STATS, WAR);

    private static Entry entry(Panel panel, String key, Button button, Cls cls) {
        return new Entry(panel, key, button, cls);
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
        assertTrue(plan.presses().stream().noneMatch(p -> p.entry().cls() == Cls.OFF));
    }

    @Test
    void compDebugIsTurnedOffOnceItAppliedAndItsStepsPassed() {
        List<Press> presses = DebugSweep.plan(ALL, true).presses();
        Press last = presses.get(presses.size() - 1);
        assertEquals(new Press(COMP, Kind.AGAIN, true, DebugSweep.COMP_DEBUG_STEPS), last);
        for (Press p : presses.subList(0, presses.size() - 1))
            assertEquals(0, p.waitSteps(), p.toString());
    }

    @Test
    void aCommandCheckboxIsPressedAgainOnlyOnceItsFirstPressApplied() {
        // the second press reads the value the first one's command sets: before it applied, it would send the same value
        Entry crime = entry(Panel.CITY, "crime test", Button.TOGGLE, Cls.CITY);
        List<Press> presses = DebugSweep.plan(List.of(STATS, crime), true).presses();
        assertEquals(List.of(new Press(STATS, Kind.PRESS, false, 0), new Press(crime, Kind.PRESS, false, 0),
                new Press(STATS, Kind.AGAIN, false, 0), new Press(crime, Kind.AGAIN, true, 0)), presses);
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
        tally.count(p.get(0), Result.SENT);
        tally.count(p.get(1), Result.RAN);
        tally.count(p.get(2), Result.REFUSED);
        tally.count(p.get(4), Result.UNKNOWN);
        tally.count(p.get(6), Result.SENT);
        assertEquals(2, tally.count(Result.SENT));
        assertEquals(1, tally.count(Result.RAN));
        assertEquals(1, tally.count(Result.REFUSED));
        assertEquals(1, tally.count(Result.UNKNOWN));
        assertEquals(List.of("refused general/total war", "unknown city/invade small"), tally.problems());
    }

    @Test
    void aPressThatThrewIsCountedFailedWithItsReasonAndTheSweepGoesOn() {
        DebugSweep tally = new DebugSweep();
        List<Press> p = DebugSweep.plan(ALL, true).presses();
        tally.failed(p.get(3), "java.lang.NullPointerException");
        tally.count(p.get(4), Result.SENT);
        assertEquals(1, tally.count(Result.FAILED));
        assertEquals(List.of("failed world/raider spawn: java.lang.NullPointerException"), tally.problems());
        assertThrows(IllegalArgumentException.class, () -> tally.count(p.get(0), Result.FAILED), "a failure has a reason");
    }
}
