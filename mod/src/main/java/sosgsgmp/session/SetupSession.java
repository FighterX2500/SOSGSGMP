package sosgsgmp.session;

import java.nio.file.Path;
import java.util.List;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.SaveOrder;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.log.SessionLog;
import sosgsgmp.net.ConditionedNode;
import sosgsgmp.net.Message;
import sosgsgmp.setup.FactionPick;
import sosgsgmp.setup.FactionStep;
import sosgsgmp.setup.MapOptions;
import sosgsgmp.setup.MapStep;
import sosgsgmp.setup.TitlesMode;

/**
 * The setup after Start Lobby, as this PC sees it, hosted here ({@link HostedSetup}) or joined ({@link JoinedSetup}).
 * It takes over the started lobby's connection and players (spec §5 Map; setup-map-step.md §3). Game thread only:
 * {@link #update()} applies what arrived from the network, and a joining PC loads the host's maps inside it.
 */
public interface SetupSession {

    /**
     * Applies the network events that arrived since the last call. Call once per frame. It stops while a build is
     * pending ({@link MapStep#pendingBuild()}): this PC rebuilds its game first, then reports {@link #built()}.
     */
    void update();

    boolean isHost();

    int localPlayerId();

    /** Everyone still in the setup, the host first. */
    List<LobbyPlayer> players();

    /** The map step's state, for reading; it changes only through this session. */
    MapStep step();

    /** Host: starts a new build at {@code size}; every PC, this one included, rebuilds its game. */
    void build(int size);

    /** This PC's game for the pending build is up and shows the map step. */
    void built();

    /**
     * Host: generates with these options on this PC and sends the map to every PC. At a size other than the current
     * build's, every PC rebuilds its game first and the generation follows. Check {@link MapStep#canGenerate()} first.
     */
    void generate(MapOptions options);

    /**
     * The options of the latest Generate: the host's choices, kept across a rebuild, or on a joining PC the host's
     * latest generation. Null before the first.
     */
    MapOptions choices();

    /** Host: locks the map on every PC. Check {@link MapStep#canConfirm()} first. */
    void confirm();

    /** The factions step once the map is confirmed, for reading; null before. It changes only through this session. */
    FactionStep factions();

    /**
     * This PC's picks as they were when a vote for a new world passed (spec §5), without a location: race, faction and
     * banner stay for the new world's factions step. Null when there was no such vote.
     */
    FactionPick keptPick();

    /** The lobby's titles setting (spec §5 Titles): who picks titles, and which every faction holds. */
    TitlesMode titles();

    /**
     * Co-op (spec §5 Co-op): every player plays the one city the host founds, in lockstep. Only the host picks and
     * places the landing party, which reaches every PC as a resync ({@link #resync}) before the game starts.
     */
    boolean coop();

    /**
     * Co-op from a save (spec §5 Co-op): the city stands in the host's game save, which every PC gets at the start and
     * loads; nobody picks or lands. Also a co-op campaign's resume.
     */
    boolean fromSave();

    /** The titles setting when this PC's player picks titles in the setup (spec §5 Titles); null when they pick none. */
    default TitlesMode titlesToPick() {
        return titles().picks(isHost()) ? titles() : null;
    }

    /**
     * This PC's latest picks, sent whenever they change: the host records them at once (checking the location as it
     * checks everyone's), a joining PC sends them to the host. Only once the map is confirmed.
     */
    void pick(FactionPick pick);

    /**
     * This PC's player presses Ready, or presses it again (SOS-120). Check {@link FactionStep#canReady()} first. The
     * host holds who is ready, and the chat says so on every PC.
     */
    void ready(boolean ready);

    /**
     * Why this PC's location can't be at world tile {@code x, y}: the engine's rule with the other players' locations
     * as this PC knows them; null when it can. Only once the map is confirmed.
     */
    String locationProblem(int x, int y);

    /**
     * Host: builds the world around every player's picks, locks them, and sends every PC its slot and the save; this
     * PC loads it too ({@link #takeWorld}). Check {@link FactionStep#canInitialize()} first. In a living world
     * (SOS-187) the first press, once {@link FactionStep#canBuildForSettling()}, builds the world around the host alone
     * and sends it to every PC to settle on ({@link #takeSettleWorld}); the second, once the others settled, carves
     * their city-states into it on this PC and sends that.
     */
    void initialize();

