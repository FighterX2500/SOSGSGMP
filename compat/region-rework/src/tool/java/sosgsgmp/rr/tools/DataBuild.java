package sosgsgmp.rr.tools;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Rebuilds Region rework's changed copies of the game's data files: each patch in rr-patches/data applied to the
 * vanilla file from the game's base/data.zip, line ends made LF (as tools/vendor.py made the patch). Arguments: the
 * game's data.zip, the rr-patches/data folder, the output folder (its assets tree).
 */
public final class DataBuild {

	private DataBuild() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length != 3)
			throw new IllegalArgumentException("SOSGSGMP-RR: DataBuild <data.zip> <rr-patches/data> <out>");
		Path patches = Path.of(args[1]);
		Path out = Path.of(args[2]);
		Merge.deleteTree(out);
		List<String> problems = new ArrayList<>();
		try (ZipFile zip = new ZipFile(args[0])) {
			for (String path : Merge.patchedPaths(patches)) {
				ZipEntry entry = zip.getEntry("data/" + path);
				if (entry == null) {
					problems.add(path + ": no such file in the game's data");
					continue;
				}
				String vanilla;
				try (InputStream in = zip.getInputStream(entry)) {
					vanilla = lf(new String(in.readAllBytes(), StandardCharsets.UTF_8));
				}
				Merge.write(out.resolve(path), vanilla);
				Git.Result result = Git.apply(out, patches.resolve(path + ".patch"), null);
				if (result.code() != 0)
					problems.add(path + ": its patch doesn't apply: " + result.output().strip());
			}
		}
		if (!problems.isEmpty())
			throw new Merge.MergeException("SOSGSGMP-RR: Region rework's data patches failed:\n  " + String.join("\n  ", problems));
	}

	/** LF line ends and a final newline, as tools/vendor.py's lf(). */
	static String lf(String text) {
		String out = text.replace("\r\n", "\n");
		return out.isEmpty() || out.endsWith("\n") ? out : out + "\n";
	}
}
