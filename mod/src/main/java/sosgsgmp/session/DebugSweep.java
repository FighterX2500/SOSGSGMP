package sosgsgmp.session;

import java.util.ArrayList;
import java.util.List;

import sosdet.DevEntry;

/**
 * Test tooling (plan debug-panel-sync.md, stage 6): the order in which the autopilot's {@code debugsweep} presses every
 * entry of the game's developer debug panels, and the tally of what each press did. Plain Java: the autopilot
 * ({@code menu.MpDebugSweep}) lists the entries and presses them through the engine.
 *
 * <p>The order: the general panel, the world panel, the city panel, each in the engine's key order, every entry once;
 * then the placers; then every checkbox a second time, so the sweep leaves each as it found it and both values travel;
 * then {@value #COMP_DEBUG} on, and {@value #COMP_DEBUG_STEPS} steps later off again (left on, it rewrites city tiles at
 * every update and slows the game to a crawl). An entry that is off in multiplayer is never pressed. On a PC that runs
 * another player's city (a viewer) or none (an eliminated player), the city's entries are left out: the city panel
 * works on the player's own city only (decision D4).
 */
public final class DebugSweep {

    /** The city panel's entry that is pressed last, and pressed again to turn it off. */
    public static final String COMP_DEBUG = "comp debug";
    /** The steps {@value #COMP_DEBUG} stays on before its second press. */
    public static final int COMP_DEBUG_STEPS = 60;
    /** A press's result beside {@link DevEntry}'s four: a placer waits for the engine's placement call. */
    public static final int PENDING = 4;
    private static final String[] RESULTS = {"sent", "ran", "refused", "unknown", "pending"};
    private static final String[] PANELS = {"general", "world", "city"};

    /** What a press is: an entry's first press, a placer's placement, or a second press. */
    public enum Kind {
        PRESS, PLACE, AGAIN
    }

    /**
     * One press of the sweep.
     *
     * @param waitSteps the steps after the press before it that this one waits
     */
    public record Press(DevEntry entry, Kind kind, int waitSteps) {
    }

    /**
     * The sweep's presses, and the entries left out.
     *
     * @param off        entries off in multiplayer, never pressed
     * @param notOwnCity city entries left out on a PC that doesn't run its own city
     */
    public record Plan(List<Press> presses, int off, int notOwnCity) {
        public Plan {
            presses = List.copyOf(presses);
        }
    }

    private final int[] counts = new int[RESULTS.length];
    private final List<String> problems = new ArrayList<>();

    /**
     * The sweep of {@code entries} (any panels', in the engine's order within each). {@code ownCity}: this PC runs its
     * own city, so the city's entries are pressed.
     */
    public static Plan plan(List<DevEntry> entries, boolean ownCity) {
        List<Press> presses = new ArrayList<>();
        List<Press> places = new ArrayList<>();
        List<Press> again = new ArrayList<>();
        DevEntry compDebug = null;
        int off = 0, notOwnCity = 0;
        for (int panel = DevEntry.GENERAL; panel <= DevEntry.CITY_PANEL; panel++)
            for (DevEntry e : entries) {
                if (e.panel() != panel)
                    continue;
                if (e.cls() == DevEntry.OFF) {
                    off++;
                    continue;
                }
                if (!ownCity && (panel == DevEntry.CITY_PANEL || e.cls() == DevEntry.CITY)) {
                    notOwnCity++;
                    continue;
                }
                if (panel == DevEntry.CITY_PANEL && COMP_DEBUG.equals(e.key())) {
                    compDebug = e;
                    continue;
                }
                if (e.kind() == DevEntry.PLACER || e.cls() == DevEntry.ARMS_TOOL) {
                    places.add(new Press(e, Kind.PLACE, 0));
                    continue;
                }
                presses.add(new Press(e, Kind.PRESS, 0));
                if (e.kind() == DevEntry.TOGGLE)
                    again.add(new Press(e, Kind.AGAIN, 0));
            }
        presses.addAll(places);
        presses.addAll(again);
        if (compDebug != null) {
            presses.add(new Press(compDebug, Kind.PRESS, 0));
            presses.add(new Press(compDebug, Kind.AGAIN, COMP_DEBUG_STEPS));
        }
        return new Plan(presses, off, notOwnCity);
    }

    /** Counts a press's result: one of {@link DevEntry#SENT}, {@code RAN}, {@code REFUSED}, {@code UNKNOWN}, or {@link #PENDING}. */
    public void count(Press p, int result) {
        if (result < 0 || result >= RESULTS.length)
            throw new IllegalArgumentException("SOSGSGMP: a debug press's result " + result);
        counts[result]++;
        if (result == DevEntry.REFUSED || result == DevEntry.UNKNOWN)
            problems.add(resultName(result) + " " + panelName(p.entry().panel()) + "/" + p.entry().key());
    }

    /** The presses with {@code result} so far. */
    public int count(int result) {
        return counts[result];
    }

    /** Every refused or unknown press so far, as {@code refused city/<key>}, in order. */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    /** The tally as an event's JSON fields: a count per result and the refused or unknown presses by name. */
    public String fields(Plan plan) {
        StringBuilder b = new StringBuilder();
        for (int r = 0; r < RESULTS.length; r++)
            b.append('"').append(RESULTS[r]).append("\":").append(counts[r]).append(',');
        b.append("\"off\":").append(plan.off()).append(",\"notOwnCity\":").append(plan.notOwnCity())
                .append(",\"problems\":\"").append(json(String.join("; ", problems))).append('"');
        return b.toString();
    }

    public static String resultName(int result) {
        return RESULTS[result];
    }

    public static String panelName(int panel) {
        return PANELS[panel];
    }

    /** {@code text} inside a JSON string. */
    public static String json(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
