package sosgsgmp.rr.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The merge's whitespace form; tools/vendor.py's normalise() must give the same text. */
public class NormaliserTest {

	@Test
	void leadingTabsBecomeFourColumnStops() {
		assertEquals("    a\n        b\n    c\n          d\n", Normaliser.normalise("\ta\n\t\tb\n  \tc\n    \t  d"));
	}

	@Test
	void onlyLeadingTabsAreExpanded() {
		assertEquals("    int\ta = 1;\n", Normaliser.normalise("\tint\ta = 1;\n"));
	}

	@Test
	void lineEndsBecomeLfAndTrailingBlanksGo() {
		assertEquals("a\nb\n", Normaliser.normalise("a \t\r\nb\t\r\n"));
	}

	@Test
	void blankLinesAreEmpty() {
		assertEquals("a\n\n\nb\n", Normaliser.normalise("a\n\t\n    \nb\n"));
	}

	@Test
	void theTextEndsWithOneNewline() {
		assertEquals("a\n", Normaliser.normalise("a"));
		assertEquals("a\n\n", Normaliser.normalise("a\n\n"));
		assertEquals("\n", Normaliser.normalise(""));
	}

	@Test
	void otherCharactersStay() {
		assertEquals("    String s = \"¤¤x\u00a0\";\u00a0\n", Normaliser.normalise("\tString s = \"¤¤x\u00a0\";\u00a0  \n"));
	}

	@Test
	void normalisingTwiceChangesNothing() {
		String once = Normaliser.normalise("\tclass A {\r\n\t\tint x;  \r\n\r\n}");
		assertEquals(once, Normaliser.normalise(once));
	}
}
