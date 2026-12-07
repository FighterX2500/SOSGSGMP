package sosgsgmp.rr.mp;

import game.faction.FACTIONS;
import init.resources.RESOURCES;
import settlement.main.SETT;
import settlement.room.industry.module.INDUSTRY_HASER;
import settlement.room.main.RoomBlueprint;
import settlement.room.main.RoomBlueprintImp;
import sosdet.ai.CmdReader;
import sosdet.ext.ModCommand;
import sosdet.ext.Mods;
import world.WORLD;
import world.map.regions.Region;
import world.region.RD;
import world.region.building.RDBuilding;
import world.region.pop.RDRace;

/**
 * Region rework's player actions on the world map as commands (engine ADR 0006, sosdet.ext): the interface (and the test
 * driver) calls one of the methods below, which in a session captures the action and returns, and every PC applies it
 * at the step the host stamps, at the start of the world part, as the issuing human; outside a session (single player)
 * it runs the action at once, as Region rework did. Each applier re-checks what the interface checked (the region is
 * the issuer's, the indices exist, the recipe is unlocked) and skips the command on every PC alike when it fails.
 *
 * <p>Arguments are indices that mean the same on every PC: a region's index, an RD building's index, a room
 * blueprint's index, a resource's and a race's index. A choice is sent as the value it is set to, never as a toggle, so
 * a click held over several frames, or sent twice, sets it once.
 *
 * <p>The keys and their arguments (all ints but the last of a choice, a boolean):
 * <ul>
 * <li>{@code sosgsgmp-rr.recipe}: region, building, blueprint, recipe index on the blueprint</li>
 * <li>{@code sosgsgmp-rr.upgrade}: region, building, level</li>
 * <li>{@code sosgsgmp-rr.logistics}: region, logistics building (0 to 4), resource (-1: none)</li>
 * <li>{@code sosgsgmp-rr.optional}: region, building, resource, enabled</li>
 * <li>{@code sosgsgmp-rr.slave}: region, race, taken</li>
 * </ul>
 * The supply building's own settings are city commands: {@code prplegoo.regions.buildings.supply.SupplyCommands}.
 * Region rework's race edicts are vanilla's edict slots and go through the engine's own region edict command.
 */
public final class RrCommands {

	public static final String MOD = "sosgsgmp-rr";

	/** Region rework's logistics buildings, by the number at the end of their key (RDLogistics' elected slots). */
	private static final int LOGISTICS_SLOTS = 5;

	static final ModCommand RECIPE = Mods.worldCommand(MOD + ".recipe", RrCommands::applyRecipe);
	static final ModCommand UPGRADE = Mods.worldCommand(MOD + ".upgrade", RrCommands::applyUpgrade);
	static final ModCommand LOGISTICS = Mods.worldCommand(MOD + ".logistics", RrCommands::applyLogistics);
	static final ModCommand OPTIONAL = Mods.worldCommand(MOD + ".optional", RrCommands::applyOptional);
	static final ModCommand SLAVE = Mods.worldCommand(MOD + ".slave", RrCommands::applySlave);

	private RrCommands() {
	}

	/** Registers the commands (the class's initialiser does): from the compat's script constructor. */
	static void register() {
		// the static fields above
	}

	// ------------------------------------------------------------ what the interface calls

	/** The recipe of a region building: Region rework's RecipeButt. */
	public static void setRecipe(Region region, int building, RoomBlueprintImp blue, int industryIndexOnBlue) {
		if (RECIPE.capture(RECIPE.args().i(region.index()).i(building).i(blue.index()).i(industryIndexOnBlue)))
			return;
		RD.RECIPES().setRecipe(region, building, blue, industryIndexOnBlue);
	}

	/** The upgrade level of a region building: Region rework's UpgradeButt. */
	public static void setLevel(Region region, int building, int level) {
		if (UPGRADE.capture(UPGRADE.args().i(region.index()).i(building).i(level)))
			return;
		RD.UPGRADES().setLevel(region, building, level);
	}

