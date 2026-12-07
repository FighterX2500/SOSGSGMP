package sosgsgmp.rr.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The check that a merged class keeps what the engine's other classes use of it: a planted engine jar whose user
 * class calls a method and a field of its copy of a game class, and a merged copy that dropped them.
 */
public class KeptMembersTest {

	private static final String ENGINE_COPY = "package g; public class Part { public int kept; public int dropped; "
			+ "public Part() {} public void keep() {} public void drop(int x) {} public static class Named {} }";
	private static final String USER = "package e; public class User { void use(g.Part p) { p.keep(); p.drop(1); p.kept++; p.dropped++; "
			+ "new g.Part.Named(); new g.Part(); } }";

	@TempDir
	Path tmp;

	@Test
	void whatTheEngineUsesMustStay() throws IOException {
		Path engineJar = jar("engine", ENGINE_COPY, USER);
		Path gameJar = jar("game", "package g; public class Part { }");
		Path merged = compile("merged", "package g; public class Part { public int kept; public Part() {} public void keep() {} public void extra() {} }");
		List<String> problems = KeptMembers.problems(merged, List.of(engineJar), gameJar);
		assertEquals(List.of("engine.jar uses g/Part$Named, which the merged g/Part no longer has",
				"engine.jar uses g/Part.dropped:I, which the merged class no longer has",
				"engine.jar uses g/Part.drop(I)V, which the merged class no longer has"), problems);
	}

	@Test
	void aMergedClassWithEverythingPasses() throws IOException {
		Path engineJar = jar("engine", ENGINE_COPY, USER);
		Path gameJar = jar("game", "package g; public class Part { }");
		Path merged = compile("merged", ENGINE_COPY.replace("public Part() {}", "public Part() {} public void regionRework() {}"));
		assertTrue(KeptMembers.problems(merged, List.of(engineJar), gameJar).isEmpty());
	}

	private Path compile(String name, String... sources) throws IOException {
		Path src = Files.createDirectories(tmp.resolve(name + "-src"));
		Path out = Files.createDirectories(tmp.resolve(name));
		List<String> args = new ArrayList<>(List.of("-d", out.toString()));
		for (String source : sources) {
			String pkg = source.substring("package ".length(), source.indexOf(';'));
			String cls = source.split("public class ")[1].split(" ")[0];
			Path file = Files.createDirectories(src.resolve(pkg)).resolve(cls + ".java");
			Files.writeString(file, source);
			args.add(file.toString());
		}
		JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
		assertEquals(0, javac.run(null, null, null, args.toArray(new String[0])));
		return out;
	}

	private Path jar(String name, String... sources) throws IOException {
		Path classes = compile(name, sources);
		Path jar = tmp.resolve(name + ".jar");
		try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out);
				Stream<Path> files = Files.walk(classes)) {
			for (Path p : files.filter(Files::isRegularFile).toList()) {
				zip.putNextEntry(new ZipEntry(classes.relativize(p).toString().replace('\\', '/')));
				zip.write(Files.readAllBytes(p));
				zip.closeEntry();
			}
		}
		return jar;
	}
}
