package sosgsgmp.rr.tools;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The two git commands the build uses: apply (a patch to a folder) and merge-file (a three-way merge). */
final class Git {

	private Git() {
	}

	/** The result of a git command: its exit code and its output (stdout, then stderr for apply). */
	record Result(int code, String output) {
	}

	/**
	 * Applies a patch inside dir, byte for byte (core.autocrlf off), only to the given path when include is set. Git is
	 * kept from finding the repository around dir, which would make it skip paths silently (as the root build does).
	 */
	static Result apply(Path dir, Path patch, String include) {
		List<String> command = new ArrayList<>(List.of("git", "-c", "core.autocrlf=false", "apply", "--whitespace=nowarn"));
		if (include != null)
			command.add("--include=" + include);
		command.add(patch.toAbsolutePath().toString());
		return run(dir, command, true);
	}

	/** git merge-file -p --diff3 with fixed labels: the exit code is the number of conflicts, the output the merge. */
	static Result mergeFile(Path ours, Path base, Path theirs) {
		return run(ours.getParent(), List.of("git", "merge-file", "-p", "--diff3", "-L", "ours", "-L", "base", "-L", "theirs",
				ours.toAbsolutePath().toString(), base.toAbsolutePath().toString(), theirs.toAbsolutePath().toString()), false);
	}

	private static Result run(Path dir, List<String> command, boolean mergeErrors) {
		try {
			Files.createDirectories(dir);
			ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(mergeErrors);
			builder.environment().put("GIT_CEILING_DIRECTORIES", dir.toAbsolutePath().getParent().toString());
			if (!mergeErrors)
				builder.redirectError(ProcessBuilder.Redirect.INHERIT);
			Process process = builder.start();
			String output;
			try (InputStream in = process.getInputStream()) {
				output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			}
			return new Result(process.waitFor(), output);
		} catch (IOException e) {
			throw new UncheckedIOException("SOSGSGMP-RR: can't run " + String.join(" ", command), e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("SOSGSGMP-RR: interrupted while running git", e);
		}
	}
}
