package sosgsgmp.game;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;

import settlement.main.SETT;
import settlement.room.main.placement.RoomPlacer;
import settlement.room.main.placement.UtilExtraCost;

/**
 * SOSGSGMP: the room planner's caches keyed on {@code GAME.updateI()} (V71.44: {@code UtilStats}, the needed
 * resources, workers and stats; {@code UtilExtraCost}; {@code PlacerDoor}, the walls and openings). Vanilla moves
 * {@code updateI} every frame, paused too; in a session SOSDET moves it once per step and not at all while paused, so a
 * room planned while paused kept the stats it had when planning began. Once per frame between steps they are marked
 * stale, so they are worked out again on the next read, as in vanilla. The step never trusts them: its own
 * {@code updateI} is newer than any tick they hold, and SOSDET resets them itself before a rebuilt plan reads them.
 * Ported from Tim Robinson's Syx Multiplayer ({@code RoomToolSync.invalidatePlacerCaches}). Game thread only.
 */
public final class PlacerCaches {

    /** A tick {@code GAME.updateI()} never reaches. */
    private static final int STALE = Integer.MIN_VALUE;

    private PlacerCaches() {
    }

    /** Each frame, outside the step. No allocation. */
    public static void stale() {
        RoomPlacer p = SETT.ROOMS().placement.placer;
        try {
            Handles.STATS_TICK.setInt(Handles.STATS.get(p), STALE);
            Handles.COST_TICK.setInt(p.cost(), STALE);
            Handles.DOOR_TICK.setInt(p.door, STALE);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("SOSGSGMP: can't mark the room planner's caches stale (Songs of Syx V71)", e);
        }
    }

    /** Resolved once, on first use. {@code UtilStats} and {@code PlacerDoor} are package-private: reached by field type. */
    private static final class Handles {
        static final Field STATS = field(RoomPlacer.class, "resources");
        static final Field STATS_TICK = field(STATS.getType(), "tick");
        static final Field COST_TICK = field(UtilExtraCost.class, "tick");
        static final Field DOOR_TICK = field(field(RoomPlacer.class, "door").getType(), "tick");

        private static Field field(Class<?> c, String name) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException | SecurityException | InaccessibleObjectException e) {
                throw new IllegalStateException("SOSGSGMP: can't reach " + c.getName() + "." + name + " (Songs of Syx V71)", e);
            }
        }
    }
}
