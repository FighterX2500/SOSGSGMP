package sosgsgmp.session;

import java.util.Arrays;
import java.util.Locale;

/**
 * Test tooling (plan debug-panel-sync.md): one entry of a developer debug panel pressed, or one placer placed, by an
 * autopilot command, for scripting a test setup such as a save prepared with chosen entries.
 * {@code debugpress <panel> <key...>} presses the entry; {@code debugplace <panel> <x1> <y1> <w> <h> <key...>} places
 * the placer over those tiles. The panel is {@code general}, {@code world} or {@code city} (placers: world or city);
 * the key is the rest of the line, its words joined by one space and in lower case, as the panel's map holds it.
 *
 * @param area x1, y1, width and height in tiles for {@code debugplace}; null for {@code debugpress}
 */
public record DebugCommand(DebugSweep.Panel panel, String key, int[] area) {

    public static final String PRESS = "debugpress";
    public static final String PLACE = "debugplace";

    public DebugCommand {
        area = area == null ? null : area.clone();
    }

    /** The command's words, its name first; fails with the usage when they don't make one. */
    public static DebugCommand parse(String[] words) {
        boolean place = PLACE.equals(words[0]);
        if (!place && !PRESS.equals(words[0]))
            throw new IllegalArgumentException("SOSGSGMP: '" + words[0] + "' is not " + PRESS + " or " + PLACE);
        int keyAt = place ? 6 : 2;
        if (words.length <= keyAt)
            throw new IllegalArgumentException("SOSGSGMP: " + usage(place));
        DebugSweep.Panel panel = panel(words[1], place);
        int[] area = null;
        if (place) {
            area = new int[4];
            for (int i = 0; i < 4; i++)
                area[i] = number(words[2 + i], place);
            if (area[2] < 1 || area[3] < 1)
                throw new IllegalArgumentException("SOSGSGMP: an area of " + area[2] + " by " + area[3] + " tiles; " + usage(place));
        }
        String key = String.join(" ", Arrays.copyOfRange(words, keyAt, words.length)).toLowerCase(Locale.ROOT);
        return new DebugCommand(panel, key, area);
    }

    /** {@code debugplace}: the area is placed over; else a press. */
    public boolean place() {
        return area != null;
    }

    /** A copy of the area, or null for a press. */
    @Override
    public int[] area() {
        return area == null ? null : area.clone();
    }

    /** The area's {@code i}-th number: x1, y1, width, height. */
    public int area(int i) {
        return area[i];
    }

    private static DebugSweep.Panel panel(String name, boolean place) {
        for (DebugSweep.Panel p : DebugSweep.Panel.values())
            if (DebugSweep.name(p).equals(name) && !(place && p == DebugSweep.Panel.GENERAL))
                return p;
        throw new IllegalArgumentException("SOSGSGMP: no " + (place ? "placer " : "") + "panel '" + name + "'; " + usage(place));
    }

    private static int number(String word, boolean place) {
        try {
            return Integer.parseInt(word);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("SOSGSGMP: '" + word + "' is not a tile number; " + usage(place), e);
        }
    }

    private static String usage(boolean place) {
        return place ? PLACE + " world|city <x1> <y1> <w> <h> <key...>" : PRESS + " general|world|city <key...>";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof DebugCommand c && panel == c.panel && key.equals(c.key) && Arrays.equals(area, c.area);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * panel.hashCode() + key.hashCode()) + Arrays.hashCode(area);
    }

    @Override
    public String toString() {
        return (place() ? PLACE : PRESS) + " " + DebugSweep.name(panel) + (place() ? " " + Arrays.toString(area) : "") + " '" + key + "'";
    }
}
