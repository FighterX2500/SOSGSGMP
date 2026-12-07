package menu;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import game.faction.FACTIONS;
import settlement.room.main.throne.THRONE;
import sosdet.Applied;
import sosdet.DevEntry;
import sosdet.Engine;
import sosgsgmp.session.DebugSweep;
import world.map.regions.Region;

/**
 * SOSGSGMP test tooling, never active in play: the autopilot's {@code debugsweep} (plan debug-panel-sync.md, stage 6).
 * From this PC it presses every in-scope entry of the game's three developer debug panels through
 * {@link Engine#devPress}, the path a click on the entry's button takes, in {@link DebugSweep}'s order, a few each frame
 * and outside the step. Each press is a {@code debugpress} event; the last one a {@code debugsweep} event with the tally.
 * A second press that waits for the commands before it ({@link DebugSweep.Press#afterApplied}) goes once this PC's
 * applied ring ({@link Engine#applied}) holds every debug command the sweep sent. A press that throws is counted failed
 * and named, and the sweep goes on.
 *
 * <p>A placer places through {@link Engine#devPlace}, the path a drag with its tool takes, on a small fixed area: near
 * this player's capital on the world map, near its throne in its city. The autopilot's single-entry commands,
 * {@code debugpress} and {@code debugplace}, press through the same {@link #press(DebugSweep.Panel, String, int[],
 * String, String, long, BiConsumer)}.
 */
final class MpDebugSweep {

	/** Presses per frame: the sweep of about 400 entries takes a few seconds, and commands spread over steps. */
	private static final int PER_FRAME = 4;
	/** The world placers' area: this many tiles east and south of the capital's centre, and its side. */
	private static final int WORLD_OFFSET = 4, WORLD_SIDE = 3;
	/** The city placers' area: this many tiles east and south of the throne, and its side. */
	private static final int CITY_OFFSET = 10, CITY_SIDE = 4;

	/** The engine's debug panel commands' ids (SOSDET docs/commands.md: the 9100s, {@code debug}). */
	private static final int DEBUG_FIRST = 9100, DEBUG_LAST = 9199;

	private final DebugSweep.Plan plan;
	private final DebugSweep tally = new DebugSweep();
	private final BiConsumer<String, String> event;
	private int next;
	/** This PC's debug commands the sweep sent, and those this PC applied or skipped so far (the applied ring). */
	private int sent, applied;
	/** The applied ring read up to this entry; the entries read, reused. */
	private long appliedSeq;
	private final List<Applied> appliedRead = new ArrayList<>();
	/** The step at which every command sent had applied, for the press that waits after it; -1 while some hasn't. */
	private long allAppliedAt = -1;

	private MpDebugSweep(DebugSweep.Plan plan, BiConsumer<String, String> event) {
		this.plan = plan;
		this.event = event;
		this.appliedSeq = Engine.lastApplied();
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
		List<DebugSweep.Entry> all = new ArrayList<>();
		for (int panel = DevEntry.GENERAL; panel <= DevEntry.CITY_PANEL; panel++)
			for (DevEntry e : Engine.devEntries(panel))
				all.add(new DebugSweep.Entry(panel(e.panel()), e.key(), button(e.kind()), cls(e.cls())));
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
		readApplied();
		for (int n = 0; n < PER_FRAME && next < plan.presses().size(); n++) {
			DebugSweep.Press p = plan.presses().get(next);
			if (p.afterApplied()) {
				if (applied < sent) {
					allAppliedAt = -1;
					return false;
				}
				if (allAppliedAt < 0)
					allAppliedAt = step;
				if (step < allAppliedAt + p.waitSteps())
					return false;
			}
			press(p, step);
			allAppliedAt = -1;
			next++;
		}
		if (next < plan.presses().size())
			return false;
		StringBuilder b = new StringBuilder("\"step\":").append(step);
		for (DebugSweep.Result r : DebugSweep.Result.values())
			b.append(",\"").append(DebugSweep.name(r)).append("\":").append(tally.count(r));
		b.append(",\"off\":").append(plan.off()).append(",\"notOwnCity\":").append(plan.notOwnCity()).append(",\"problems\":\"")
				.append(MpAutopilot.clean(String.join("; ", tally.problems()))).append('"');
		event.accept("debugsweep", b.toString());
		return true;
	}

	/**
	 * Counts this PC's debug commands applied or skipped since the last read. When the ring overwrote entries before they
	 * were read, the sweep can't tell whose they were and stops waiting for its own.
	 */
	private void readApplied() {
		appliedRead.clear();
		long lost = Engine.applied(appliedSeq, appliedRead);
		appliedSeq = Engine.lastApplied();
		if (lost > 0) {
			applied = sent;
			return;
		}
		int pc = Engine.local();
		for (Applied a : appliedRead)
			if (a.pc() == pc && a.command() >= DEBUG_FIRST && a.command() <= DEBUG_LAST)
				applied++;
	}