	/** The resource a logistics building ships (-1: none): Region rework's LogisticsElectorButt. */
	public static void elect(Region region, int logisticsBuilding, int resource) {
		if (LOGISTICS.capture(LOGISTICS.args().i(region.index()).i(logisticsBuilding).i(resource)))
			return;
		RD.LOGISTICS().elect(region.index(), logisticsBuilding, resource);
	}

	/** An optional input of a region building, on or off: Region rework's OptionalConsumptionButt (its flip). */
	public static void setOptional(Region region, int building, int resource, boolean enabled) {
		if (OPTIONAL.capture(OPTIONAL.args().i(region.index()).i(building).i(resource).b(enabled)))
			return;
		RD.OPTIONAL_CONSUMPTION().setEnabled(region, building, resource, enabled);
	}

	/** Whether a region gives a race as slaves: Region rework's SlaveSelector (its toggle). */
	public static void setSlave(Region region, RDRace race, boolean taken) {
		if (SLAVE.capture(SLAVE.args().i(region.index()).i(race.index()).b(taken)))
			return;
		RD.SLAVERY().setSlave(region, race, taken);
	}

	// ------------------------------------------------------------ the appliers: world part, every PC, the issuer current

	private static boolean applyRecipe(CmdReader r) {
		Region region = ownRegion(r.i());
		int building = r.i();
		int blueIndex = r.i();
		int industry = r.i();
		if (region == null || building(building) == null)
			return false;
		if (blueIndex < 0 || blueIndex >= SETT.ROOMS().all().size())
			return false;
		RoomBlueprint b = SETT.ROOMS().all().get(blueIndex);
		if (!(b instanceof RoomBlueprintImp) || !(b instanceof INDUSTRY_HASER))
			return false;
		INDUSTRY_HASER haser = (INDUSTRY_HASER) b;
		if (industry < 0 || industry >= haser.industries().size() || !haser.industries().get(industry).lockable().passes(region.faction()))
			return false;
		RD.RECIPES().setRecipe(region, building, (RoomBlueprintImp) b, industry);
		return true;
	}

	private static boolean applyUpgrade(CmdReader r) {
		Region region = ownRegion(r.i());
		RDBuilding building = building(r.i());
		int level = r.i();
		if (region == null || building == null || building.getBlue() == null || level < 0 || level > building.getBlue().upgrades().max())
			return false;
		RD.UPGRADES().setLevel(region, building.index(), level); // it checks the level's requirements for FACTIONS.player(), the issuer
		return true;
	}

	private static boolean applyLogistics(CmdReader r) {
		Region region = ownRegion(r.i());
		int slot = r.i();
		int resource = r.i();
		if (region == null || slot < 0 || slot >= LOGISTICS_SLOTS || resource < -1 || resource >= RESOURCES.ALL().size())
			return false;
		RD.LOGISTICS().elect(region.index(), slot, resource);
		return true;
	}

	private static boolean applyOptional(CmdReader r) {
		Region region = ownRegion(r.i());
		RDBuilding building = building(r.i());
		int resource = r.i();
		boolean enabled = r.b();
		if (region == null || building == null || resource < 0 || resource >= RESOURCES.ALL().size())
			return false;
		RD.OPTIONAL_CONSUMPTION().setEnabled(region, building.index(), resource, enabled);
		return true;
	}

	private static boolean applySlave(CmdReader r) {
		Region region = ownRegion(r.i());
		int race = r.i();
		boolean taken = r.b();
		if (region == null || race < 0 || race >= RD.RACES().all.size())
			return false;
		RD.SLAVERY().setSlave(region, RD.RACES().all.get(race), taken);
		return true;
	}

	/** The region at {@code index} when the issuer (FACTIONS.player() in the applier) holds it; else null. */
	private static Region ownRegion(int index) {
		if (index < 0 || index >= WORLD.REGIONS().all().size())
			return null;
		Region region = WORLD.REGIONS().getByIndex(index);
		return region.faction() == FACTIONS.player() ? region : null;
	}

	private static RDBuilding building(int index) {
		return index < 0 || index >= RD.BUILDINGS().all.size() ? null : RD.BUILDINGS().all.get(index);
	}
}
