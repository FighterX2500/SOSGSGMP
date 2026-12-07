package sosgsgmp.rr.mp;

import game.GAME;
import game.faction.FACTIONS;
import game.faction.Faction;
import init.resources.RESOURCE;
import init.resources.RESOURCES;
import settlement.main.SETT;
import settlement.room.industry.module.INDUSTRY_HASER;
import settlement.room.main.RoomBlueprintImp;
import snake2d.LOG;
import snake2d.util.misc.ACTION;
import sosdet.Engine;
import sosdet.ai.CmdReader;
import sosdet.ext.Humans;
import sosdet.ext.ModCommand;
import sosdet.ext.Mods;
import world.map.regions.Region;
import world.region.RD;
import world.region.building.RDBuilding;

/**
 * Test tooling, never active in play: with {@code SOSGSGMP_RR_TEST=1} in the environment, in a session, this PC's own
 * human performs a fixed sequence of Region rework actions at fixed engine steps, each through the same call a click
 * makes (so through the same command capture): a recipe change, an upgrade, a logistics choice, an optional input
 * flip, a slave choice, a deficit ({@code sosgsgmp-rr.testDeficit}, so a test save whose regions lack nothing has one to
 * deliver to), and three supply deliveries as a crate makes them (50 of the first resource its human's world
 * deficits lack, through the supply crossing). Each logs one line, {@code SOSGSGMP-RR test: ...}, to the game log. A
 * delivery goes through a city command (a crossing is sent from the city inside the step), {@code sosgsgmp-rr.testDeliver}
 * (resource, amount): registered always, so every PC knows it, captured only here.
 *
 * <p>It runs after each frame's update (outside the step), made with each game; after a load it goes on with the
 * actions whose steps are still ahead.
 */
public final class RrTestDriver implements ACTION {

	static final String ENV = "SOSGSGMP_RR_TEST";

	static final ModCommand DELIVER = Mods.cityCommand(RrCommands.MOD + ".testDeliver", RrTestDriver::applyDeliver);
	/**
	 * A deficit of {@link #DEFICIT} of a resource for the issuer's human, as its regions' consumption makes one (Shipper's
	 * {@code handleDeficit}), so the deliveries have something to deliver in a test save whose regions lack nothing.
	 */
	static final ModCommand DEFICIT = Mods.worldCommand(RrCommands.MOD + ".testDeficit", RrTestDriver::applyDeficit);

	/** The step of each action, in order: recipe, upgrade, logistics, optional, slave, a deficit, then three deliveries. */
	private static final long[] STEPS = { 300, 600, 900, 1200, 1500, 1700, 1800, 2200, 2600 };
	private static final int DELIVERY = 50;
	private static final int DEFICIT_AMOUNT = 500;
	/** Not resource 0, which the logistics step elects and might cover from a region's stock. */
	private static final int DEFICIT_RESOURCE = 1;

	private int next = -1;

	private RrTestDriver() {
	}

	static void register() {
		// the static field above
	}

	/** From the script instance of each game: adds the driver when the environment asks for it. */
	public static void install() {
		if ("1".equals(System.getenv(ENV))) {
			GAME.addAfterUpdate(new RrTestDriver());
			LOG.ln("SOSGSGMP-RR test: driver on");
		}
	}

	@Override
	public void exe() {
		if (!Humans.session() || !ModCommand.capturing() || Humans.local() < 0)
			return;
		long step = Engine.step();
		if (next < 0) {
			next = 0;
			while (next < STEPS.length && STEPS[next] < step)
				next++;
		}
		if (next >= STEPS.length || step < STEPS[next])
			return;
		int action = next++;
		LOG.ln("SOSGSGMP-RR test: step " + step + ", human " + Humans.local() + ": " + act(action));
	}