    /**
     * A living world (SOS-187): the world built around the host, once it is all here, for this PC to load and settle on;
     * returned once, null otherwise.
     */
    byte[] takeSettleWorld();

    /** The host's world save, once it is all here, for this PC to load; returned once, null otherwise. */
    byte[] takeWorld();

    /** This PC loaded the host's world: its world hash at step 0, which every PC's must match. */
    void worldLoaded(long hash);

    /**
     * This PC's landing party is placed, after its load. When every PC's is, the host starts the game on every PC
     * ({@link FactionStep#started()}), at the same moment (spec §5.5).
     */
    void startSpot();

    /**
     * The game started on every PC ({@link FactionStep#started()}) and this PC's engine runs: from now its streams go
     * through {@code port} (game-over-network.md). Between the start and this call the session reads nothing more from
     * the network, so no piece arrives before the engine can take it.
     */
    void play(EnginePort port);

    /** Whether {@link #play} was called. */
    boolean playing();

    /** The game streams' bytes so far, before and after compression; all 0 before {@link #play} (SOS-96). */
    EngineLink.Traffic traffic();

    /** Test tooling (SOS-175): the network conditions this PC's connections suffer, or null in normal play. */
    ConditionedNode testNetwork();

    /** City viewing's requests and transfers on this PC (spec §10, SOS-82), from {@link #play} on; null before. */
    ViewRequests views();

    /** Sends what this PC's engine made since the last call. Once per frame, after {@link #play}. */
    void exchange();

    /**
     * This PC's cursor: at pixel {@code x, y} of {@code place} (the world map or a city, {@link Cursors}), or
     * {@link Cursors#OFF}. Call every frame; it goes out only when it changed, at most 10 times a second.
     */
    void cursor(int place, int x, int y);

    /** The other players' cursors, each on its place, for reading. */
    Cursors cursors();

    /**
     * Host, at a world desync, Resync chosen (spec §11 World desyncs): sends {@code resync} to every PC; this PC takes
     * it back from {@link #takeResync} too, as every PC loads it. In co-op also once the host's landing party is placed,
     * before the game starts: the host's whole game at step 0 (spec §5 Co-op).
     */
    void resync(WorldResync resync);

    /** The host's latest world resync once all of it is here, for this PC to load at its step; returned once, else null. */
    WorldResync takeResync();

    /** Players whose PC left the running game, and the hold for them (spec §11 Disconnects, SOS-65); for reading. */
    Departures departures();

    /**
     * The round trip to player {@code playerId}'s PC from the network's heartbeats, in ms, or -1: before the first,
     * or with no connection to it (a joining PC reaches only the host) (SOS-177).
     */
    default int rttMs(int playerId) {
        return -1;
    }

    /** Joining PC, in play: how long the host's PC has been silent, its connection open (SOS-177); 0 on the host. */
    default long hostSilentMs() {
        return 0;
    }

    /** Host: a spectator's slot whose PC left the game, once; null when none did. */
    default Integer takeSpectatorLeft() {
        return null;
    }

    /** Host: the spectator in {@code slot} is too far behind: their PC is dropped with a message (spec §11). */
    default void dropSpectator(int slot) {
    }

    /** Host: the player in {@code slot} was eliminated: saves say so from now on, and a resume lets them back to watch. */
    default void eliminated(int slot) {
    }

    /**
     * Host, while {@link Departures#waiting}: Continue without the players gone (call it once the engine removed them)
     * or Return to the last save, which ends the session on every PC. Every PC hears the choice.
     */
    void chooseGone(Departures.Choice choice);

    /** Who paused the game, and the pauses every PC heard (spec §4). */
    Pauses pauses();

    /** The loading window on this PC (SOS-158), for drawing and the log. */
    Loading loading();

    /**
     * Opens or closes a loading window (SOS-158). The host does it on every PC, once per window, however often it is
     * called; a joining PC opens one on its own only, for a freeze it sees ahead, and the host closes it.
     */
    void announceLoading(Loading.Kind kind, long key, String text, boolean open);

    /** This PC's player paused or unpaused the game; every PC hears it, this one too, in the host's order. */
    void pause(boolean paused);

    /** The votes to restart a battle (spec §8, SOS-231): every opening and result the host announced, in its order. */
    RestartVotes restartVotes();

