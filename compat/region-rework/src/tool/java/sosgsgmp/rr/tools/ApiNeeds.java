package sosgsgmp.rr.tools;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * Lists what the compat's classes use of SOSDET's and SOS GSG MP's jars (their own classes and the game classes they
 * patch): one line per class, method or field, "C owner", "M owner name descriptor" or "F owner name descriptor". The
 * compat checks at start that each is there (sosgsgmp.rr.RrApi), so a SOSDET or SOS GSG MP build it wasn't made with
 * shows a notice instead of a NoSuchMethodError later. Arguments: the output file, the SOSDET jar, the SOS GSG MP jar,
 * then the compat's class folders.
 */
public final class ApiNeeds {

	private static final Pattern REF = Pattern.compile("// (Method|InterfaceMethod|Field|class) ([^\\s\"\\[][^\\s]*)$");

	private ApiNeeds() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length < 4)
			throw new IllegalArgumentException("SOSGSGMP-RR: ApiNeeds <out> <SOSDET jar> <SOSGSGMP jar> <class dirs...>");
		Set<String> provided = new TreeSet<>();
		provided.addAll(classesIn(Path.of(args[1])));
		provided.addAll(classesIn(Path.of(args[2])));
		List<Path> dirs = new ArrayList<>();
		for (int i = 3; i < args.length; i++)
			dirs.add(Path.of(args[i]));
		Merge.write(Path.of(args[0]), String.join("\n", needs(dirs, provided)) + "\n");
	}

	/** The needs of the classes under dirs on the classes in provided (internal names), except their own classes. */
	static Set<String> needs(List<Path> dirs, Set<String> provided) throws IOException {
		Set<String> own = new TreeSet<>();
		List<String> files = new ArrayList<>();
		for (Path dir : dirs) {
			if (!Files.isDirectory(dir))
				continue;
			try (Stream<Path> walk = Files.walk(dir)) {
				for (Path p : walk.filter(f -> f.toString().endsWith(".class")).toList()) {
					String name = dir.relativize(p).toString().replace('\\', '/');
					own.add(name.substring(0, name.length() - ".class".length()));
					files.add(p.toAbsolutePath().toString());
				}
			}
		}
		Set<String> needs = new TreeSet<>();
		for (String ref : refs(files)) {
			String owner = ref.split(" ")[1];
			if (provided.contains(owner) && !own.contains(owner))
				needs.add(ref);
		}
		return needs;
	}

	/**
	 * Every class, method and field the given classes refer to, as needs lines ("C owner", "M owner name descriptor",
	 * "F owner name descriptor"); a member of the referring class itself is left out. The arguments are javap's: class
	 * files, or "-cp", a jar and class names.
	 */
	static Set<String> refs(List<String> javapArgs) {
		Set<String> refs = new TreeSet<>();
		List<String> args = new ArrayList<>(List.of("-c", "-p"));
		args.addAll(javapArgs);
		for (String line : javap(args).split("\\R")) {
			Matcher m = REF.matcher(line.strip());
			if (!m.find())
				continue;
			String ref = m.group(2);
			if (m.group(1).equals("class")) {
				refs.add("C " + ref);
				continue;
			}
			int dot = ref.indexOf('.');
			int colon = ref.indexOf(':');
			if (dot < 0 || colon < dot)
				continue; // a member of the class itself: javap leaves the owner out
			refs.add((m.group(1).equals("Field") ? "F " : "M ") + ref.substring(0, dot) + " " + ref.substring(dot + 1, colon).replace("\"", "")
					+ " " + ref.substring(colon + 1));
		}
		return refs;
	}

	static String javap(List<String> args) {
		ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow(() -> new IllegalStateException("SOSGSGMP-RR: no javap in this JDK"));
		StringWriter out = new StringWriter();
		StringWriter err = new StringWriter();
		int code = javap.run(new PrintWriter(out), new PrintWriter(err), args.toArray(new String[0]));
		if (code != 0)
			throw new IllegalStateException("SOSGSGMP-RR: javap failed: " + err);
		return out.toString();
	}

	static Set<String> classesIn(Path jar) throws IOException {
		Set<String> names = new TreeSet<>();
		try (ZipFile zip = new ZipFile(jar.toFile(), StandardCharsets.UTF_8)) {
			zip.stream().map(e -> e.getName()).filter(n -> n.endsWith(".class"))
					.forEach(n -> names.add(n.substring(0, n.length() - ".class".length())));
		}
		return names;
	}
}
