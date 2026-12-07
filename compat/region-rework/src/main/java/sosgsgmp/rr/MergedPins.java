package sosgsgmp.rr;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * What the compat merged from SOSDET's and SOS GSG MP's side (ADR region-rework-compat): the compat jar carries its own
 * copies of the game classes Region rework and SOSDET or SOS GSG MP both change, and shadows theirs. The build records
 * (its PinMerged tool, the jar's {@link #RESOURCE}) the SHA-256 of each of those classes' files (the class and its inner
 * classes) as they are in the SOSDET or SOS GSG MP jar it was built with; at start {@link RrStartup} reads the same
 * classes from the running jars, and any difference means the compat runs merged code of another build. One line per
 * class file: "jar entry sha256", jar {@link #SOSDET} or {@link #SOSGSGMP}, entry as in the jar
 * (world/region/RD$1.class). Plain Java, no state.
 */
public final class MergedPins {

	public static final String RESOURCE = "sosgsgmp/rr/merged.txt";
	public static final String SOSDET = "SOSDET";
	public static final String SOSGSGMP = "SOSGSGMP";

	private MergedPins() {
	}

	/**
	 * The pins of the given classes (outer classes as internal names, world/region/RD) in a jar: one line for each of
	 * their class files there, sorted by entry.
	 */
	public static List<String> pins(ZipFile jar, String jarName, Collection<String> classes) throws IOException {
		Set<String> wanted = new TreeSet<>(classes);
		Map<String, String> lines = new TreeMap<>();
		for (ZipEntry entry : jar.stream().toList()) {
			String name = entry.getName();
			if (entry.isDirectory() || !name.endsWith(".class") || !wanted.contains(outer(name)))
				continue;
			try (InputStream in = jar.getInputStream(entry)) {
				lines.put(name, jarName + " " + name + " " + sha256(in.readAllBytes()));
			}
		}
		return new ArrayList<>(lines.values());
	}

	/** The classes the pins cover, by jar: jar name to outer classes (internal names). */
	public static Map<String, Set<String>> classes(List<String> pins) {
		Map<String, Set<String>> classes = new TreeMap<>();
		for (String pin : pins) {
			if (pin.isBlank())
				continue;
			String[] parts = parts(pin);
			classes.computeIfAbsent(parts[0], k -> new TreeSet<>()).add(outer(parts[1]));
		}
		return classes;
	}

	/**
	 * The first difference between the pins the build recorded and those of the running jars, in a readable form naming
	 * the class, or null when they are the same. Blank lines are ignored.
	 */
	static String difference(List<String> recorded, List<String> running) {
		Map<String, String> was = byEntry(recorded);
		Map<String, String> is = byEntry(running);
		Set<String> keys = new TreeSet<>(was.keySet());
		keys.addAll(is.keySet());
		for (String key : keys) {
			String jar = key.substring(0, key.indexOf(' '));
			String name = className(key.substring(key.indexOf(' ') + 1));
			String before = was.get(key);
			String now = is.get(key);
			if (now == null)
				return name + " is no longer in " + jar;
			if (before == null)
				return name + " in " + jar + " is new";
			if (!before.equals(now))
				return name + " in " + jar + " has changed";
		}
		return null;
	}

	/** The outer class of a class file entry: world/region/RD$1$2.class is world/region/RD. */
	static String outer(String entry) {
		String name = entry.substring(0, entry.length() - ".class".length());
		int dollar = name.lastIndexOf('/') + 1;
		dollar = name.indexOf('$', dollar);
		return dollar < 0 ? name : name.substring(0, dollar);
	}

	private static Map<String, String> byEntry(List<String> pins) {
		Map<String, String> map = new TreeMap<>();
		for (String pin : pins) {
			if (pin.isBlank())
				continue;
			String[] parts = parts(pin);
			map.put(parts[0] + " " + parts[1], parts[2]);
		}
		return map;
	}

	private static String[] parts(String pin) {
		String[] parts = pin.strip().split(" ");
		if (parts.length != 3 || !parts[1].endsWith(".class"))
			throw new IllegalArgumentException("SOSGSGMP-RR: bad merged class pin '" + pin + "'");
		return parts;
	}

	private static String className(String entry) {
		return entry.substring(0, entry.length() - ".class".length()).replace('/', '.');
	}

	private static String sha256(byte[] bytes) {
		try {
			StringBuilder hex = new StringBuilder();
			for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
				hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
			return hex.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SOSGSGMP-RR: no SHA-256 in this Java", e);
		}
	}
}
