package sosgsgmp.rr.tools;

/**
 * The whitespace form every side of the three-way merge is put in first, so that Region rework's reformatted copies
 * (spaces, not the game's tabs) merge with the engine's patched files line by line. The same rules as
 * tools/vendor.py's normalise(): LF line ends; leading tabs expanded to 4-column stops; trailing blanks stripped; a
 * blank line left empty; one final newline. The two must agree, or the vendored patches stop applying to the base.
 */
public final class Normaliser {

	private Normaliser() {
	}

	public static String normalise(String text) {
		String[] lines = text.replace("\r\n", "\n").split("\n", -1);
		StringBuilder out = new StringBuilder(text.length() + 16);
		for (int l = 0; l < lines.length; l++) {
			if (l > 0)
				out.append('\n');
			String line = stripTrailing(lines[l]);
			int i = 0;
			int width = 0;
			while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
				width = line.charAt(i) == '\t' ? (width / 4 + 1) * 4 : width + 1;
				i++;
			}
			out.append(" ".repeat(width)).append(line, i, line.length());
		}
		if (out.length() == 0 || out.charAt(out.length() - 1) != '\n')
			out.append('\n');
		return out.toString();
	}

	/** Strips the characters Python's rstrip(" \t\f\v\r") strips, and no others. */
	private static String stripTrailing(String line) {
		int end = line.length();
		while (end > 0 && " \t\f\u000B\r".indexOf(line.charAt(end - 1)) >= 0)
			end--;
		return line.substring(0, end);
	}
}
