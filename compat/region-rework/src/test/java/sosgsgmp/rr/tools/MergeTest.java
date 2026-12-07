package sosgsgmp.rr.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The compat build's merge: a conflict stops it, a compat patch can resolve one, and the rules on patches hold. */
public class MergeTest {

	private static final String PATH = "demo/Demo.java";

	@TempDir
	Path tmp;

	private static String fixture(String name) throws IOException {
		try (InputStream in = MergeTest.class.getResourceAsStream("/planted-conflict/" + name)) {
			return Normaliser.normalise(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private Path resolvePatch() throws IOException {
		Path patch = tmp.resolve("resolve.patch");
		try (InputStream in = MergeTest.class.getResourceAsStream("/planted-conflict/resolve.patch")) {
			Files.write(patch, in.readAllBytes());
		}
		return patch;
	}

	@Test
	void aPlantedConflictStopsTheMerge() throws IOException {
		Merge.MergeException e = assertThrows(Merge.MergeException.class,
				() -> Merge.merge(PATH, fixture("base"), fixture("ours"), fixture("theirs"), null, tmp.resolve("out")));
		assertTrue(e.getMessage().contains(PATH) && e.getMessage().contains("1 conflict(s)"), e.getMessage());
		String premerge = Files.readString(tmp.resolve("out/premerge").resolve(PATH));
		assertTrue(premerge.contains("<<<<<<< ours") && premerge.contains("||||||| base") && premerge.contains(">>>>>>> theirs"), premerge);
	}

	@Test
	void aCompatPatchResolvesTheConflict() throws IOException {
		String merged = Merge.merge(PATH, fixture("base"), fixture("ours"), fixture("theirs"), resolvePatch(), tmp.resolve("out"));
		assertEquals(fixture("ours"), merged);
	}

	@Test
	void aCompatPatchThatLeavesMarkersStopsTheMerge() throws IOException {
		Path patch = tmp.resolve("noop.patch");
		Files.writeString(patch, "--- a/demo/Demo.java\n+++ b/demo/Demo.java\n@@ -1,3 +1,3 @@\n-package demo;\n+package demo2;\n \n class Demo {\n");
		Merge.MergeException e = assertThrows(Merge.MergeException.class,
				() -> Merge.merge(PATH, fixture("base"), fixture("ours"), fixture("theirs"), patch, tmp.resolve("out")));
		assertTrue(e.getMessage().contains("conflict markers are left"), e.getMessage());
	}

	@Test
	void aCompatPatchThatDoesNotApplyStopsTheMerge() throws IOException {
		Path patch = tmp.resolve("stale.patch");
		Files.writeString(patch, "--- a/demo/Demo.java\n+++ b/demo/Demo.java\n@@ -1,1 +1,1 @@\n-package elsewhere;\n+package demo;\n");
		Merge.MergeException e = assertThrows(Merge.MergeException.class,
				() -> Merge.merge(PATH, fixture("base"), fixture("ours"), fixture("theirs"), patch, tmp.resolve("out")));
		assertTrue(e.getMessage().contains("doesn't apply"), e.getMessage());
	}

	@Test
	void changesOnDifferentLinesMergeCleanly() throws IOException {
		String base = fixture("base");
		String ours = base.replace("int timer = 1;", "int timer = 2;");
		String theirs = base.replace("timer++;", "timer += 2;");
		String merged = Merge.merge(PATH, base, ours, theirs, null, tmp.resolve("out"));
		assertTrue(merged.contains("int timer = 2;") && merged.contains("timer += 2;"), merged);
	}

	@Test
	void gitMergeFileErrorsAndAnEmptyMergeAreFailures() {
		assertNull(Merge.failure(new Git.Result(0, "class Demo {}\n"), false));
		assertNull(Merge.failure(new Git.Result(127, "<<<<<<< ours\n"), false));
		assertNull(Merge.failure(new Git.Result(0, ""), true));
		assertEquals("git merge-file failed (255)", Merge.failure(new Git.Result(255, ""), false));
		assertEquals("git merge-file failed (128)", Merge.failure(new Git.Result(128, "x"), false));
		assertEquals("git merge-file failed (-1)", Merge.failure(new Git.Result(-1, "x"), false));
		assertEquals("git merge-file gave no output (0)", Merge.failure(new Git.Result(0, ""), false));
	}

	@Test
	void aCompatPatchForAFileRegionReworkDoesNotChangeIsRefused() throws IOException {
		Path game = tmp.resolve("game");
		Merge.write(game.resolve(PATH), fixture("base"));
		Path compat = tmp.resolve("compat");
		Files.createDirectories(compat.resolve("rr-patches/java"));
		Files.copy(resolvePatch(), Files.createDirectories(compat.resolve("compat-patches/other")).resolve("Other.java.patch"));
		List<String> problems = new ArrayList<>();
		Merge.mergeAll(game, Map.of(), compat, tmp.resolve("out"), problems);
		assertEquals(List.of("other/Other.java: a compat patch for a file Region rework neither changes nor brings"), problems);
	}

	@Test
	void aCompatPatchChangesRegionReworksOwnCode() throws IOException {
		Path compat = tmp.resolve("compat");
		Files.createDirectories(compat.resolve("rr-patches/java"));
		Merge.write(compat.resolve("vendor/java/prplegoo/A.java"), "package prplegoo;\nclass A {\n    int x = 1;\n}\n");
		Merge.write(compat.resolve("vendor/java/prplegoo/B.java"), "package prplegoo;\nclass B {\n}\n");
		Merge.write(compat.resolve("compat-patches/prplegoo/A.java.patch"),
				"--- a/prplegoo/A.java\n+++ b/prplegoo/A.java\n@@ -2,3 +2,3 @@\n class A {\n-    int x = 1;\n+    int x = 2;\n }\n");
		List<String> problems = new ArrayList<>();
		Merge.mergeAll(tmp.resolve("game"), Map.of(), compat, tmp.resolve("out"), problems);
		assertEquals(List.of(), problems);
		assertTrue(Files.readString(tmp.resolve("out/vendor/prplegoo/A.java")).contains("int x = 2;"));
		assertEquals("package prplegoo;\nclass B {\n}\n", Files.readString(tmp.resolve("out/vendor/prplegoo/B.java")));
	}

	@Test
	void aStaleCompatPatchOfRegionReworksOwnCodeIsReported() throws IOException {
		Path compat = tmp.resolve("compat");
		Files.createDirectories(compat.resolve("rr-patches/java"));
		Merge.write(compat.resolve("vendor/java/prplegoo/A.java"), "package prplegoo;\nclass A {\n    int x = 3;\n}\n");
		Merge.write(compat.resolve("compat-patches/prplegoo/A.java.patch"),
				"--- a/prplegoo/A.java\n+++ b/prplegoo/A.java\n@@ -2,3 +2,3 @@\n class A {\n-    int x = 1;\n+    int x = 2;\n }\n");
		List<String> problems = new ArrayList<>();
		Merge.mergeAll(tmp.resolve("game"), Map.of(), compat, tmp.resolve("out"), problems);
		assertEquals(1, problems.size());
		assertTrue(problems.get(0).startsWith("prplegoo/A.java: A.java.patch doesn't apply"), problems.get(0));
	}

	@Test
	void twoPatchesChangingOneFileAreRefused() throws IOException {
		Path a = Files.createDirectories(tmp.resolve("a"));
		Path b = Files.createDirectories(tmp.resolve("b"));
		String patch = "--- a/demo/Demo.java\n+++ b/demo/Demo.java\n@@ -1 +1 @@\n-x\n+y\n";
		Files.writeString(a.resolve("10-one.patch"), patch);
		Files.writeString(b.resolve("M1-two.patch"), patch);
		Merge.MergeException e = assertThrows(Merge.MergeException.class, () -> Merge.owners(List.of(a, b)));
		assertTrue(e.getMessage().contains("changed by both 10-one.patch and M1-two.patch"), e.getMessage());
	}

	@Test
	void theSharedFilesComeFromThePatches() throws IOException {
		Path dir = Files.createDirectories(tmp.resolve("p"));
		Files.writeString(dir.resolve("15-humans.patch"),
				"diff --git a/x/A.java b/x/A.java\n--- a/x/A.java\n+++ b/x/A.java\n@@ -1 +1 @@\n-a\n+b\n--- a/y/B.java\n+++ b/y/B.java\t2026-01-01\n@@ -1 +1 @@\n-a\n+b\n");
		Map<String, Path> owners = Merge.owners(List.of(dir));
		assertEquals(List.of("x/A.java", "y/B.java"), new ArrayList<>(owners.keySet()));
		assertFalse(owners.containsKey("z/C.java"));
	}
}
