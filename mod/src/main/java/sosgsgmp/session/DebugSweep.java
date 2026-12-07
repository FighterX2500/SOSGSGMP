package sosgsgmp.session;

import java.util.ArrayList;
import java.util.List;

/**
 * Test tooling (plan debug-panel-sync.md, stage 6): the order in which the autopilot's {@code debugsweep} presses every
 * entry of the game's developer debug panels, and the tally of what each press did. Plain Java: the autopilot
 * ({@code menu.MpDebugSweep}) lists the entries and presses them through the engine, and maps the engine's entries and
 * results to these types (ADR 0007: plain Java never imports the engine).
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

    /** The three debug panels. */
    public enum Panel {
        GENERAL, WORLD, CITY
    }

    /** What kind of button an entry is. */
    public enum Button {
        ACTION, TOGGLE, PLACER
    }

    /** How a click on an entry reaches the game in a session (the engine's entry table). */
    public enum Cls {
        /** Refused in multiplayer. */
        OFF,
        /** Runs at once on this PC only. */
        LOCAL,
        /** A command applied in the world part on every PC. */
        WORLD,
        /** A command applied in the clicker's own city. */
        CITY,
        /** Arms a placement tool. */
        ARMS_TOOL
    }

    /** What a press did. */
    public enum Result {
        /** It became a command, applied at a later step. */
        SENT,
        /** It ran at once on this PC. */
        RAN,
        /** Refused, with a notice. */
        REFUSED,
        /** No such entry in the panel as last built. */
        UNKNOWN
    }

    /** One entry of a debug panel: its panel, its key (the label in lower case), its button and its class. */
    public record Entry(Panel panel, String key, Button button, Cls cls) {
    }

    /** What a press is: an entry's first press, a placer's placement ({@code Engine.devPlace}), or a second press. */
    public enum Kind {
        PRESS, PLACE, AGAIN
    }

    /**
     * One press of the sweep.
     *
     * @param waitSteps the steps after the press before it that this one waits
     */
    public record Press(Entry entry, Kind kind, int waitSteps) {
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

    private final int[] counts = new int[Result.values().length];
    private final List<String> problems = new ArrayList<>();

    /**
     * The sweep of {@code entries} (any panels', in the engine's order within each). {@code ownCity}: this PC runs its
     * own city, so the city's entries are pressed.
     */
    public static Plan plan(List<Entry> entries, boolean ownCity) {
        List<Press> presses = new ArrayList<>();
        List<Press> places = new ArrayList<>();
        List<Press> again = new ArrayList<>();
        Entry compDebug = null;
        int off = 0, notOwnCity = 0;
        for (Panel panel : Panel.values())
            for (Entry e : entries) {
                if (e.panel() != panel)
                    continue;
                if (e.cls() == Cls.OFF) {
                    off++;
                    continue;
                }
                if (!ownCity && (panel == Panel.CITY || e.cls() == Cls.CITY)) {
                    notOwnCity++;
                    continue;
                }
                if (panel == Panel.CITY && COMP_DEBUG.equals(e.key())) {
                    compDebug = e;
                    continue;
                }
                if (e.button() == Button.PLACER || e.cls() == Cls.ARMS_TOOL) {
                    places.add(new Press(e, Kind.PLACE, 0));
                    continue;
                }
                presses.add(new Press(e, Kind.PRESS, 0));
                if (e.button() == Button.TOGGLE)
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

    /** Counts a press's result. */
    public void count(Press p, Result result) {
        counts[result.ordinal()]++;
        if (result == Result.REFUSED || result == Result.UNKNOWN)
            problems.add(name(result) + " " + name(p.entry().panel()) + "/" + p.entry().key());
    }

    /** The presses with {@code result} so far. */
    public int count(Result result) {
        return counts[result.ordinal()];
    }

    /** Every refused or unknown press so far, as {@code refused city/<key>}, in order. */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    /** The tally as an event's JSON fields: a count per result and the refused or unknown presses by name. */
    public String fields(Plan plan) {
        StringBuilder b = new StringBuilder();
        for (Result r : Result.values())
            b.append('"').append(name(r)).append("\":").append(counts[r.ordinal()]).append(',');
        b.append("\"off\":").append(plan.off()).append(",\"notOwnCity\":").append(plan.notOwnCity())
                .append(",\"problems\":\"").append(json(String.join("; ", problems))).append('"');
        return b.toString();
    }

    /** An enum's name as the events write it: {@code sent}, {@code city}, {@code press}. */
    public static String name(Enum<?> value) {
        return value.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** {@code text} inside a JSON string. */
    public static String json(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
