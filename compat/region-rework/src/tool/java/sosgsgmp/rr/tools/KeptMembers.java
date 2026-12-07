package sosgsgmp.rr.tools;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks that the compat's classes still have what SOSDET's and SOS GSG MP's classes use of them. The compat's merged
 * classes replace the engine's and the mod's patched copies at run time, while the engine's and the mod's other
 * classes stay as compiled against those copies; a method, field or named class one of them calls that the merged
 * class dropped would be a NoSuchMethodError in the game (plan section 3). The compiler can't see this; this check does,
 * from the class files: every such use must be declared by the compat's class when the copy it replaces declared it.
 * Arguments: the compat's merged classes folder, the SOSDET jar, the SOS GSG MP jar, the game jar.
 */
public final class KeptMembers {

	private static final Pattern CLASS_LINE = Pattern.compile("^(?:[\\w$]+ )*(?:class|interface|enum) ([\\w.$]+)");

	private KeptMembers() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 4)
			throw new IllegalArgumentException("SOSGSGMP-RR: KeptMembers <merged classes> <SOSDET jar> <SOSGSGMP jar> <game jar>");
		List<String> problems = problems(Path.of(args[0]), List.of(Path.of(args[1]), Path.of(args[2])), Path.of(args[3]));
		if (!problems.isEmpty())
			throw new IllegalStateException("SOSGSGMP-RR: the merged classes lose what SOSDET or SOS GSG MP uses:\n  " + String.join("\n  ", problems));
	}

	static List<String> problems(Path merged, List<Path> users, Path gameJar) throws IOException {
		Set<String> compat = new TreeSet<>();
		for (String file : walk(merged))
			compat.add(file);
		List<String> problems = new ArrayList<>();
		for (Path jar : users) {
			List<String> classes = new ArrayList<>();
			for (String c : ApiNeeds.classesIn(jar))
				if (!compat.contains(c))
					classes.add(c.replace('/', '.'));
			Set<String> used = new TreeSet<>();
			for (String ref : ApiNeeds.refs(withCp(jar.toString(), classes))) {
				String owner = ref.split(" ")[1];
				if (compat.contains(owner) || (ref.startsWith("C ") && compat.contains(outer(owner))))
					used.add(ref);
			}
			// The copies the compat's classes replace: this jar's, else the game's.
			Set<String> owners = new TreeSet<>();
			for (String ref : used)
				owners.add(ref.split(" ")[1]);
			Set<String> kept = new TreeSet<>(owners);
			kept.retainAll(compat);
			Map<String, Set<String>> now = declared(merged.toString(), kept);
			Set<String> existed = new TreeSet<>(ApiNeeds.classesIn(jar));
			existed.addAll(ApiNeeds.classesIn(gameJar));
			existed.retainAll(owners);
			Map<String, Set<String>> before = declared(jar + java.io.File.pathSeparator + gameJar, existed);
			for (String ref : used) {
				String[] p = ref.split(" ");
				if (p[0].equals("C")) {
					if (!compat.contains(p[1]))
						problems.add(jar.getFileName() + " uses " + p[1] + ", which the merged " + outer(p[1]) + " no longer has");
					continue;
				}
				String member = p[2] + " " + p[3];
				Set<String> was = before.getOrDefault(p[1], Set.of());
				if (was.contains(member) && !now.getOrDefault(p[1], Set.of()).contains(member))
					problems.add(jar.getFileName() + " uses " + p[1] + "." + p[2] + (p[0].equals("F") ? ":" : "") + p[3] + ", which the merged class no longer has");
			}
		}
		return problems;
	}

	/** The non-private members each class declares, as "name descriptor" (constructors as &lt;init&gt;). */
	static Map<String, Set<String>> declared(String classpath, Set<String> classes) {
		Map<String, Set<String>> members = new TreeMap<>();
		if (classes.isEmpty())
			return members;
		List<String> names = new ArrayList<>();
		for (String c : classes)
			names.add(c.replace('/', '.'));
		String[] lines = ApiNeeds.javap(withPrefix(List.of("-p", "-s", "-cp", classpath), names)).split("\\R");
		String current = null;
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].strip();
			Matcher c = CLASS_LINE.matcher(line);
			if (c.find() && line.endsWith("{")) {
				current = c.group(1).replace('.', '/');
				members.put(current, new TreeSet<>());
				continue;
			}
			if (current == null || !line.startsWith("descriptor: ") || i == 0)
				continue;
			String decl = lines[i - 1].strip();
			if (decl.startsWith("private ") || decl.startsWith("static {}"))
				continue;
			int paren = decl.indexOf('(');
			String name;
			if (paren >= 0) {
				String head = decl.substring(0, paren);
				name = head.substring(head.lastIndexOf(' ') + 1);
				if (name.equals(current.replace('/', '.')))
					name = "<init>";
			} else {
				String head = decl.endsWith(";") ? decl.substring(0, decl.length() - 1) : decl;
				name = head.substring(head.lastIndexOf(' ') + 1);
			}
			members.get(current).add(name + " " + line.substring("descriptor: ".length()));
		}
		return members;
	}

	private static String outer(String name) {
		int dollar = name.indexOf('$');
		return dollar < 0 ? name : name.substring(0, dollar);
	}

	private static List<String> withCp(String cp, List<String> names) {
		return withPrefix(List.of("-cp", cp), names);
	}

	private static List<String> withPrefix(List<String> prefix, List<String> names) {
		List<String> args = new ArrayList<>(prefix);
		args.addAll(names);
		return args;
	}

	private static List<String> walk(Path dir) throws IOException {
		List<String> names = new ArrayList<>();
		try (var files = java.nio.file.Files.walk(dir)) {
			for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
				String n = dir.relativize(p).toString().replace('\\', '/');
				names.add(n.substring(0, n.length() - ".class".length()));
			}
		}
		return names;
	}
}
