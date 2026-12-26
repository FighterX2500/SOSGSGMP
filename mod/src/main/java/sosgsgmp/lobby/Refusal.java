package sosgsgmp.lobby;

/** Why a host turned a joining player away. Sent as its ordinal, so only append. */
public enum Refusal {
    WRONG_VERSION("The host runs another version of the mod."),
    FULL("The lobby is full."),
    STARTED("The game has already started."),
    NOT_IN_CAMPAIGN("You aren't a player of the campaign this lobby resumes."),
    ALREADY_JOINED("A PC with your player key is already in the lobby. If one PC's profile was copied from the other, delete"
            + " sosgsgmp\\lobby.properties (in older versions saves\\profile\\SOSGSGMP-lobby.properties) on one of them. That PC then gets a new key."),
    REMOVED("The host removed you from this campaign. You can join it again as a new player while its game is running."),
    TOO_SLOW("Your PC couldn't keep up with the game, so the host dropped it. You can come back to watch at the next resume."),
    WRONG_GAME("Your Songs of Syx isn't the host's build. Everyone needs the same build of the game."),
    WRONG_ENGINE("Your SOSDET isn't the host's build. Everyone needs the same one: let Steam finish updating, then restart the game."),
    WRONG_MOD("Your SOS GSG MP isn't the host's build. Everyone needs the same one: let Steam finish updating, then restart the game."),
    WRONG_FILES("Your game files or mods aren't the host's. Everyone needs the same game and the same mods, in the same order."),
    /** Hot-join (SOS-190): the host pressed Refuse. */
    DECLINED("The host turned down your request to join."),
    /** Hot-join: the map has no free NPC slot above the last player's. */
    NO_ROOM("The map has no room for another player's city-state."),
    /** Hot-join: another player is joining now. */
    JOIN_BUSY("Another player is joining the game right now. Try again in a minute."),
    /** Freeze (SOS-194): a frozen player comes back into the running game, not at a resume. */
    FROZEN("You are frozen in this campaign. Join its game once it is running to come back."),
    /** A running game: an eliminated player comes back only to watch, at a resume (spec §11 Elimination). */
    ELIMINATED("You were eliminated in this campaign. You can come back to watch when it is resumed."),
    /** A running game: no room for another entry in the campaign, the players who left included (owner, 2026-11-17). */
    GAME_FULL("The game is full. The campaign has room for 16 players, including those who left."),
    /** Hot-join: the save every PC restarts from, or the one to pick on, failed again and again. */
    NOT_SAVED("You couldn't join: the host's game couldn't save the campaign on every PC. Try again later.");

    public final String text;

    Refusal(String text) {
        this.text = text;
    }
}
