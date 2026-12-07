package sosgsgmp.rr.tools;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The compat's merge of the game classes Region rework replaces (ADR "region-rework-compat"). For each file with a
 * patch in rr-patches/java: base = the vanilla file; ours = vanilla with the patch of SOSDET or SOS GSG MP that changes
 * it, if one does; theirs = base with Region rework's patch; all three normalised; then git merge-file, then the
 * compat's own patch for that file (compat-patches/<path>.patch, applied to the merge output, conflict markers
 * included). Region rework's own code (vendor/java) gets the compat's patch for it the same way, applied to the
 * vendored file. The build fails on a conflict left, a patch that doesn't apply, a compat patch for a file Region rework
 * neither changes nor brings, or two of our patches changing one file. Which files are shared is worked out from the
 * patches every time, never kept in a list.
 *
 * <p>Arguments: game source folder, SOSDET patches folder, SOS GSG MP patches folder, compat folder (holding
 * rr-patches/java, vendor/java and compat-patches), output folder. Writes output/src (the merged files), output/vendor
 * (Region rework's own code with the compat's patches), output/premerge (each merge before the compat patch, the base
 * for writing one) and output/shared.txt (the shared files and their owner).
 */
public final class Merge {

	private static final Pattern MARKER = Pattern.compile("(?m)^(<<<<<<< |\\|\\|\\|\\|\\|\\|\\| |=======$|>>>>>>> )");

	private Merge() {
	}

