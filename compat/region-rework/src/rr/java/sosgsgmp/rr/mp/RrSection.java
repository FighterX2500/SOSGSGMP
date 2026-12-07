package sosgsgmp.rr.mp;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongBinaryOperator;

import prplegoo.regions.api.gen.ProspectCache;
import prplegoo.regions.api.gen.RacePreferenceCache;
import prplegoo.regions.persistence.RegionsSaveFormat;
import prplegoo.regions.persistence.data.RDDeficitData;
import prplegoo.regions.persistence.data.RDLogisticsData;
import prplegoo.regions.persistence.data.RDOptionalConsumptionData;
import prplegoo.regions.persistence.data.RDRecipeData;
import prplegoo.regions.persistence.data.RDSlaveryData;
import prplegoo.regions.persistence.data.RDUpgradesData;
import prplegoo.regions.persistence.data.ShipperData;
import snake2d.LOG;
import snake2d.util.file.FileGetter;
import snake2d.util.file.FilePutter;
import sosdet.ext.ModSection;
import sosdet.ext.Mods;
import world.region.RD;
import world.region.updating.Shipper;

/**
 * Region rework's world state as the engine's world section {@code sosgsgmp-rr.world} (engine ADR 0006): in every game
 * save (single player too), loaded with the game and with every world-only load (a resync, a view's end, a hot-join),
 * and in the world hash. It holds every system Region rework keeps for the world: each human's deficits and logistics
 * register, and per region the slave choices and deliveries, the recipes, what the regions hold for their tax caravan,
 * the optional inputs, the upgrade levels and the logistics choices and capacity ({@link RegionsSaveFormat}).
 *
 * <p>The object keeps no state: it reads and writes the running game's systems through {@code RD}. Every new game and
 * every load resets them first (empty, as Region rework starts them), then loads them when the save has the section; a
 * save without it (before the compat, or the Workshop Region rework's) leaves every human's state empty: that is the
 * migration. A reset also drops Region rework's two caches, which are rebuilt from the map's fixed data on first use, the
 * same on every PC.
 *
 * <p>Saved as: this section's format version (int, {@link RegionsSaveFormat#VERSION}), the length of the body (int), the
 * body ({@link RegionsSaveFormat#encode}, which starts with the version again).
 */
final class RrSection implements ModSection {

	private static final LongBinaryOperator MIX = Mods::mix;
	static final RrSection SECTION = new RrSection();

	static {
		Mods.section(RrCommands.MOD + ".world", SECTION);
	}

	private RrSection() {
	}

	static void register() {
		// the static initialiser above
	}

	@Override
	public void save(FilePutter file) {
		Map<String, Object> data = new HashMap<>();
		data.put(RegionsSaveFormat.SLAVERY, RD.SLAVERY().getData());
		data.put(RegionsSaveFormat.RECIPES, RD.RECIPES().getData());
		data.put(RegionsSaveFormat.DEFICITS, RD.DEFICITS().getData());
		data.put(RegionsSaveFormat.SHIPPER, RD.UPDATER().getShipper().getData());
		data.put(RegionsSaveFormat.OPTIONAL_CONSUMPTION, RD.OPTIONAL_CONSUMPTION().getData());
		data.put(RegionsSaveFormat.UPGRADES, RD.UPGRADES().getData());
		data.put(RegionsSaveFormat.LOGISTICS, RD.LOGISTICS().getData());
		byte[] bytes = RegionsSaveFormat.encode(data);
		file.i(RegionsSaveFormat.VERSION);
		file.i(bytes.length);
		file.bs(bytes);
	}

	@Override
	public void load(FileGetter file) throws IOException {
		int version = file.i();
		if (version != RegionsSaveFormat.VERSION)
			throw new IOException("SOS GSG MP: Region rework can't read this save's Region rework data: format version " + version
					+ ", and this build reads version " + RegionsSaveFormat.VERSION + ". Load it with the build that saved it.");
		int length = file.i();
		if (length < 0)
			throw new IOException("SOSGSGMP-RR: bad length " + length + " of the Region rework save data");
		byte[] bytes = new byte[length];
		file.bs(bytes);
		Map<String, Object> data = RegionsSaveFormat.decode(bytes);
		RD.SLAVERY().putData((RDSlaveryData) data.get(RegionsSaveFormat.SLAVERY));
		RD.RECIPES().putData((RDRecipeData) data.get(RegionsSaveFormat.RECIPES));
		RD.DEFICITS().putData((RDDeficitData) data.get(RegionsSaveFormat.DEFICITS));
		RD.UPDATER().getShipper().putData((ShipperData) data.get(RegionsSaveFormat.SHIPPER));
		RD.OPTIONAL_CONSUMPTION().putData((RDOptionalConsumptionData) data.get(RegionsSaveFormat.OPTIONAL_CONSUMPTION));
		RD.UPGRADES().putData((RDUpgradesData) data.get(RegionsSaveFormat.UPGRADES));
		RD.LOGISTICS().putData((RDLogisticsData) data.get(RegionsSaveFormat.LOGISTICS));
		resetCaches();
	}

	/**
	 * Every system empty. The engine calls it as a game is made (inside FACTIONS' constructor, after WORLD's: RD is the
	 * new game's, every system of it just made empty, and its updater, made when the game is initialised, not there yet)
	 * and before a world-only load (the running game's RD, whole).
	 */
	@Override
	public void reset() {
		resetCaches();
		if (RD.self == null || RD.UPDATER() == null)
			return; // a game being made: its systems are new and empty
		RD.SLAVERY().putData(null);
		RD.RECIPES().putData(null);
		RD.DEFICITS().putData(null);
		RD.UPDATER().getShipper().putData(null);
		RD.OPTIONAL_CONSUMPTION().putData(null);
		RD.UPGRADES().putData(null);
		RD.LOGISTICS().putData(null);
		LOG.ln("SOSGSGMP-RR: Region rework's world state reset");
	}

	@Override
	public long hash(long h) {
		h = RD.DEFICITS().hash(h, MIX);
		h = RD.LOGISTICS().hash(h, MIX);
		h = RD.SLAVERY().hash(h, MIX);
		h = RD.RECIPES().hash(h, MIX);
		Shipper shipper = RD.UPDATER().getShipper();
		h = shipper.hash(h, MIX);
		h = RD.OPTIONAL_CONSUMPTION().hash(h, MIX);
		return RD.UPGRADES().hash(h, MIX);
	}

	/** Region rework's caches of values from the map's fixed data (region terrain, races, blueprints): built again on use. */
	private static void resetCaches() {
		RacePreferenceCache.Reset();
		ProspectCache.Reset();
	}
}
