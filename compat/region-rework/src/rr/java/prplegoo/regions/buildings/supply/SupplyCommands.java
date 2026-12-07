package prplegoo.regions.buildings.supply;

import init.resources.RESOURCE;
import init.resources.RESOURCES;
import settlement.main.SETT;
import settlement.room.main.Room;
import sosdet.ai.CmdReader;
import sosdet.ext.ModCommand;
import sosdet.ext.Mods;
import sosgsgmp.rr.mp.RrCommands;

/**
 * SOS GSG MP: Region rework's supply building settings as city commands (engine ADR 0006, sosdet.ext). The compat's code,
 * not Region rework's: it lives in the supply building's package because its instances are package-private. Region
 * rework's Gui calls the methods below; in a session each is captured and applied at the step's start wherever the
 * issuer's city runs (its own PC and a PC viewing it), else it runs at once, as before. A setting is sent as the value it
 * is set to, never as a toggle.
 *
 * <p>The keys and their arguments: a supply building is its room index and its blueprint's index (a new room reusing
 * the index is not mistaken for it), as the engine's own room commands write a room.
 * <ul>
 * <li>{@code sosgsgmp-rr.supplyFetch}: room, blueprint, fetching</li>
 * <li>{@code sosgsgmp-rr.supplyPrio}: room, blueprint, prioritising</li>
 * <li>{@code sosgsgmp-rr.supplyAllow}: room, blueprint, resource, allowed</li>
 * <li>{@code sosgsgmp-rr.supplyAllowAll}: resource, allowed (every supply building of the city)</li>
 * </ul>
 */
public final class SupplyCommands {

	static final ModCommand FETCH = Mods.cityCommand(RrCommands.MOD + ".supplyFetch", SupplyCommands::applyFetch);
	static final ModCommand PRIO = Mods.cityCommand(RrCommands.MOD + ".supplyPrio", SupplyCommands::applyPrio);
	static final ModCommand ALLOW = Mods.cityCommand(RrCommands.MOD + ".supplyAllow", SupplyCommands::applyAllow);
	static final ModCommand ALLOW_ALL = Mods.cityCommand(RrCommands.MOD + ".supplyAllowAll", SupplyCommands::applyAllowAll);

	private SupplyCommands() {
	}

	/** Registers the commands (the class's initialiser does): from the compat's script constructor. */
	public static void register() {
		// the static fields above
	}

	// ------------------------------------------------------------ what the Gui calls

	static void setFetching(SupplyInstance ins, boolean fetching) {
		if (FETCH.capture(FETCH.args().i(ins.index()).i(ins.blueprint().index()).b(fetching)))
			return;
		fetch(ins, fetching);
	}

	static void setPrioritizing(SupplyInstance ins, boolean prioritizing) {
		if (PRIO.capture(PRIO.args().i(ins.index()).i(ins.blueprint().index()).b(prioritizing)))
			return;
		prio(ins, prioritizing);
	}

	static void setAllowed(SupplyInstance ins, RESOURCE res, boolean allowed) {
		if (ALLOW.capture(ALLOW.args().i(ins.index()).i(ins.blueprint().index()).i(res.index()).b(allowed)))
			return;
		allow(ins, res, allowed);
	}

	static void setAllowedEverywhere(RESOURCE res, boolean allowed) {
		if (ALLOW_ALL.capture(ALLOW_ALL.args().i(res.index()).b(allowed)))
			return;
		allowEverywhere(res, allowed);
	}

	// ------------------------------------------------------------ the actions, as Region rework's Gui did them

	private static void fetch(SupplyInstance ins, boolean fetching) {
		if (ins.fetching() != fetching)
			ins.fetchingToggle();
	}

	private static void prio(SupplyInstance ins, boolean prioritizing) {
		if (ins.prioritizing() != prioritizing)
			ins.prioritizeToggle();
	}

	private static void allow(SupplyInstance ins, RESOURCE res, boolean allowed) {
		if (ins.allowed().has(res) == allowed)
			return;
		ins.allowedToggle(res);
		ins.reset();
	}

	private static void allowEverywhere(RESOURCE res, boolean allowed) {
		ROOM_LOGISTICS blueprint = SETT.ROOMS().LOGISTICS;
		for (int i = 0; i < blueprint.instancesSize(); i++)
			allow(blueprint.getInstance(i), res, allowed);
	}

	// ------------------------------------------------------------ the appliers: the issuer's city, in the step

	private static boolean applyFetch(CmdReader r) {
		SupplyInstance ins = supply(r.i(), r.i());
		boolean fetching = r.b();
		if (ins == null)
			return false;
		fetch(ins, fetching);
		return true;
	}

	private static boolean applyPrio(CmdReader r) {
		SupplyInstance ins = supply(r.i(), r.i());
		boolean prioritizing = r.b();
		if (ins == null)
			return false;
		prio(ins, prioritizing);
		return true;
	}

	private static boolean applyAllow(CmdReader r) {
		SupplyInstance ins = supply(r.i(), r.i());
		RESOURCE res = resource(r.i());
		boolean allowed = r.b();
		if (ins == null || res == null)
			return false;
		allow(ins, res, allowed);
		return true;
	}

	private static boolean applyAllowAll(CmdReader r) {
		RESOURCE res = resource(r.i());
		boolean allowed = r.b();
		if (res == null)
			return false;
		allowEverywhere(res, allowed);
		return true;
	}

	/** The supply building with this room index and blueprint index, or null when it is gone. */
	private static SupplyInstance supply(int index, int blueprint) {
		Room room = index >= 0 && index < SETT.ROOMS().map.max() ? SETT.ROOMS().map.getByIndex(index) : null;
		if (!(room instanceof SupplyInstance) || room.blueprint().index() != blueprint)
			return null;
		return (SupplyInstance) room;
	}

	private static RESOURCE resource(int index) {
		return index < 0 || index >= RESOURCES.ALL().size() ? null : RESOURCES.ALL().get(index);
	}
}
