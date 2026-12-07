package sosgsgmp.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    void anyOtherValueFailsNamingIt() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> LobbySettings.parseDevTools("yes"));
        assertTrue(e.getMessage().contains("SOSGSGMP_DEVTOOLS") && e.getMessage().contains("'yes'"), e.getMessage());
    }
}
