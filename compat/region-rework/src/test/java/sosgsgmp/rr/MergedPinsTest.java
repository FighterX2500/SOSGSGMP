package sosgsgmp.rr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The pins of the classes the compat merged from SOSDET and SOS GSG MP, and the start-up comparison with the running jars. */
public class MergedPinsTest {

	/** SHA-256 of "a" and of "b". */
	private static final String A = "ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb";
	private static final String B = "3e23e8160039594a33894f6564e1b1348bbd7a0088d42c4acb73eeaed59c009d";

	private static final List<String> BUILT = List.of("SOSDET world/region/RD$1.class " + B, "SOSDET world/region/RD.class " + A,
			"SOSGSGMP view/ui/advice/UIAdvice.class " + A, "");

	@TempDir
	Path tmp;

	@Test
	void aClassIsPinnedWithItsInnerClassesOnly() throws IOException {
		Path jar = tmp.resolve("SOSDET.jar");
		try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
			for (String[] e : new String[][] { { "world/region/RD.class", "a" }, { "world/region/RD$1.class", "b" },
					{ "world/region/RDX.class", "a" }, { "world/region/updating/Shipper.class", "a" }, { "world/region/RD.txt", "a" } }) {
				zip.putNextEntry(new ZipEntry(e[0]));
				zip.write(e[1].getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			assertEquals(BUILT.subList(0, 2), MergedPins.pins(zip, MergedPins.SOSDET, List.of("world/region/RD")));
		}
	}

	@Test
	void thePinsNameTheirClassesByJar() {
		assertEquals(Map.of("SOSDET", Set.of("world/region/RD"), "SOSGSGMP", Set.of("view/ui/advice/UIAdvice")), MergedPins.classes(BUILT));
		assertEquals("world/region/RD", MergedPins.outer("world/region/RD$1$2.class"));
		assertEquals("a/b$c/D", MergedPins.outer("a/b$c/D.class"));
	}

	@Test
	void theSameClassesAreNoDifference() {
		assertNull(MergedPins.difference(BUILT, List.of(BUILT.get(2), BUILT.get(0), BUILT.get(1))));
	}

	@Test
	void aChangedClassIsNamed() {
		List<String> running = List.of(BUILT.get(0), "SOSDET world/region/RD.class " + B, BUILT.get(2));
		assertEquals("world.region.RD in SOSDET has changed", MergedPins.difference(BUILT, running));
	}

	@Test
	void aClassThatIsGoneIsNamed() {
		assertEquals("world.region.RD$1 is no longer in SOSDET", MergedPins.difference(BUILT, List.of(BUILT.get(1), BUILT.get(2))));
		assertEquals("view.ui.advice.UIAdvice is no longer in SOSGSGMP", MergedPins.difference(BUILT, BUILT.subList(0, 2)));
	}

	@Test
	void anExtraInnerClassIsNamed() {
		List<String> running = List.of(BUILT.get(0), BUILT.get(1), BUILT.get(2), "SOSGSGMP view/ui/advice/UIAdvice$1.class " + B);
		assertEquals("view.ui.advice.UIAdvice$1 in SOSGSGMP is new", MergedPins.difference(BUILT, running));
	}
}