	/** A merge that can't build: the message names the file and what went wrong. */
	public static final class MergeException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		MergeException(String message) {
			super(message);
		}
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 5)
			throw new IllegalArgumentException("SOSGSGMP-RR: Merge <game src> <SOSDET patches> <mod patches> <compat dir> <out>");
		Path gameSrc = Path.of(args[0]);
		Path compat = Path.of(args[3]);
		Path out = Path.of(args[4]);
		Map<String, Path> owners = owners(List.of(Path.of(args[1]), Path.of(args[2])));
		List<String> problems = new ArrayList<>();
		String shared = mergeAll(gameSrc, owners, compat, out, problems);
		Files.writeString(out.resolve("shared.txt"), shared, StandardCharsets.UTF_8);
		if (!problems.isEmpty())
			throw new MergeException("SOSGSGMP-RR: the merge of Region rework's game classes failed:\n  " + String.join("\n  ", problems)
					+ "\nThe merge before each compat patch is in " + out.resolve("premerge") + "; see compat/region-rework/REVIEW.md.");
	}

	static String mergeAll(Path gameSrc, Map<String, Path> owners, Path compat, Path out, List<String> problems) throws IOException {
		deleteTree(out);
		Path rrPatches = compat.resolve("rr-patches/java");
		Path compatPatches = compat.resolve("compat-patches");
		Path vendor = compat.resolve("vendor/java");
		List<String> rrFiles = patchedPaths(rrPatches);
		List<String> vendored = javaFiles(vendor);
		for (String path : patchedPaths(compatPatches)) {
			if (!rrFiles.contains(path) && !vendored.contains(path))
				problems.add(path + ": a compat patch for a file Region rework neither changes nor brings");
		}
		for (String path : vendored) {
			try {
				String text = read(vendor.resolve(path));
				Path compatPatch = compatPatches.resolve(path + ".patch");
				if (Files.isRegularFile(compatPatch))
					text = applyTo(out.resolve("work/vendor"), path, text, compatPatch, null);
				write(out.resolve("vendor").resolve(path), text);
			} catch (MergeException e) {
				problems.add(e.getMessage());
			}
		}
		StringBuilder shared = new StringBuilder();
		for (String path : rrFiles) {
			try {
				Path vanilla = gameSrc.resolve(path);
				if (!Files.isRegularFile(vanilla))
					throw new MergeException(path + ": Region rework patches it, but it isn't in the game source");
				String base = Normaliser.normalise(read(vanilla));
				Path owner = owners.get(path);
				String ours = base;
				if (owner != null) {
					ours = Normaliser.normalise(applyTo(out.resolve("work/ours"), path, read(vanilla), owner, path));
					if (ours.equals(base))
						throw new MergeException(path + ": " + owner.getFileName() + " changes it, but applying it changed nothing");
					shared.append(path).append(' ').append(owner.getFileName()).append('\n');
				}
				String theirs = applyTo(out.resolve("work/theirs"), path, base, rrPatches.resolve(path + ".patch"), null);
				Path compatPatch = compatPatches.resolve(path + ".patch");
				String merged = merge(path, base, ours, theirs, Files.isRegularFile(compatPatch) ? compatPatch : null, out);
				write(out.resolve("src").resolve(path), merged);
			} catch (MergeException e) {
				problems.add(e.getMessage());
			}
		}
		return shared.toString();
	}

	/**
	 * Merges one file (all three sides already normalised) and applies its compat patch if there is one. Writes the
	 * merge before the compat patch to out/premerge/path. Throws if a conflict is left or the compat patch fails.
	 */
	static String merge(String path, String base, String ours, String theirs, Path compatPatch, Path out) throws IOException {
		Path work = out.resolve("work/merge").resolve(path);
		write(work.resolve("ours"), ours);
		write(work.resolve("base"), base);
		write(work.resolve("theirs"), theirs);
		Git.Result result = Git.mergeFile(work.resolve("ours"), work.resolve("base"), work.resolve("theirs"));
		String failure = failure(result, base.isEmpty() && ours.isEmpty() && theirs.isEmpty());
		if (failure != null)
			throw new MergeException(path + ": " + failure);
		String merged = result.output();
		write(out.resolve("premerge").resolve(path), merged);
		if (compatPatch != null)
			merged = applyTo(out.resolve("work/compat"), path, merged, compatPatch, null);
		if (MARKER.matcher(merged).find()) {
			throw new MergeException(path + ": " + (compatPatch == null ? result.code() + " conflict(s), and no compat patch resolves them"
					: "conflict markers are left after " + compatPatch.getFileName()));
		}
		return merged;
	}

	/**
	 * Why git merge-file's result is no merge, or null when it is one. Its exit code is the number of conflicts, at most
	 * 127; a negative code (Windows) or one above 127 (an error exits 255 on Linux and macOS) is a failure, and so is an
	 * empty output when the input wasn't empty.
	 */
	static String failure(Git.Result result, boolean emptyInput) {
		if (result.code() < 0 || result.code() > 127)
			return "git merge-file failed (" + result.code() + ")";
		if (result.output().isEmpty() && !emptyInput)
			return "git merge-file gave no output (" + result.code() + ")";
		return null;
	}

	/** Writes text to dir/path, applies the patch there (only to path when include is set) and returns the result. */
	private static String applyTo(Path dir, String path, String text, Path patch, String include) throws IOException {
		deleteTree(dir);
		write(dir.resolve(path), text);
		Git.Result result = Git.apply(dir, patch, include);
		if (result.code() != 0)
			throw new MergeException(path + ": " + patch.getFileName() + " doesn't apply: " + result.output().strip());
		return read(dir.resolve(path));
	}

	/** Every game file the .patch files in these folders change, with the patch that does; one patch per file. */
	static Map<String, Path> owners(List<Path> patchDirs) throws IOException {
		Map<String, Path> owners = new TreeMap<>();
		for (Path dir : patchDirs) {
			if (!Files.isDirectory(dir))
				throw new MergeException("no patches folder " + dir);
			List<Path> patches;
			try (Stream<Path> files = Files.list(dir)) {
				patches = files.filter(p -> p.getFileName().toString().endsWith(".patch")).sorted().toList();
			}
			for (Path patch : patches) {
				for (String path : touched(patch)) {
					Path before = owners.put(path, patch);
					if (before != null)
						throw new MergeException(path + " is changed by both " + before.getFileName() + " and " + patch.getFileName());
				}
			}
		}
		return owners;
	}

	/** The files a patch changes: its "+++ b/path" lines. */
	static List<String> touched(Path patch) throws IOException {
		List<String> paths = new ArrayList<>();
		for (String line : Files.readAllLines(patch, StandardCharsets.UTF_8)) {
			if (!line.startsWith("+++ "))
				continue;
			String path = line.substring(4).split("\t")[0].strip();
			if (!path.startsWith("b/"))
				throw new MergeException(patch.getFileName() + ": '" + path + "' needs an a/ b/ path relative to the game source");
			paths.add(path.substring(2));
		}
		return paths;
	}

	/** The .java files under dir, as paths relative to it, sorted; none when it doesn't exist. */
	static List<String> javaFiles(Path dir) throws IOException {
		if (!Files.isDirectory(dir))
			return List.of();
		try (Stream<Path> files = Files.walk(dir)) {
			return files.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".java"))
					.map(p -> dir.relativize(p).toString().replace('\\', '/')).sorted().toList();
		}
	}

	/** The paths the .patch files under dir stand for (dir/x/Y.java.patch is x/Y.java), sorted. */
	static List<String> patchedPaths(Path dir) throws IOException {
		if (!Files.isDirectory(dir))
			return List.of();
		try (Stream<Path> files = Files.walk(dir)) {
			return files.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".patch"))
					.map(p -> dir.relativize(p).toString().replace('\\', '/'))
					.map(p -> p.substring(0, p.length() - ".patch".length())).sorted().toList();
		}
	}

	static String read(Path file) throws IOException {
		return Files.readString(file, StandardCharsets.UTF_8);
	}

	static void write(Path file, String text) throws IOException {
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);
	}

	static void deleteTree(Path dir) throws IOException {
		if (!Files.exists(dir))
			return;
		try (Stream<Path> files = Files.walk(dir)) {
			for (Path p : files.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
				try {
					Files.delete(p);
				} catch (IOException e) {
					throw new UncheckedIOException("SOSGSGMP-RR: can't delete " + p, e);
				}
			}
		}
	}
}
