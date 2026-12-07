package menu;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import game.faction.FACTIONS;
import settlement.room.main.throne.THRONE;
import sosdet.DevEntry;
import sosdet.Engine;
import sosgsgmp.session.DebugSweep;
import world.map.regions.Region;

/**
 * SOSGSGMP test tooling, never active in play: the autopilot's {@code debugsweep} (plan debug-panel-sync.md, stage 6).
 * From this PC it presses every in-scope entry of the game's three developer debug panels through
 * {@link Engine#devPress}, the path a click on the entry's button takes, in {@link DebugSweep}'s order, a few each frame
 * and outside the step. Each press is a {@code debugpress} event; the last one a {@code debugsweep} event with the tally.
 *
 * <p>Placers wait for the engine's placement call (stage 5): until then each is counted {@code pending}, with the area
 * it is meant for, a small fixed one near this player's capital on the world map or near its throne in its city.
 */
final class MpDebugSweep {

	/** Presses per frame: the sweep of about 400 entries takes a few seconds, and commands spread over steps. */
	private static final int PER_FRAME = 4;
	/** The world placers' area: this many tiles east and south of the capital's centre, and its side. */
	private static final int WORLD_OFFSET = 4, WORLD_SIDE = 3;
	/** The city placers' area: this many tiles east and south of the throne, and its side. */
	private static final int CITY_OFFSET = 10, CITY_SIDE = 4;

	private final DebugSweep.Plan plan;
	private final DebugSweep tally = new DebugSweep();
	private final BiConsumer<String, String> event;
	private int next;
	private long lastStep;

	private MpDebugSweep(DebugSweep.Plan plan, BiConsumer<String, String> event) {
		this.plan = plan;
		this.event = event;
	}

	/** Why a sweep can't start on this PC now, or null. */
	static String refusal() {
		if (!Engine.active())
			return "no session";
		if (!Engine.devTools())
			return "developer tools are off in this session; the host starts it with SOSGSGMP_DEVTOOLS=1";
		return null;
	}

	/** A sweep of every panel as this PC's game last built it. Check {@link #refusal()} first. */
	static MpDebugSweep start(BiConsumer<String, String> event) {
		List<DevEntry> all = new ArrayList<>();
		for (int panel = DevEntry.GENERAL; panel <= DevEntry.CITY_PANEL; panel++)
			all.addAll(Engine.devEntries(panel));
		boolean ownCity = Engine.viewing() == null && !Engine.spectating();
		return new MpDebugSweep(DebugSweep.plan(all, ownCity), event);
	}

	/** What {@code start} planned, for the command's answer. */
	String describe() {
		return plan.presses().size() + " presses planned, " + plan.off() + " entries off, " + plan.notOwnCity()
				+ " city entries left out (not this PC's own city)";
	}

	/** Once per frame, outside the step: the next presses. True once the sweep is over. */
	boolean frame(long step) {
		for (int n = 0; n < PER_FRAME && next < plan.presses().size(); n++) {
			DebugSweep.Press p = plan.presses().get(next);
			if (p.waitSteps() > 0 && step < lastStep + p.waitSteps())
				return false;
			press(p, step);
			lastStep = step;
			next++;
		}
		if (next < plan.presses().size())
			return false;
		event.accept("debugsweep", "\"step\":" + step + "," + tally.fields(plan));
		return true;
	}

	private void press(DebugSweep.Press p, long step) {
		DevEntry e = p.entry();
		String area = "";
		int result;
		if (p.kind() == DebugSweep.Kind.PLACE) {
			int[] a = area(e.panel());
			area = ",\"area\":\"" + a[0] + "," + a[1] + "," + a[2] + "," + a[3] + "\"";
			result = place(e, a);
		} else {
			result = Engine.devPress(e.panel(), e.key());
		}
		tally.count(p, result);
		event.accept("debugpress", "\"step\":" + step + ",\"panel\":\"" + DebugSweep.panelName(e.panel()) + "\",\"key\":\""
				+ DebugSweep.json(e.key()) + "\",\"press\":\"" + p.kind().name().toLowerCase(java.util.Locale.ROOT)
				+ "\",\"cls\":" + e.cls() + ",\"result\":\"" + DebugSweep.resultName(result) + "\"" + area);
	}

	/**
	 * The seam for the engine's placement call (plan stage 5): places the placer {@code e} on {@code area} (x, y, width,
	 * height in tiles, the world map's or the city's) as a drag over it would, and returns its result. Until the engine
	 * has that call, every placer is {@link DebugSweep#PENDING}.
	 */
	private static int place(DevEntry e, int[] area) {
		return DebugSweep.PENDING;
	}

	/** A placer's area: near this player's capital on the world map, near its throne in its city. */
	private static int[] area(int panel) {
		if (panel == DevEntry.WORLD_PANEL) {
			Region capital = FACTIONS.player().capitolRegion();
			if (capital == null) // an eliminated player: the press is refused anyway
				return new int[] {-1, -1, 0, 0};
			return new int[] {capital.cx() + WORLD_OFFSET, capital.cy() + WORLD_OFFSET, WORLD_SIDE, WORLD_SIDE};
		}
		return new int[] {THRONE.coo().x() + CITY_OFFSET, THRONE.coo().y() + CITY_OFFSET, CITY_SIDE, CITY_SIDE};
	}
}
