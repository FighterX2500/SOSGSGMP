package sosgsgmp.rr.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Checks the compat's script jar (AGENTS.md packaging rule): only the compat's own classes (sosgsgmp/rr), Region
 * rework's (prplegoo) and the classes compiled from the merged and vendored game-package files; no Jackson, no Lombok,
 * no SOSDET or SOS GSG MP class, no other game class; every merged file compiled; the start-up check the jar's first
 * class, so the game's script scan runs it before any other; the merged classes' pins there. Arguments: the jar, then a file listing the game-package
 * sources compiled into it (one path per line, e.g. world/region/RD.java).
 */
public final class JarCheck {

	static final String FIRST = "sosgsgmp/rr/RrStartup.class";
	static final String PINS = "sosgsgmp/rr/merged.txt";
	private static final Set<String> FILES = Set.of("META-INF/MANIFEST.MF", "sosgsgmp/rr/needs.txt", PINS);

	private JarCheck() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 2)
			throw new IllegalArgumentException("SOSGSGMP-RR: JarCheck <jar> <game sources list>");
		Set<String> sources = new TreeSet<>();
		for (String line : Files.readAllLines(Path.of(args[1])))
			if (!line.isBlank())
				sources.add(line.strip());
		List<String> problems = problems(Path.of(args[0]), sources);
		if (!problems.isEmpty())
			throw new IllegalStateException("SOSGSGMP-RR: the jar " + args[0] + " is wrong:\n  " + String.join("\n  ", problems));
	}

	/** What is wrong with the jar; empty when nothing is. */
	static List<String> problems(Path jar, Set<String> gameSources) throws IOException {
		Set<String> outers = new TreeSet<>();
		for (String s : gameSources)
			outers.add(s.substring(0, s.length() - ".java".length()));
		List<String> problems = new ArrayList<>();
		Set<String> seen = new TreeSet<>();
		String first = null;
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			if (zip.getEntry(PINS) == null)
				problems.add("no " + PINS);
			for (ZipEntry entry : zip.stream().toList()) {
				String name = entry.getName();
				if (entry.isDirectory() || FILES.contains(name))
					continue;
				if (!name.endsWith(".class")) {
					problems.add("unexpected file " + name);
					continue;
				}
				if (first == null)
					first = name;
				if (name.startsWith("sosgsgmp/rr/") || name.startsWith("prplegoo/"))
					continue;
				String outer = name.substring(0, name.length() - ".class".length());
				int dollar = outer.indexOf('$');
				if (dollar >= 0)
					outer = outer.substring(0, dollar);
				if (outers.contains(outer))
					seen.add(outer);
				else
					problems.add("unexpected class " + name);
			}
		}
		if (!FIRST.equals(first))
			problems.add("the first class is " + first + ", not " + FIRST);
		for (String outer : outers)
			if (!seen.contains(outer))
				problems.add("no class compiled from " + outer + ".java");
		return problems;
	}
}