    /**
     * This PC's player calls a vote to restart {@code battle} (SOSDET's {@code BattleKey} as a long). The host opens it for
     * every player in the session, or refuses it to this player while another vote is open; a battle that can't restart
     * cancels it at the host's next {@link #checkRestart}. {@code Message.RestartCall.NEW_WORLD}: the host's vote, during
     * the factions step, for a new world; passed, every PC goes back to the map step and the host builds again.
     */
    void callRestart(long battle);

    /** This PC's player answers the open vote {@code vote}. */
    void answerRestart(int vote, boolean yes);

    /**
     * Host, every frame while a vote is open: {@code refusal}, the engine's reason its battle can't restart now, cancels
     * it; else the vote ends once decided or its time is up. Every PC hears the result.
     */
    void checkRestart(String refusal);

    /** The session's chat on this PC (spec §12), for reading. */
    Chat chat();

    /** This PC's player says {@code text} (spec §12); it shows on every PC, this one too, in the host's order. */
    void say(String text);

    /** Leaves the setup (the host closes it for everyone) and frees the connection. */
    void leave();

    /** Counts changes to the step or the players, so the panel redraws its text only when this moves. */
    int changes();

    boolean closed();

    /** Why the session closed; null while it isn't closed. */
    String closedReason();

    /**
     * The campaign this session plays (spec §11, SOS-64): a resume's, or a new game's once the host initialized the
     * world; a joining PC of a new game learns it from the host's first save order. Null before.
     */
    Campaign campaign();

    /** Host: every PC, this one too, saves the campaign at the order's step; this PC takes it back with {@link #takeSaveOrder}. */
    void orderSave(SaveOrder order);

    /** The host's latest save order, once; null otherwise. */
    SaveOrder takeSaveOrder();

    /** A joining PC: its player chose Quit to menu or Exit; the host saves the campaign on every PC, then the session ends (SOS-79). */
    void askQuit();

    /** Host: the first player who asked to quit and wasn't taken yet, once; -1 when none. */
    int takeQuitAsk();

    /**
     * A joining PC: its player chose Leave and freeze (spec §11 Freezing a player, SOS-194); the host saves the campaign
     * on every PC, then this PC leaves and the host freezes its human.
     */
    void askFreeze();

    /** Host: the first player who asked to leave frozen and wasn't taken yet, once; -1 when none. */
    int takeFreezeAsk();

    /**
     * Host: a player whose Leave and freeze save is done on every PC, once; -1 when none. They leave without a hold,
     * the campaign has them frozen, and the host freezes their human now.
     */
    int takeFrozenLeaver();

    /** This PC saved for order {@code number} with world hash {@code hash}, or couldn't: {@code problem}, null when it saved. */
    void saved(int number, long hash, String problem);

    /** Once every PC reported on order {@code number}: empty, or what went wrong; given once, null before. */
    String takeSaveDone(int number);

    /** A joining PC, once it plays: one piece of its files for the host's reports (SOS-133). */
    default void report(Message.Report piece) {
    }

    /**
     * Host: joining PCs' reports go under {@code saves} (their saves) and {@code logs} (all else), a folder per campaign
     * and per player in each (SOS-133). Until this is called, their pieces are dropped.
     */
    default void reportsTo(Path saves, Path logs) {
    }

    /** What carries the session's connections, for the playtest log. */
    String network();

    /** This PC's builds and game files, which every PC of the session shares (SOS-128, SOS-159), for the playtest log. */
    Builds builds();

    /**
     * Something on the network worth a line in the playtest log that nothing else shows, such as why a PC's connection
     * dropped, oldest first and each once; null when there is none (SOS-63).
     */
    String takeNote();

    /**
     * The session's playtest log and recorder, opened at Host or Join (SOS-246, SOS-248) and kept from the lobby on, a
     * restart's session too; null when none was kept. The session only carries it: the menu's classes write and close it.
     */
    SessionLog log();

    /** Keeps {@code log} as this session's playtest log (the lobby's hand-over, SOS-246). */
    void keepLog(SessionLog log);

    // ------------------------------------------------------------------ hot-join (SOS-190, docs/archive/hot-join-restart.md)

    /** Host: the name of the PC that asks to join the running game, waiting for the host's answer; else null. */
    default String joinAsk() {
        return null;
    }

    /** Host: the name of the accepted PC that is picking its spot; else null. */
    default String joining() {
        return null;
    }

