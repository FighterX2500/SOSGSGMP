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
 * @param coop co-op (spec §5 Co-op): every player plays the one city the host founds, in lockstep; only the host picks
 *        a faction and places the landing party. Off for a living world and a resume: a co-op campaign resumes as a
 *        co-op game from its save ({@code fromSave})
 * @param fromSave co-op from a save (spec §5 Co-op): the name of the game save the host's city stands in, which the
 *        host sends every PC at the start, instead of a new world; or a co-op campaign's save it resumes from. Null for
 *        a new world
 */
public record LobbySettings(String difficulty, int maxPlayers, Resume resume, boolean livingWorld, TitlesMode titles,
        boolean coop, String fromSave) {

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
    /** Longest name of the save a co-op lobby starts from, in characters. */
    public static final int MAX_FROM_SAVE = 64;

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
        if (coop && livingWorld)
            throw new IllegalArgumentException("SOSGSGMP: a co-op lobby founds one city; it builds no living world");
        if (coop && resume != null)
            throw new IllegalArgumentException("SOSGSGMP: a co-op campaign resumes from its save, as co-op from a save");
        if (fromSave != null && !coop)
            throw new IllegalArgumentException("SOSGSGMP: only a co-op lobby starts from a save");
        if (fromSave != null && (fromSave.isEmpty() || fromSave.length() > MAX_FROM_SAVE))
            throw new IllegalArgumentException("SOSGSGMP: a save's name of " + fromSave.length() + " characters");
    }

    /** Settings with these titles, from no save. */
    public LobbySettings(String difficulty, int maxPlayers, Resume resume, boolean livingWorld, TitlesMode titles,
            boolean coop) {
        this(difficulty, maxPlayers, resume, livingWorld, titles, coop, null);
    }

    /** Settings with these titles, not co-op. */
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
        return new LobbySettings(difficulty, maxPlayers, resume, on, titles, coop, fromSave);
    }

    /** These settings with {@code mode}'s titles (spec §5 Titles). */
    public LobbySettings withTitles(TitlesMode mode) {
        return new LobbySettings(difficulty, maxPlayers, resume, livingWorld, mode, coop, fromSave);
    }

    /** These settings with co-op on or off (spec §5 Co-op). */
    public LobbySettings withCoop(boolean on) {
        return new LobbySettings(difficulty, maxPlayers, resume, livingWorld, titles, on, fromSave);
    }

    /**
     * These settings, co-op, starting from the game save named {@code save} (spec §5 Co-op), its name cut to
     * {@link #MAX_FROM_SAVE}; null for a new world.
     */
    public LobbySettings withFromSave(String save) {
        String name = save == null || save.length() <= MAX_FROM_SAVE ? save : save.substring(0, MAX_FROM_SAVE);
        return new LobbySettings(difficulty, maxPlayers, resume, livingWorld, titles, coop || save != null, name);
    }
}
