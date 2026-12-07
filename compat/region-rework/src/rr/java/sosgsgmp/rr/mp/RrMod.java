package sosgsgmp.rr.mp;

import prplegoo.regions.buildings.supply.SupplyCommands;

/**
 * What SOS GSG MP: Region rework registers with the engine's API for other mods (sosdet.ext, engine ADR 0006), all
 * under the key prefix {@link RrCommands#MOD}. Called from the compat's script constructor (Region rework's
 * RegionsPersistence), which the game runs when it scans the mods' jars, before any game.
 *
 * <p>Each registration is a {@code static final} field of its class, made by the class's initialiser: process-lifetime
 * configuration, the engine's registry's own (it never holds a game's state), made once per class loader. The game
 * constructs the script again on a later scan; touching the classes again then does nothing. A class loader that loads
 * them anew registers the same keys again, which the engine takes as the newest objects.
 */
public final class RrMod {

	private RrMod() {
	}

	public static void register() {
		RrCommands.register();
		SupplyCommands.register();
		RrSupply.register();
		RrSection.register();
		RrTestDriver.register(); // its command only; the driver runs only with SOSGSGMP_RR_TEST=1
	}
}
