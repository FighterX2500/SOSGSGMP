package sosgsgmp.rr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The compat's start-up rules: game build, SOSDET and SOS GSG MP there, listed first, the API it uses there. */
public class RrChecksTest {

	private static final String OWN = "file:///mods/SOSGSGMP-RR/V71/script/SOSGSGMP-RR.jar";
	private static final String ENGINE = "file:///mods/SOSDET/V71/script/SOSDET.jar";
	private static final List<RrChecks.Origin> ALL_OWN = List.of(new RrChecks.Origin("sosgsgmp.rr.RrStartup", OWN, null),
			new RrChecks.Origin("world.region.RD", OWN, null));

	@Test
	void allWellIsNoNotice() {
		assertNull(RrChecks.problem("0.71.44", true, true, OWN, ALL_OWN, List.of(), null));
	}

	@Test
	void aClassFromAModListedBeforeShowsTheOrder() {
		List<RrChecks.Origin> origins = List.of(new RrChecks.Origin("sosgsgmp.rr.RrStartup", OWN, null),
				new RrChecks.Origin("world.region.RD", ENGINE, null));
		String notice = RrChecks.problem("0.71.44", true, true, OWN, origins, List.of(), null);
		assertTrue(notice.contains("must come first"), notice);
		assertTrue(notice.contains("world.region.RD from SOSDET/V71/script/SOSDET.jar"), notice);
		assertTrue(notice.contains(RrChecks.ORDER), notice);
	}

	@Test
	void theWorkshopRegionReworkListedBeforeIsNamed() {
		List<RrChecks.Origin> origins = List.of(new RrChecks.Origin("prplegoo.regions.RegionsPersistence",
				"file:///steam/workshop/content/1162750/3417936451/V71/script/Region%20rework.jar", null));
		String notice = RrChecks.problem("0.71.44", true, true, OWN, origins, List.of(), null);
		assertTrue(notice.contains("from 3417936451/V71/script/Region rework.jar"), notice);
	}

	@Test
	void aMissingEngineOrModIsNamed() {
		assertTrue(RrChecks.problem("0.71.44", false, true, OWN, List.of(), List.of(), null).startsWith("SOS GSG MP: Region rework needs SOSDET,"));
		assertTrue(RrChecks.problem("0.71.44", true, false, OWN, List.of(), List.of(), null).startsWith("SOS GSG MP: Region rework needs SOS GSG MP,"));
		assertTrue(RrChecks.problem("0.71.44", false, false, OWN, List.of(), List.of(), null).contains("needs SOSDET and SOS GSG MP"));
	}

	@Test
	void anotherGameBuildIsRefused() {
		String notice = RrChecks.problem("0.71.45", true, true, OWN, ALL_OWN, List.of(), null);
		assertTrue(notice.contains("0.71.44") && notice.contains("0.71.45"), notice);
	}

	@Test
	void aClassThatWontLoadIsNamed() {
		String notice = RrChecks.problem("0.71.44", true, true, OWN, List.of(new RrChecks.Origin("world.region.RD", null, "java.lang.NoClassDefFoundError: x")), List.of(), null);
		assertTrue(notice.contains("can't load its class world.region.RD"), notice);
	}

	@Test
	void aMissingPartOfTheEngineIsNamed() {
		String notice = RrChecks.problem("0.71.44", true, true, OWN, ALL_OWN, List.of("sosdet.Hooks.player(Lgame/faction/player/Player;)Lgame/faction/player/Player;"), null);
		assertTrue(notice.contains("sosdet.Hooks.player") && notice.contains("Update the three mods together"), notice);
	}

	@Test
	void mergedClassesOfAnotherBuildAreNamed() {
		String notice = RrChecks.problem("0.71.44", true, true, OWN, ALL_OWN, List.of(), "world.region.RD in SOSDET has changed");
		assertTrue(notice.contains("built for another build of SOSDET or SOS GSG MP: world.region.RD in SOSDET has changed"), notice);
		assertTrue(notice.contains("rebuilt") && notice.contains("Update the three mods together"), notice);
	}

	@Test
	void theApiCheckFindsMembersAndMissesWhatIsGone() {
		List<String> needs = List.of("C java/lang/String", "M java/lang/String length ()I", "M java/util/ArrayList size ()I",
				"M java/util/ArrayList <init> (I)V", "F java/lang/Integer MAX_VALUE I", "M java/lang/String noSuchMethod ()V",
				"F java/lang/Integer NO_SUCH_FIELD I", "C sosdet/NoSuchClass", "");
		assertEquals(List.of("java.lang.String.noSuchMethod()V", "java.lang.Integer.NO_SUCH_FIELD:I", "class sosdet.NoSuchClass"),
				RrApi.missing(needs, RrChecksTest.class.getClassLoader()));
	}
}
