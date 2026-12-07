package sosgsgmp.rr.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The compat jar's content check (AGENTS.md packaging rule). */
public class JarCheckTest {

	private static final Set<String> SOURCES = Set.of("world/region/RD.java");

	@TempDir
	Path tmp;

	private Path jar(String... entries) throws IOException {
		Path jar = tmp.resolve("test.jar");
		try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
			for (String e : entries) {
				zip.putNextEntry(new ZipEntry(e));
				zip.closeEntry();
			}
		}
		return jar;
	}

	private static final String[] GOOD = { "META-INF/MANIFEST.MF", "sosgsgmp/", "sosgsgmp/rr/", JarCheck.FIRST, "sosgsgmp/rr/RrChecks.class",
			"sosgsgmp/rr/needs.txt", JarCheck.PINS, "prplegoo/regions/RD2.class", "world/region/RD.class", "world/region/RD$1.class" };

	@Test
	void theCompatsClassesPass() throws IOException {
		assertEquals(List.of(), JarCheck.problems(jar(GOOD), SOURCES));
	}

	@Test
	void jacksonAnEngineClassOrAnotherGameClassFail() throws IOException {
		String[] entries = append(GOOD, "com/fasterxml/jackson/databind/ObjectMapper.class", "sosdet/Hooks.class", "world/region/RDOwner.class");
		assertEquals(List.of("unexpected class com/fasterxml/jackson/databind/ObjectMapper.class", "unexpected class sosdet/Hooks.class",
				"unexpected class world/region/RDOwner.class"), JarCheck.problems(jar(entries), SOURCES));
	}

	@Test
	void theStartUpCheckMustComeFirst() throws IOException {
		List<String> problems = JarCheck.problems(jar(JarCheck.PINS, "prplegoo/regions/RD2.class", JarCheck.FIRST, "world/region/RD.class"), SOURCES);
		assertEquals(List.of("the first class is prplegoo/regions/RD2.class, not " + JarCheck.FIRST), problems);
	}

	@Test
	void aMergedFileWithNoClassFails() throws IOException {
		List<String> problems = JarCheck.problems(jar(JarCheck.FIRST), Set.of("world/region/RD.java", "world/region/RDOutputs.java"));
		assertTrue(problems.contains("no class compiled from world/region/RD.java"), problems.toString());
		assertTrue(problems.contains("no class compiled from world/region/RDOutputs.java"), problems.toString());
	}

	@Test
	void theMergedClassesPinsMustBeThere() throws IOException {
		String[] entries = Arrays.stream(GOOD).filter(e -> !e.equals(JarCheck.PINS)).toArray(String[]::new);
		assertEquals(List.of("no " + JarCheck.PINS), JarCheck.problems(jar(entries), SOURCES));
	}

	@Test
	void otherFilesFail() throws IOException {
		assertEquals(List.of("unexpected file lombok/launch.txt"), JarCheck.problems(jar(append(GOOD, "lombok/launch.txt")), SOURCES));
	}

	private static String[] append(String[] a, String... more) {
		String[] out = new String[a.length + more.length];
		System.arraycopy(a, 0, out, 0, a.length);
		System.arraycopy(more, 0, out, a.length, more.length);
		return out;
	}
}
