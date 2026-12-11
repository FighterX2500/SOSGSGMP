package sosgsgmp.rr;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/**
 * SOS GSG MP: Region rework's start-up rules, as plain Java: from what {@link RrStartup} found, the notice to stop the
 * game with, or null when all is well. The compat must run on game 0.71.94 with SOSDET and SOS GSG MP enabled, listed
 * first, so that every class of its jar is the one the game loads (ADR region-rework-compat).
 */
final class RrChecks {

	static final String GAME_VERSION = "0.71.94";
	static final String ORDER = "1. SOS GSG MP: Region rework\n2. SOSDET\n3. SOS GSG MP";

	private RrChecks() {
	}

	/** Where the game took one of the compat jar's classes from: a jar file name, or null with the reason it failed. */
	record Origin(String className, String jar, String failure) {
	}

	/**
	 * The notice, or null. gameVersion is the running game's; engine and mod say whether SOSDET's and SOS GSG MP's
	 * classes are there; ownJar is the compat jar's file name; origins covers every class in it; missingApi lists what
	 * the compat uses of SOSDET and SOS GSG MP that isn't there; mergedDifference is the first difference between the
	 * classes the compat merged from SOSDET and SOS GSG MP and the enabled mods' own ({@link MergedPins}), or null.
	 */
	static String problem(String gameVersion, boolean engine, boolean mod, String ownJar, List<Origin> origins, List<String> missingApi,
			String mergedDifference) {
		if (!GAME_VERSION.equals(gameVersion))
			return "SOS GSG MP: Region rework is made for Songs of Syx " + GAME_VERSION + ", and this game is " + gameVersion
					+ ".\n\nDisable SOS GSG MP: Region rework, or play it on game " + GAME_VERSION + ".";
		if (!engine || !mod)
			return "SOS GSG MP: Region rework needs " + (engine ? "SOS GSG MP" : mod ? "SOSDET" : "SOSDET and SOS GSG MP")
					+ ", and it isn't enabled.\n\nEnable the three mods in the game's launcher, in this order:\n" + ORDER;
		for (Origin origin : origins) {
			if (origin.failure() != null)
				return "SOS GSG MP: Region rework can't load its class " + origin.className() + ": " + origin.failure()
						+ "\n\nEnable the three mods in the game's launcher, in this order:\n" + ORDER;
			if (!ownJar.equals(origin.jar()))
				return "SOS GSG MP: Region rework must come first in the game's launcher, before SOSDET and SOS GSG MP.\n\n"
						+ "The game took " + origin.className() + " from " + shortName(origin.jar()) + ", a mod listed before it. "
						+ "Put the mods in this order:\n" + ORDER + "\n\nIf Region rework itself is enabled, list it after "
						+ "these three, or disable it: SOS GSG MP: Region rework carries its own copy.";
		}
		if (!missingApi.isEmpty())
			return "SOS GSG MP: Region rework doesn't match the SOSDET or SOS GSG MP that is enabled: "
					+ (missingApi.size() == 1 ? "" : missingApi.size() + " parts are missing, among them ") + missingApi.get(0)
					+ ".\n\nUpdate the three mods together.";
		if (mergedDifference != null)
			return "SOS GSG MP: Region rework was built for another build of SOSDET or SOS GSG MP: " + mergedDifference
					+ ".\n\nIt carries its own copies of game classes those mods change, merged with Region rework's, so it must be "
					+ "rebuilt with the SOSDET and SOS GSG MP that are enabled. Update the three mods together.";
		return null;
	}

	/** A jar's location (a URI) as its last four path parts, enough to name the mod: SOSDET/V71/script/SOSDET.jar. */
	static String shortName(String location) {
		String path;
		try {
			path = URI.create(location).getPath();
		} catch (IllegalArgumentException e) {
			return location;
		}
		if (path == null)
			return location;
		String[] parts = path.split("/");
		return String.join("/", Arrays.copyOfRange(parts, Math.max(0, parts.length - 4), parts.length));
	}
}