	private static String act(int action) {
		Faction me = FACTIONS.player();
		switch (action) {
		case 0:
			for (Region r : me.realm().all()) {
				for (RDBuilding b : RD.BUILDINGS().all) {
					if (!(b.getBlue() instanceof INDUSTRY_HASER) || ((INDUSTRY_HASER) b.getBlue()).industries().size() < 2)
						continue;
					RoomBlueprintImp blue = b.getBlue();
					int recipe = (RD.RECIPES().getRecipeIndex(r, b.index(), blue) + 1) % ((INDUSTRY_HASER) blue).industries().size();
					RrCommands.setRecipe(r, b.index(), blue, recipe);
					return "recipe " + recipe + " of " + b.key() + " in region " + r.index();
				}
			}
			return "recipe: no region building with two recipes";
		case 1:
			for (Region r : me.realm().all()) {
				if (r.capitol())
					continue;
				for (RDBuilding b : RD.BUILDINGS().all) {
					if (b.getBlue() == null || b.getBlue().upgrades().max() < 1)
						continue;
					int level = RD.UPGRADES().getLevel(r, b.index()) == 0 ? 1 : 0;
					RrCommands.setLevel(r, b.index(), level);
					return "upgrade " + b.key() + " in region " + r.index() + " to level " + level + " (applies if unlocked)";
				}
			}
			return "upgrade: no region besides the capital, or no upgradable building";
		case 2: {
			Region r = ownRegion(me);
			if (r == null)
				return "logistics: no region besides the capital";
			int resource = RD.LOGISTICS().isElected(r.index(), 0, 0) ? -1 : 0;
			RrCommands.elect(r, 0, resource);
			return "logistics building 1 in region " + r.index() + " ships resource " + resource;
		}
		case 3:
			for (RDBuilding b : RD.BUILDINGS().all) {
				if (!RD.OPTIONAL_CONSUMPTION().hasRate(b))
					continue;
				for (int i = 0; i < RESOURCES.ALL().size(); i++) {
					if (RD.OPTIONAL_CONSUMPTION().getRate(b.index(), i) <= 0)
						continue;
					Region r = ownRegion(me);
					if (r == null)
						return "optional: no region besides the capital";
					boolean on = !RD.OPTIONAL_CONSUMPTION().isEnabled(r, b.index(), i);
					RrCommands.setOptional(r, b.index(), i, on);
					return "optional input " + RESOURCES.ALL().get(i).key + " of " + b.key() + " in region " + r.index() + " " + (on ? "on" : "off");
				}
			}
			return "optional: no building with an optional input";
		case 4: {
			Region r = ownRegion(me);
			if (r == null || RD.RACES().all.size() == 0)
				return "slave: no region besides the capital";
			boolean taken = !RD.SLAVERY().has(r, RD.RACES().all.get(0));
			RrCommands.setSlave(r, RD.RACES().all.get(0), taken);
			return "slave " + RD.RACES().all.get(0).race.key + " in region " + r.index() + " " + (taken ? "taken" : "not taken");
		}
		case 5:
			if (!DEFICIT.capture(DEFICIT.args().i(DEFICIT_RESOURCE).i(DEFICIT_AMOUNT)))
				return "deficit: not captured";
			return "deficit of " + DEFICIT_AMOUNT + " " + RESOURCES.ALL().get(DEFICIT_RESOURCE).key;
		default:
			for (RESOURCE res : RESOURCES.ALL()) {
				if (RD.DEFICITS().getOutstandingDeficit(res) <= 0)
					continue;
				if (!DELIVER.capture(DELIVER.args().i(res.index()).i(DELIVERY)))
					return "delivery: not captured";
				return "delivery of " + DELIVERY + " " + res.key + " (world deficit " + RD.DEFICITS().getDeficit(res) + ", supplies "
						+ RD.DEFICITS().getSupplies(res) + ", received " + RD.DEFICITS().getReceived(res) + ")";
			}
			return "delivery: no world deficit";
		}
	}

	private static Region ownRegion(Faction me) {
		for (Region r : me.realm().all())
			if (!r.capitol())
				return r;
		return null;
	}

	/** The world part, the issuer current: a deficit as its regions' consumption adds one. */
	private static boolean applyDeficit(CmdReader r) {
		int resource = r.i();
		int amount = r.i();
		if (resource < 0 || resource >= RESOURCES.ALL().size() || amount <= 0)
			return false;
		RD.DEFICITS().handleDeficit(FACTIONS.player(), RESOURCES.ALL().get(resource), -amount);
		return true;
	}

	/** The issuer's city, in the step: the supply building's own delivery path (Cache.deliver), as a crate's. */
	private static boolean applyDeliver(CmdReader r) {
		int resource = r.i();
		int amount = r.i();
		if (resource < 0 || resource >= RESOURCES.ALL().size() || amount <= 0)
			return false;
		RESOURCE res = RESOURCES.ALL().get(resource);
		int delivered = SETT.ROOMS().LOGISTICS.deliver(res, amount);
		if (ModCommand.issuedHere())
			LOG.ln("SOSGSGMP-RR test: delivered " + delivered + " " + res.key);
		return true;
	}
}