	/** One press; a press that throws is counted failed, named, and the sweep goes on (the test game doesn't stop). */
	private void press(DebugSweep.Press p, long step) {
		DebugSweep.Entry e = p.entry();
		try {
			int[] area = p.kind() == DebugSweep.Kind.PLACE ? area(e.panel()) : null;
			DebugSweep.Result r = press(e.panel(), e.key(), area, DebugSweep.name(p.kind()), DebugSweep.name(e.cls()), step,
					event);
			tally.count(p, r);
			if (r == DebugSweep.Result.SENT)
				sent++;
		} catch (RuntimeException ex) {
			tally.failed(p, ex.toString());
			event.accept("debugpress", "\"step\":" + step + ",\"panel\":\"" + DebugSweep.name(e.panel()) + "\",\"key\":\""
					+ MpAutopilot.clean(e.key()) + "\",\"press\":\"" + DebugSweep.name(p.kind()) + "\",\"result\":\"failed\","
					+ "\"error\":\"" + MpAutopilot.clean(ex.toString()) + "\"");
		}
	}

	/**
	 * One entry pressed through {@link Engine#devPress}, or with {@code area} (x1, y1, width, height in tiles) a placer
	 * placed through {@link Engine#devPlace}, as a click or a drag would: the sweep's presses and the autopilot's
	 * {@code debugpress} and {@code debugplace}. Writes a {@code debugpress} event; {@code cls} may be null.
	 */
	static DebugSweep.Result press(DebugSweep.Panel panel, String key, int[] area, String press, String cls, long step,
			BiConsumer<String, String> event) {
		DebugSweep.Result result = area == null ? result(Engine.devPress(devPanel(panel), key))
				: result(Engine.devPlace(devPanel(panel), key, area[0], area[1], area[2], area[3]));
		event.accept("debugpress", "\"step\":" + step + ",\"panel\":\"" + DebugSweep.name(panel) + "\",\"key\":\""
				+ MpAutopilot.clean(key) + "\",\"press\":\"" + press + "\"" + (cls == null ? "" : ",\"cls\":\"" + cls + "\"")
				+ ",\"result\":\"" + DebugSweep.name(result) + "\""
				+ (area == null ? "" : ",\"area\":\"" + area[0] + "," + area[1] + "," + area[2] + "," + area[3] + "\""));
		return result;
	}

	// the engine's DevEntry numbers and the sweep's own types (ADR 0007: the plain sweep never imports the engine)

	private static DebugSweep.Panel panel(int panel) {
		return switch (panel) {
			case DevEntry.GENERAL -> DebugSweep.Panel.GENERAL;
			case DevEntry.WORLD_PANEL -> DebugSweep.Panel.WORLD;
			case DevEntry.CITY_PANEL -> DebugSweep.Panel.CITY;
			default -> throw new IllegalArgumentException("SOSGSGMP: the engine's debug panel " + panel);
		};
	}

	private static int devPanel(DebugSweep.Panel panel) {
		return switch (panel) {
			case GENERAL -> DevEntry.GENERAL;
			case WORLD -> DevEntry.WORLD_PANEL;
			case CITY -> DevEntry.CITY_PANEL;
		};
	}

	private static DebugSweep.Button button(int kind) {
		return switch (kind) {
			case DevEntry.ACTION -> DebugSweep.Button.ACTION;
			case DevEntry.TOGGLE -> DebugSweep.Button.TOGGLE;
			case DevEntry.PLACER -> DebugSweep.Button.PLACER;
			default -> throw new IllegalArgumentException("SOSGSGMP: the engine's debug entry kind " + kind);
		};
	}

	private static DebugSweep.Cls cls(int cls) {
		return switch (cls) {
			case DevEntry.OFF -> DebugSweep.Cls.OFF;
			case DevEntry.LOCAL -> DebugSweep.Cls.LOCAL;
			case DevEntry.WORLD -> DebugSweep.Cls.WORLD;
			case DevEntry.CITY -> DebugSweep.Cls.CITY;
			case DevEntry.ARMS_TOOL -> DebugSweep.Cls.ARMS_TOOL;
			default -> throw new IllegalArgumentException("SOSGSGMP: the engine's debug entry class " + cls);
		};
	}

	private static DebugSweep.Result result(int result) {
		return switch (result) {
			case DevEntry.SENT -> DebugSweep.Result.SENT;
			case DevEntry.RAN -> DebugSweep.Result.RAN;
			case DevEntry.REFUSED -> DebugSweep.Result.REFUSED;
			case DevEntry.UNKNOWN -> DebugSweep.Result.UNKNOWN;
			default -> throw new IllegalArgumentException("SOSGSGMP: the engine's debug press result " + result);
		};
	}

	/** A placer's area (x, y, width, height in tiles): near this player's capital on the world map, near its throne in its city. */
	private static int[] area(DebugSweep.Panel panel) {
		if (panel == DebugSweep.Panel.WORLD) {
			Region capital = FACTIONS.player().capitolRegion();
			if (capital == null) // an eliminated player: the press is refused anyway
				return new int[] {-1, -1, 0, 0};
			return new int[] {capital.cx() + WORLD_OFFSET, capital.cy() + WORLD_OFFSET, WORLD_SIDE, WORLD_SIDE};
		}
		return new int[] {THRONE.coo().x() + CITY_OFFSET, THRONE.coo().y() + CITY_OFFSET, CITY_SIDE, CITY_SIDE};
	}
}
