package sosgsgmp.rr.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipFile;

import sosgsgmp.rr.MergedPins;

/**
 * Records what the merge took from SOSDET's and SOS GSG MP's side (sosgsgmp.rr.MergedPins): for each shared file in the
 * merge's shared.txt ("path patch"), the SHA-256 of its class files in the jar of the mod whose patch changes it. The
 * compat checks at start that the enabled SOSDET and SOS GSG MP hold the same, so a compat not rebuilt with them
 * stops the game instead of running their older code. Arguments: the output file, shared.txt, the SOSDET patches
 * folder, the SOSDET jar, the SOS GSG MP patches folder, the SOS GSG MP jar.
 */
public final class PinMerged {

	private PinMerged() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 6)
			throw new IllegalArgumentException("SOSGSGMP-RR: PinMerged <out> <shared.txt> <SOSDET patches> <SOSDET jar> <SOSGSGMP patches> <SOSGSGMP jar>");
		List<String> pins = pins(Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8), Path.of(args[2]), Path.of(args[3]),
				Path.of(args[4]), Path.of(args[5]));
		Merge.write(Path.of(args[0]), String.join("\n", pins) + "\n");
	}

	/** The pins of the shared classes, SOSDET's first; each shared file must have class files in its owner's jar. */
	static List<String> pins(List<String> shared, Path enginePatches, Path engineJar, Path modPatches, Path modJar) throws IOException {
		Map<String, Set<String>> classes = new TreeMap<>();
		for (String line : shared) {
			if (line.isBlank())
				continue;
			String[] parts = line.strip().split(" ");
			if (parts.length != 2 || !parts[0].endsWith(".java"))
				throw new IllegalArgumentException("SOSGSGMP-RR: bad shared.txt line '" + line + "'");
			boolean engine = Files.isRegularFile(enginePatches.resolve(parts[1]));
			boolean mod = Files.isRegularFile(modPatches.resolve(parts[1]));
			if (engine == mod)
				throw new IllegalStateException("SOSGSGMP-RR: " + parts[0] + "'s patch " + parts[1] + " is in "
						+ (engine ? "both SOSDET's and SOS GSG MP's" : "neither SOSDET's nor SOS GSG MP's") + " patches");
			classes.computeIfAbsent(engine ? MergedPins.SOSDET : MergedPins.SOSGSGMP, k -> new TreeSet<>())
					.add(parts[0].substring(0, parts[0].length() - ".java".length()));
		}
		List<String> pins = new ArrayList<>();
		pins.addAll(pinsIn(engineJar, MergedPins.SOSDET, classes.getOrDefault(MergedPins.SOSDET, Set.of())));
		pins.addAll(pinsIn(modJar, MergedPins.SOSGSGMP, classes.getOrDefault(MergedPins.SOSGSGMP, Set.of())));
		return pins;
	}

	private static List<String> pinsIn(Path jar, String jarName, Set<String> classes) throws IOException {
		if (classes.isEmpty())
			return List.of();
		List<String> pins;
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			pins = MergedPins.pins(zip, jarName, classes);
		}
		Set<String> found = MergedPins.classes(pins).getOrDefault(jarName, Set.of());
		for (String c : classes)
			if (!found.contains(c))
				throw new IllegalStateException("SOSGSGMP-RR: " + jar + " has no class " + c + ", which its patches change");
		return pins;
	}
}