    /** Host: the answer to {@link #joinAsk}: null lets it join, a refusal turns it away. */
    default void answerJoin(sosgsgmp.lobby.Refusal refusal) {
        throw new UnsupportedOperationException("SOSGSGMP: only the host answers a join");
    }

    /** Host: the save the accepted PC picks its spot on, sent to it. */
    default void sendSnapshot(byte[] save) {
        throw new UnsupportedOperationException("SOSGSGMP: only the host sends a snapshot");
    }

    /** Host: the joining PC's pick, once, to check on the live world; else null. */
    default FactionPick takeJoinPick() {
        return null;
    }

    /** Host: the live world's answer to the pick: null takes it (the founding save follows), else why not. */
    default void answerJoinPick(String problem) {
        throw new UnsupportedOperationException("SOSGSGMP: only the host answers a pick");
    }

    /**
     * Host, once the founding save {@code number} is done: every PC restarts from its copy of it, the newcomer in
     * {@code slot} at {@code pick} with {@code credits}; the newcomer gets {@code foundingSave}. Returns the setup that
     * replaces this one over the same connection.
     */
    default SetupSession restart(int number, int slot, FactionPick pick, double credits, byte[] foundingSave) {
        throw new UnsupportedOperationException("SOSGSGMP: only the host restarts");
    }

    /** Host: whether the PC that asks to join, or is joining, is a frozen player coming back (SOS-195). */
    default boolean joinReturning() {
        return false;
    }

    /**
     * Host, a rejoin (SOS-195), once the founding save {@code number} is done: every PC gets the host's rejoin files
     * {@code rejoinFiles} and restarts from its own save, the returning PC from its last one; then the frozen player's slot
     * thaws. Returns the setup that replaces this one over the same connection.
     */
    default SetupSession restartRejoin(int number, byte[] rejoinFiles) {
        throw new UnsupportedOperationException("SOSGSGMP: only the host restarts");
    }

    /** A setup made by a rejoin's restart: the host's rejoin files, every PC's load reads them; else null (SOS-195). */
    default byte[] rejoinFiles() {
        return null;
    }

    /** Joined PC: the setup that replaces this one after the host's restart, once; else null. */
    default SetupSession takeRestart() {
        return null;
    }

    /** A setup made by a hot-join restart: the restart, so every PC's load adds the newcomer; else null. */
    default sosgsgmp.net.Message.Restart restartInfo() {
        return null;
    }

    /**
     * A resume: whether its missing players are frozen at the start (true) or removed (false), as the host's Start said,
     * the same on every PC (spec §11 Resuming). False for a new game and for a hot-join's restart, where nobody is missing.
     */
    boolean freezesMissing();

    /** This PC asked to join a running game and picks on the host's snapshot (hot-join). */
    default boolean candidate() {
        return false;
    }

    /** The joining PC: the host's answer to its pick (empty: taken), once; else null. */
    default String takeJoinPicked() {
        return null;
    }

    // ------------------------------------------------------------------ co-op: joining the running game (spec §5 Co-op)

    /**
     * Host, co-op, once {@link #answerJoin} let the asking PC in: it joins the running game at {@code hold}, a step no
     * PC can have passed. It gets a PC number no player of this game had; every other PC holds at {@code hold}, and the
     * newcomer gets what its engine session needs: the AI log's {@code startId}, the load {@code seed} and every player's
     * PC number. At {@code hold} the host's {@link #resync} reaches every PC, the newcomer too, and every PC loads it.
     * Returns the newcomer's PC number.
     */
    default int coopJoinAt(long hold, long startId, int seed) {
        throw new UnsupportedOperationException("SOSGSGMP: only the host lets a player into a running co-op game");
    }

    /** A joined PC in a running co-op game: the step the host holds every PC at for a player who joins; -1 when none. */
    default long coopJoinHold() {
        return -1;
    }

    /** A PC that joins a running co-op game: what the host sent its engine session; null otherwise, or before it came. */
    default Message.CoopEnter coopEnter() {
        return null;
    }

    /**
     * Host, co-op, at a desync that PC {@code pc}'s game differs in: counts it, and once that PC has desynced
     * {@link CoopDrops#DESYNCS} times, drops it, so the others are resynced without it. Returns whether it was dropped.
     */
    default boolean dropIfDesyncing(int pc) {
        return false;
    }
}
