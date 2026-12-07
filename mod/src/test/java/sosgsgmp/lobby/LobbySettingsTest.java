package sosgsgmp.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import sosgsgmp.setup.TitlesMode;

/** The developer tools test switch in the lobby's settings (decision D2). */
class LobbySettingsTest {

    @Test
    void developerToolsAreOffUnlessAsked() {
        assertFalse(new LobbySettings("normal", 4).devTools());
        assertFalse(new LobbySettings("normal", 4, null, true, TitlesMode.HOST).devTools());
        assertFalse(new LobbySettings("normal", 4).withLivingWorld(true).withTitles(TitlesMode.UNIQUE).devTools());
    }

    @Test
    void theOtherSettingsKeepTheSwitch() {
        LobbySettings on = new LobbySettings("normal", 4).withDevTools(true);
        assertTrue(on.withLivingWorld(true).devTools());
        assertTrue(on.withTitles(TitlesMode.HOST).devTools());
        assertEquals(new LobbySettings("normal", 4, null, true, TitlesMode.HOST, true),
                on.withLivingWorld(true).withTitles(TitlesMode.HOST));
        assertFalse(on.withDevTools(false).devTools());
    }

    @Test
    void theVariableIsOneForOnAndNothingOrZeroForOff() {
        assertTrue(LobbySettings.parseDevTools("1"));
        assertTrue(LobbySettings.parseDevTools(" 1 "));
        assertFalse(LobbySettings.parseDevTools(null));
        assertFalse(LobbySettings.parseDevTools(""));
        assertFalse(LobbySettings.parseDevTools("  "));
        assertFalse(LobbySettings.parseDevTools("0"));
    }

    @Test
    void anyOtherValueIsOffWithAReasonNamingIt() {
        assertFalse(LobbySettings.parseDevTools("yes"), "a wrong value never breaks the menu: the tools are off");
        String why = LobbySettings.devToolsProblem("yes");
        assertTrue(why.contains("SOSGSGMP_DEVTOOLS") && why.contains("'yes'"), why);
        for (String fine : new String[] {null, "", " ", "0", "1", " 1 "})
            assertNull(LobbySettings.devToolsProblem(fine), String.valueOf(fine));
    }
}
