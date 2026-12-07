package sosgsgmp.lobby;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.setup.TitlesMode;

/**
 * What the host picks when creating a lobby (spec §5, lobby step 2).
 *
 * @param difficulty key of a vanilla difficulty mode (a file in the game's player/mode folder)
 * @param maxPlayers player limit, 2 to 16 (spec §3)
 * @param resume the campaign save the lobby resumes (spec §11, SOS-64), or null for a new game
 * @param livingWorld the world is built around the host alone, and every other player settles a city-state carved
 *        into it on the real political map (spec §5 World, SOS-187); off, the classic setup. A resume plays its saved
 *        world, so it is off there
 * @param titles which titles the factions hold (spec §5 Titles); a resume's are its campaign's
 * @param devTools test tooling, never offered to players: the host's {@value #DEVTOOLS_VARIABLE} is set, and every PC's
 *        engine session has the game's developer debug panels on (spec §4, plan debug-panel-sync.md §3.1)
 */
public record LobbySettings(String difficulty, int maxPlayers, Resume resume, boolean livingWorld, TitlesMode titles,
        boolean devTools) {

    /** A campaign save to resume: only its players can join, and every PC loads its own save of that number. */
    public record Resume(Campaign campaign, int number) {
        public Resume {
            if (number < 1)
                throw new IllegalArgumentException("SOSGSGMP: resume of campaign save " + number);
        }
    }

    public static final int MIN_PLAYERS = 2;
    public static final int MAX_PLAYERS = 16;
    /**
     * A player's slot in the world, also their PC's number, is below this: the game's faction count. A player who joins a
     * running game takes the first free NPC slot above the last player's, usually above 15 (SOS-190).
     */
    public static final int MAX_SLOTS = 64;
    /** The host's test switch for the developer debug panels (decision D2): {@code 1} on; unset, empty or {@code 0} off. */
    public static final String DEVTOOLS_VARIABLE = "SOSGSGMP_DEVTOOLS";

    public LobbySettings {
        if (difficulty == null || difficulty.isEmpty())
            throw new IllegalArgumentException("SOSGSGMP: lobby has no difficulty");
        if (maxPlayers < MIN_PLAYERS || maxPlayers > MAX_PLAYERS)
            throw new IllegalArgumentException("SOSGSGMP: player limit " + maxPlayers + " is outside " + MIN_PLAYERS + ".." + MAX_PLAYERS);
        if (resume != null && resume.campaign().players().size() != maxPlayers)
            throw new IllegalArgumentException("SOSGSGMP: a resume of " + resume.campaign().players().size()
                    + " players in a lobby of " + maxPlayers);
        if (resume != null && livingWorld)
            throw new IllegalArgumentException("SOSGSGMP: a resume builds no world, living or classic");
        if (titles == null)
            throw new IllegalArgumentException("SOSGSGMP: lobby without a titles setting");
    }

    /** Settings without developer tools, as players always have them. */
    public LobbySettings(String difficulty, int maxPlayers, Resume resume, boolean livingWorld, TitlesMode titles) {
        this(difficulty, maxPlayers, resume, livingWorld, titles, false);
    }

    /** Settings with no titles. */
    public LobbySettings(String difficulty, int maxPlayers, Resume resume, boolean livingWorld) {
        this(difficulty, maxPlayers, resume, livingWorld, TitlesMode.NONE);
    }

    /** A new game's lobby. */
    public LobbySettings(String difficulty, int maxPlayers) {
        this(difficulty, maxPlayers, null, false);
    }

    /** The lobby resuming {@code resume}: the campaign's difficulty and players. */
    public static LobbySettings resuming(Resume resume) {
        return new LobbySettings(resume.campaign().difficulty(), resume.campaign().players().size(), resume, false,
                resume.campaign().titles());
    }

    /** These settings with the living world on or off (SOS-187). */
    public LobbySettings withLivingWorld(boolean on) {
        return new LobbySettings(difficulty, maxPlayers, resume, on, titles, devTools);
    }

    /** These settings with {@code mode}'s titles (spec §5 Titles). */
    public LobbySettings withTitles(TitlesMode mode) {
        return new LobbySettings(difficulty, maxPlayers, resume, livingWorld, mode, devTools);
    }

    /** These settings with the developer tools on or off (test tooling, decision D2). */
    public LobbySettings withDevTools(boolean on) {
        return new LobbySettings(difficulty, maxPlayers, resume, livingWorld, titles, on);
    }

    /** The host's {@value #DEVTOOLS_VARIABLE}, read once by the menu: whether the lobbies it hosts have developer tools. */
    public static boolean devToolsFromEnvironment() {
        return parseDevTools(System.getenv(DEVTOOLS_VARIABLE));
    }

    /** {@value #DEVTOOLS_VARIABLE}'s value: {@code 1} on; null, blank or {@code 0} off; anything else fails, naming it. */
    public static boolean parseDevTools(String value) {
        if (value == null || value.isBlank())
            return false;
        return switch (value.strip()) {
            case "1" -> true;
            case "0" -> false;
            default -> throw new IllegalArgumentException("SOSGSGMP: " + DEVTOOLS_VARIABLE + " is '" + value + "'; 1 turns the developer tools on, 0 or nothing leaves them off");
        };
    }
}
