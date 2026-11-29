package sosgsgmp.session;

import java.util.ArrayList;
import java.util.List;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.SaveOrder;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.log.SessionLog;
import sosgsgmp.net.ConditionedNode;
import sosgsgmp.net.Message;
import sosgsgmp.net.Pieces;
import sosgsgmp.net.Node;
import sosgsgmp.net.RecordingNode;
import sosgsgmp.setup.FactionPick;
import sosgsgmp.setup.FactionStep;
import sosgsgmp.setup.FactionWorld;
import sosgsgmp.setup.MapOptions;
import sosgsgmp.setup.MapStatus;
import sosgsgmp.setup.MapStep;
import sosgsgmp.setup.MapWorld;
import sosgsgmp.setup.TitlesMode;

/**
 * The setup on another PC, joined: this PC follows the host's builds and generations in the order they arrive, and
 * loads each generation's terrain as the host sends it: vanilla's generator would make another map here
 * (setup-map-step.md §7).
 */
public final class JoinedSetup implements SetupSession {

    private final Node node;
    private final MapWorld world;
    private final FactionWorld factionWorld;
    private final MapStep step;
    private final Pieces.Receiver terrain = new Pieces.Receiver();
    private List<LobbyPlayer> players;
    /** The factions step from the host's confirm on; null before. */
    private FactionStep factions;
    private final Pieces.Receiver worldParts = new Pieces.Receiver();
    /** The host's world once all its pieces are here, until this PC takes it to load; null otherwise. */
    private byte[] save;
    /** The lobby's world: a living world, where this PC's player settles on the host's built world (SOS-187). */
    private final boolean livingWorld;
    /** The lobby's titles setting, a resume's its campaign's (spec §5 Titles). */
    private final TitlesMode titles;
    /** Co-op (spec §5 Co-op): this PC's player plays the host's city and picks nothing. */
    private final boolean coop;
    /** Co-op from a save (spec §5 Co-op): this PC loads the host's save, which follows the slot map; no map, no picks. */
    private final boolean fromSave;
    private Pieces.Receiver settleParts = new Pieces.Receiver();
    /** This PC's picks when a vote for a new world passed, without a location; null before. */
    private FactionPick keptPick;
    /** A rejoin (SOS-195): the host's rejoin files' pieces, then the files, for the setup its restart makes. */
    private final Pieces.Receiver rejoinParts = new Pieces.Receiver();
    private byte[] rejoinFiles;
    /** A living world built around the host, once all its pieces are here, until this PC takes it; null otherwise. */
    private byte[] settleWorld;
    private final Cursors cursors = new Cursors();
    private final Chat chat;
    private final Pauses pauses = new Pauses();
    private final RestartVotes restartVotes = new RestartVotes();
    /** The loading window, as the host opens and closes it, and as this PC opens it for a freeze it sees ahead (SOS-158). */
    private final Loading loading = new Loading();
    /** Players whose PC left the running game, as the host tells it, and the hold for them (SOS-65). */
    private final Departures departures = new Departures();
    /** For the playtest log: players lost and heard again (SOS-177). */
    private final Notes notes = new Notes();
    /** The playtest log, carried from the lobby to a restart's session (SOS-246); null when none was kept. */
    private SessionLog log;
    /** The engine's streams once this PC plays; null before. */
    private EngineLink link;
    /** City viewing's requests once this PC plays; null before (SOS-82). */
    private ViewRequests views;
    private final Pieces.Receiver resyncParts = new Pieces.Receiver();
    /** The host's latest world resync once all of it is here, until this PC takes it to load; null otherwise. */
    private WorldResync resync;
    private Campaign campaign;
    /** The host's latest save order, until this PC takes it. */
    private SaveOrder saveOrder;
    private int doneNumber;
    private String doneOutcome;
    private boolean closed;
    private String closedReason;
    private int changes;
    private final Builds builds;
    /** Hot-join (SOS-190): this PC joins a running game; it picks on the host's snapshot, then the host restarts. */
    private final boolean candidate;
    /** Hot-join: the host's answer to this PC's pick (empty: taken), until taken; null otherwise. */
    private String joinPicked;
    /** Hot-join: the setup that replaces this one after the host's restart, until taken; null otherwise. */
    private JoinedSetup restarted;
    /** Replaced by {@link #restarted}: this one reads nothing more, the host's next messages are the new one's. */
    private boolean replaced;
    /** A setup made by a hot-join restart: the restart, for this PC's load to add the newcomer; else null. */
    private Message.Restart restartInfo;
    /** The host's Start froze a resume's missing players instead of removing them. */
    private final boolean freezeMissing;
    /** Co-op (spec §5 Co-op), this PC joins the running game: what its engine session needs, once the host sent it; else null. */
    private Message.CoopEnter coopEnter;
    /**
     * Co-op, this PC joins the running game: the host's game is all here. This PC reads nothing more until it plays, so
     * no piece of the streams that follow arrives before its engine can take it.
     */
    private boolean coopEntered;
    /** Co-op, in play: the step the host holds every PC at for a player who joins; -1 before the first. */
    private long coopJoinHold = -1;

    /**
     * Takes over a started lobby's connection to the host, this PC's player id, the players, the chat and this PC's builds. A resume ({@code resume}
     * not null) starts at the world-loaded step: the host's slot map follows, and every PC loads its own save (SOS-64).
     */
    JoinedSetup(Node node, int localId, List<LobbyPlayer> players, MapWorld world, FactionWorld factionWorld,
            LobbySettings.Resume resume, boolean livingWorld, Chat chat, Builds builds) {
        this(node, localId, players, world, factionWorld, resume, livingWorld, TitlesMode.NONE, false, false, chat, builds, false,
                false);
    }

    /**
     * {@code candidate}: this PC asked to join a running game (hot-join, SOS-190), and the host let it in.
     * {@code freezeMissing}: the host's Start froze a resume's missing players instead of removing them. {@code coop}:
     * the lobby is co-op (spec §5 Co-op); {@code fromSave}: from the host's save, which follows its slot map.
     */
    JoinedSetup(Node node, int localId, List<LobbyPlayer> players, MapWorld world, FactionWorld factionWorld,
            LobbySettings.Resume resume, boolean livingWorld, TitlesMode titles, boolean coop, boolean fromSave, Chat chat,
            Builds builds, boolean candidate, boolean freezeMissing) {
        if (fromSave && !coop)
            throw new IllegalArgumentException("SOSGSGMP: only a co-op game starts from the host's save");
        if (freezeMissing && resume == null)
            throw new IllegalArgumentException("SOSGSGMP: missing players frozen at the start of a game that resumes nothing");
        this.candidate = candidate;
        this.freezeMissing = freezeMissing;
        this.node = node;
        this.livingWorld = livingWorld;
        this.coop = coop;
        this.fromSave = fromSave;
        this.titles = resume != null ? resume.campaign().titles() : titles;
        this.chat = chat;
        this.builds = builds;
        this.world = world;
        this.factionWorld = factionWorld;
        this.players = List.copyOf(players);
        this.step = MapStep.joiner(localId);
        if (resume != null) {
            campaign = resume.campaign();
            factions = FactionStep.joiner(localId);
        }
        if (fromSave || candidate && coop) // co-op, joining the running game too: the host's slots follow
            factions = FactionStep.coopJoiner(localId);
    }

    @Override
    public void update() {
        Node.Event e;
        while (!closed && !replaced && step.pendingBuild() == 0 && !waitingToPlay() && (e = node.poll()) != null) {
            switch (e) {
                case Node.Event.Connected c -> {
                    // Only the host's connection, made in the lobby.
                }
                case Node.Event.Received r -> {
                    received(r.message());
                    // a piece of the engine's streams, a cursor, a chat line or a view's city or hashes changes nothing the panel shows
                    if (!(r.message() instanceof Message.Stream) && !(r.message() instanceof Message.Cursor) && !(r.message() instanceof Message.Chat)
                            && !(r.message() instanceof Message.ViewCity) && !(r.message() instanceof Message.ViewTape)
                            && !(r.message() instanceof Message.ViewHashes))
                        changes++;
                }
                case Node.Event.Disconnected d -> {
                    if (d.peer() == Node.HOST) // in play, the host quit or crashed: spec §11 Host disconnect
                        close(link == null ? "Lost the connection to the host. " + d.reason()
                                : "The host disconnected. " + d.reason() + " Resume the campaign from Load Saved Lobby.");
                    else if (d.peer() < 0)
                        notes.add(d.reason()); // the network's own news, such as a broken line it waits for (SOS-178)
                }
            }
            if (e instanceof Node.Event.Received r && r.message() instanceof Message.Loading l && l.open())
                break; // the window draws before what follows it, a terrain or a world that freezes this PC, is read
        }
        loading.frame(nowMs());
    }

    @Override
    public Loading loading() {
        return loading;
    }

    /** A joining PC opens a window only for a freeze it sees ahead; the host closes it. */
    @Override
    public void announceLoading(Loading.Kind kind, long key, String text, boolean open) {
        if (open)
            loading.open(kind, key, text, nowMs());
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000;
    }

    @Override
    public void report(Message.Report piece) {
        if (link != null)
            node.send(Node.HOST, piece);
    }

    @Override
    public Chat chat() {
        return chat;
    }

    @Override
    public void say(String text) {
        String out = chat.outgoing(text, System.nanoTime());
        if (out != null)
            node.send(Node.HOST, new Message.Chat(localPlayerId(), out));
    }

    @Override
    public Pauses pauses() {
        return pauses;
    }

    @Override
    public void pause(boolean paused) {
        node.send(Node.HOST, new Message.Pause(localPlayerId(), paused));
    }

    @Override
    public RestartVotes restartVotes() {
        return restartVotes;
    }

    @Override
    public void callRestart(long battle) {
        if (!closed)
            node.send(Node.HOST, new Message.RestartCall(battle));
    }

    @Override
    public void answerRestart(int vote, boolean yes) {
        if (!closed)
            node.send(Node.HOST, new Message.RestartAnswer(vote, yes));
    }

    /**
     * A vote for a new world passed (spec §5): back to the map step, as the host goes; the host's next build follows.
     * This PC's picks are kept without a location.
     */
    private void newWorld() {
        if (factions != null && factions.ownPick() != null)
            keptPick = factions.ownPick().at(FactionPick.NONE, FactionPick.NONE);
        factions = null;
        settleWorld = null;
        settleParts = new Pieces.Receiver();
        step.reopen();
        changes++;
    }

    @Override
    public FactionPick keptPick() {
        return keptPick;
    }

    @Override
    public TitlesMode titles() {
        return titles;
    }

    /** Nothing: only the host counts the votes. */
    @Override
    public void checkRestart(String refusal) {
    }

    private void received(Message m) {
        switch (m) {
            case Message.Loading l -> {
                Loading.Kind kind = Loading.Kind.values()[l.kind()];
                if (l.open())
                    loading.open(kind, l.key(), l.text(), nowMs());
                else
                    loading.close(kind, l.key(), nowMs(), "by the host");
            }
            case Message.MapBuild b -> step.onBuild(b.buildId(), b.size());
            case Message.MapGenerate g -> {
                // A generation of a build this PC doesn't have is answered at once; otherwise its terrain follows.
                if (step.onGenerate(g.genId(), g.buildId(), g.mapType(), g.latitude(), g.seed()) && step.pendingGeneration() == null)
                    sendResult();
            }
            case Message.MapTerrain t -> {
                byte[] bytes = terrain.accept(t.genId(), t.index(), t.count(), t.bytes());
                MapOptions pending = step.pendingGeneration();
                if (bytes == null || pending == null || t.genId() != step.genId())
                    return;
                load(pending, bytes);
                sendResult();
            }
            case Message.MapConfirm c -> {
                if (step.onConfirm(c.genId(), c.hash())) {
                    world.lock();
                    factions = coop ? FactionStep.coopJoiner(step.localPlayerId()) : FactionStep.joiner(step.localPlayerId(), livingWorld);
                }
            }
            case Message.Picks p when factions != null -> {
                List<FactionStep.PlayerPick> before = factions.table();
                if (factions.onPicks(p.picks()))
                    chat.readyChanged(before, factions.table(), players);
            }
            case Message.SlotMap s when factions != null -> {
                if (!factions.onSlotMap(s.transfer(), s.slots()) && !factions.initialized())
                    close("The host built a world without a place for you.");
            }
            case Message.SettlePart w when candidate && restartInfo == null -> { // the host's snapshot to pick on (SOS-190)
                byte[] all = settleParts.accept(1, w.index(), w.count(), w.bytes());
                if (all != null)
                    settleWorld = all;
            }
            case Message.JoinPicked p when candidate -> joinPicked = p.problem();
            case Message.CoopEnter c when candidate && coop && coopEnter == null -> { // co-op: let into the running game
                coopEnter = c;
                campaign = c.campaign();
                if (!factions.onSlotMap(c.transfer(), c.slots()))
                    close("The host let you into its game without a PC number for you.");
            }
            case Message.CoopJoin j when link != null && coop -> { // co-op: a player joins; every PC holds for the host's game
                if (j.playerId() == localPlayerId()) {
                    close("The host said this PC joins the game it plays in.");
                    return;
                }
                factions.coopAdded(j.playerId(), j.pc());
                coopJoinHold = j.holdStep();
                notes.add("player " + j.playerId() + " joins as PC " + j.pc() + "; holding at step " + j.holdStep());
            }
            case Message.Notice n -> chat.notice(n.text());
            case Message.Restart r -> restart(r);
            case Message.RejoinPart w -> { // the host's rejoin files, before its Restart (SOS-195)
                byte[] all = rejoinParts.accept(1, w.index(), w.count(), w.bytes());
                if (all != null)
                    rejoinFiles = all;
            }
            case Message.SettlePart w when factions != null && factions.living() && !factions.settling() -> {
                byte[] all = settleParts.accept(1, w.index(), w.count(), w.bytes());
                if (all != null) {
                    settleWorld = all;
                    factions.onSettling();
                }
            }
            case Message.WorldPart w when factions != null && factions.initialized() -> {
                byte[] all = worldParts.accept(w.transfer(), w.index(), w.count(), w.bytes());
                if (all != null && w.transfer() == factions.transfer())
                    save = all;
            }
            case Message.WorldPlayers p when factions != null -> factions.onProgress(p.transfer(), p.players());
            case Message.Go g when factions != null -> factions.onGo(g.transfer());
            case Message.MapPlayers p -> step.onPlayers(p.buildId(), p.genId(), p.players());
            case Message.Roster r -> {
                players = r.players();
                cursors.retain(players);
            }
            case Message.Stream s when link != null -> {
                String problem = link.problem(s);
                if (problem != null)
                    close("The host sent a broken game stream: " + problem);
                else
                    link.in(s);
            }
            // in play at a desync; in co-op also the host's landing, before the game starts (spec §5 Co-op)
            case Message.Resync r when link != null || coop && factions != null && factions.initialized() && !factions.started() -> {
                byte[] all = resyncParts.accept(r.transfer(), r.index(), r.count(), r.bytes());
                if (all == null)
                    return;
                try {
                    resync = WorldResync.unpack(r.step(), all);
                } catch (IllegalArgumentException e) {
                    close("The host sent a broken world resync: " + e.getMessage());
                    return;
                }
                if (coopEnter != null && link == null) { // co-op, joining the running game: the save to load first
                    save = resync.save();
                    coopEntered = true;
                }
            }
            case Message.ViewAsk v when views != null -> view(v);
            case Message.ViewAnswer v when views != null -> view(v);
            case Message.ViewCity v when views != null -> view(v);
            case Message.ViewTape v when views != null -> view(v);
            case Message.ViewHashes v when views != null -> view(v);
            case Message.SaveAt s when link != null -> {
                saveOrder = s.order();
                campaign = s.order().campaign();
            }
            case Message.SaveDone d when link != null -> {
                doneNumber = d.number();
                doneOutcome = d.outcome();
            }
            case Message.Pause p -> pauses.heard(p);
            case Message.RestartVote v -> {
                restartVotes.heard(v);
                if (v.state() == Message.RestartVote.PASSED && v.battle() == Message.RestartCall.NEW_WORLD)
                    newWorld();
            }
            case Message.Chat c -> chat.heard(c.playerId(), players, c.text());
            case Message.Cursor c -> {
                if (c.playerId() != localPlayerId())
                    cursors.set(c.playerId(), c.place(), c.x(), c.y());
            }
            case Message.PlayerGone g when link != null -> gone(g.playerId(), g.holdStep());
            case Message.PlayerLost l when link != null -> lost(l.playerId(), l.holdStep(), l.silentMs());
            case Message.PlayerBack b when link != null -> {
                if (departures.heardBack(b.playerId(), b.holdStep()))
                    notes.add(nameOf(b.playerId()) + " is heard again");
            }
            case Message.Refused f -> close(f.reason().text); // a spectator's PC too far behind (spec §11)
            case Message.GoneChoice c when link != null -> {
                Departures.Choice choice = c.choice() == Message.GoneChoice.CONTINUE ? Departures.Choice.CONTINUE
                        : c.choice() == Message.GoneChoice.FREEZE ? Departures.Choice.FREEZE : Departures.Choice.RETURN;
                if (departures.chosen(c.holdStep(), choice) && choice == Departures.Choice.RETURN)
                    close("The host chose to return to the last save. Resume the campaign from Load Saved Lobby.");
            }
            case Message.Leave l -> close("The host closed the game.");
            case Message.Unsupported u -> close("The host runs another version of the mod (protocol " + u.version() + ").");
            default -> close("The host sent a message that doesn't belong in the setup.");
        }
    }

    /** A view message from the host (SOS-82). */
    private void view(Message m) {
        String problem = views.received(factions.slotOf(hostId()), m);
        if (problem != null)
            close("The host sent a view message that doesn't fit: " + problem);
    }

    /** The host says player {@code id}'s PC left: this PC holds at {@code hold} until the host chooses (spec §11). */
    private void gone(int id, long hold) {
        if (id == localPlayerId() || id == hostId()) {
            close("The host said a player who is still here left (player " + id + ").");
            return;
        }
        if (!departures.heard(new Departures.Gone(id, nameOf(id), factions.slotOf(id)), hold))
            return;
        List<LobbyPlayer> left = new ArrayList<>(players);
        left.removeIf(p -> p.id() == id);
        players = List.copyOf(left);
        cursors.retain(players);
    }

    /**
     * The host says player {@code id}'s PC went silent {@code silentMs} ago (SOS-177): this PC holds at {@code hold} as
     * for one gone, and they may come back. This PC's own player is held too, without a window: the host only hears it
     * again once it is back.
     */
    private void lost(int id, long hold, long silentMs) {
        if (id == hostId()) {
            close("The host said it lost itself (player " + id + ").");
            return;
        }
        if (departures.heardLost(new Departures.Gone(id, nameOf(id), factions.slotOf(id)), hold, nowMs() - silentMs))
            notes.add(nameOf(id) + " silent for " + silentMs / 1000 + " s at the host; holding at " + hold);
    }

    private String nameOf(int id) {
        for (LobbyPlayer p : players)
            if (p.id() == id)
                return p.name();
        return "A player";
    }

    @Override
    public int rttMs(int playerId) {
        return playerId == hostId() ? node.rttMs(Node.HOST) : -1;
    }

    @Override
    public long hostSilentMs() {
        return link == null ? 0 : node.silentMs(Node.HOST);
    }

    @Override
    public Departures departures() {
        return departures;
    }

    @Override
    public void chooseGone(Departures.Choice choice) {
        throw new IllegalStateException("SOSGSGMP: only the host chooses after a player left");
    }

    private void load(MapOptions options, byte[] bytes) {
        long hash;
        try {
            hash = world.load(options, bytes);
        } catch (IllegalArgumentException e) {
            // The adapter logged why; the host sees this PC's error and can't confirm.
            step.generated(step.genId(), 0, MapStatus.BAD_TERRAIN);
            return;
        }
        step.generated(step.genId(), hash, MapStatus.OK);
    }

    private void sendResult() {
        node.send(Node.HOST, new Message.MapResult(step.genId(), step.hash(), step.status()));
    }

    private void close(String reason) {
        node.close();
        closed = true;
        closedReason = reason;
        changes++;
    }

    private boolean waitingToPlay() {
        return (coopEntered || factions != null && factions.started()) && link == null;
    }

    @Override
    public void play(EnginePort port) {
        if (factions == null || !factions.started() || link != null)
            throw new IllegalStateException("SOSGSGMP: play before the start, or twice");
        link = new EngineLink(false, factions.slotOf(localPlayerId()), factions.slotOf(hostId()), port);
        views = new ViewRequests(false, factions.slotOf(localPlayerId()), factions.slotOf(hostId()),
                (slot, m) -> node.send(Node.HOST, m), System::nanoTime);
    }

    @Override
    public EngineLink.Traffic traffic() {
        return link == null ? new EngineLink.Traffic(0, 0, 0, 0) : link.traffic();
    }

    @Override
    public ConditionedNode testNetwork() {
        return RecordingNode.under(node) instanceof ConditionedNode c ? c : null;
    }

    @Override
    public boolean playing() {
        return link != null;
    }

    @Override
    public ViewRequests views() {
        return views;
    }

    @Override
    public void exchange() {
        if (closed || replaced)
            return;
        for (Message.Stream s : link.out())
            node.send(Node.HOST, s);
    }

    @Override
    public void resync(WorldResync r) {
        throw new IllegalStateException("SOSGSGMP: only the host resyncs the world");
    }

    @Override
    public boolean coop() {
        return coop;
    }

    @Override
    public boolean fromSave() {
        return fromSave;
    }

    @Override
    public WorldResync takeResync() {
        WorldResync r = resync;
        resync = null;
        return r;
    }

    @Override
    public void cursor(int place, int x, int y) {
        if (!closed && cursors.own(place, x, y, System.nanoTime()))
            node.send(Node.HOST, new Message.Cursor(localPlayerId(), place, x, y));
    }

    @Override
    public Cursors cursors() {
        return cursors;
    }

    @Override
    public boolean isHost() {
        return false;
    }

    @Override
    public int localPlayerId() {
        return step.localPlayerId();
    }

    @Override
    public List<LobbyPlayer> players() {
        return players;
    }

    @Override
    public MapStep step() {
        return step;
    }

    @Override
    public void build(int size) {
        throw new IllegalStateException("SOSGSGMP: only the host starts a build");
    }

    @Override
    public void built() {
        int buildId = step.pendingBuild();
        step.built(buildId);
        node.send(Node.HOST, new Message.BuildReady(buildId));
        changes++;
    }

    @Override
    public void generate(MapOptions options) {
        throw new IllegalStateException("SOSGSGMP: only the host generates a map");
    }

    @Override
    public MapOptions choices() {
        return step.options();
    }

    @Override
    public void confirm() {
        throw new IllegalStateException("SOSGSGMP: only the host confirms the map");
    }

    @Override
    public FactionStep factions() {
        return factions;
    }

    @Override
    public void pick(FactionPick pick) {
        if (candidate && factions == null) { // hot-join: the pick goes to the host, which checks it on the live world
            node.send(Node.HOST, new Message.JoinPick(pick));
            changes++;
            return;
        }
        if (factions == null)
            throw new IllegalStateException("SOSGSGMP: picks before the map is confirmed");
        factions.ownPick(pick);
        node.send(Node.HOST, new Message.Pick(pick));
        changes++;
    }

    @Override
    public void ready(boolean ready) {
        if (factions == null)
            throw new IllegalStateException("SOSGSGMP: ready before the map is confirmed");
        factions.ownReady(ready);
        node.send(Node.HOST, new Message.Ready(ready));
        changes++;
    }

    @Override
    public String locationProblem(int x, int y) {
        if (factions == null)
            throw new IllegalStateException("SOSGSGMP: a location before the map is confirmed");
        return factions.locationProblem(x, y, factions.settling() ? factionWorld::settleProblem : factionWorld::locationProblem);
    }

    @Override
    public void initialize() {
        throw new IllegalStateException("SOSGSGMP: only the host initializes the world");
    }

    /**
     * The host restarts every PC from the founding save (hot-join, SOS-190): a new setup in resume mode takes this
     * connection, this PC tells the host its old session's messages end here, and this one reads nothing more. The
     * newcomer's id is the Welcome's.
     */
    private void restart(Message.Restart r) {
        // a restart has nobody missing: nothing is frozen or removed at its start
        JoinedSetup next = new JoinedSetup(node, localPlayerId(), players, world, factionWorld,
                new LobbySettings.Resume(r.campaign(), r.number()), false, r.campaign().titles(), false, false, chat, builds, false,
                false);
        next.restartInfo = r;
        next.log = log; // the same file goes on (SOS-246)
        if (r.rejoins() && rejoinFiles == null) {
            close("The host brought a frozen player back without its world.");
            return;
        }
        next.rejoinFiles = r.rejoins() ? rejoinFiles : null;
        node.send(Node.HOST, new Message.Restarted());
        restarted = next;
        replaced = true;
        notes.add("the host restarts every PC from campaign save " + r.number() + " for a new player");
    }

    @Override
    public SetupSession takeRestart() {
        JoinedSetup r = restarted;
        restarted = null;
        return r;
    }

    @Override
    public Message.Restart restartInfo() {
        return restartInfo;
    }

    @Override
    public boolean freezesMissing() {
        return freezeMissing;
    }

    @Override
    public byte[] rejoinFiles() {
        return rejoinFiles == null ? null : rejoinFiles.clone();
    }

    @Override
    public String takeJoinPicked() {
        String p = joinPicked;
        joinPicked = null;
        return p;
    }

    /** Hot-join: this PC asked to join a running game and picks on the host's snapshot. */
    @Override
    public boolean candidate() {
        return candidate && restartInfo == null;
    }

    @Override
    public byte[] takeSettleWorld() {
        byte[] s = settleWorld;
        settleWorld = null;
        return s;
    }

    @Override
    public byte[] takeWorld() {
        byte[] s = save;
        save = null;
        return s;
    }

    @Override
    public void worldLoaded(long hash) {
        factions.loaded(hash);
        if (coopEnter == null) // joining the running co-op game, this PC loads the host's game next: the host waits for nothing
            node.send(Node.HOST, new Message.Loaded(factions.transfer(), hash));
        changes++;
    }

    /** Joining the running co-op game, this PC loaded the host's game: it plays at once, and the host hears it. */
    @Override
    public void startSpot() {
        if (coopEnter != null)
            factions.lateGo();
        node.send(Node.HOST, new Message.StartSpot(factions.transfer()));
        changes++;
    }

    @Override
    public Message.CoopEnter coopEnter() {
        return coopEnter;
    }

    @Override
    public long coopJoinHold() {
        return coopJoinHold;
    }

    @Override
    public void leave() {
        if (closed)
            return;
        node.send(Node.HOST, new Message.Leave());
        close("You left the game.");
    }

    @Override
    public int changes() {
        return changes;
    }

    @Override
    public boolean closed() {
        return closed;
    }

    @Override
    public String closedReason() {
        return closedReason;
    }

    @Override
    public String network() {
        return node.describe();
    }

    @Override
    public Builds builds() {
        return builds;
    }

    /** The host's player id: the roster's host. */
    private int hostId() {
        for (LobbyPlayer p : players)
            if (p.host())
                return p.id();
        throw new IllegalStateException("SOSGSGMP: the players have no host: " + players);
    }

    @Override
    public Campaign campaign() {
        return campaign;
    }

    @Override
    public void orderSave(SaveOrder order) {
        throw new IllegalStateException("SOSGSGMP: only the host orders a campaign save");
    }

    @Override
    public SaveOrder takeSaveOrder() {
        SaveOrder o = saveOrder;
        saveOrder = null;
        return o;
    }

    @Override
    public void askQuit() {
        if (!closed)
            node.send(Node.HOST, new Message.QuitAsk());
    }

    /** None: only the host takes a player's ask to quit. */
    @Override
    public int takeQuitAsk() {
        return -1;
    }

    @Override
    public void askFreeze() {
        if (!closed)
            node.send(Node.HOST, new Message.FreezeAsk());
    }

    /** None: only the host takes a player's ask to leave frozen. */
    @Override
    public int takeFreezeAsk() {
        return -1;
    }

    /** None: only the host freezes a player. */
    @Override
    public int takeFrozenLeaver() {
        return -1;
    }

    @Override
    public void saved(int number, long hash, String problem) {
        if (!closed)
            node.send(Node.HOST, new Message.Saved(number, hash, problem == null ? "" : problem));
    }

    @Override
    public String takeSaveDone(int number) {
        if (doneOutcome == null || doneNumber != number)
            return null;
        String o = doneOutcome;
        doneOutcome = null;
        return o;
    }

    /** Players lost and heard again; any other network problem of a joining PC closes its session ({@link #closedReason()}). */
    @Override
    public String takeNote() {
        return notes.take();
    }

    @Override
    public SessionLog log() {
        return log;
    }

    @Override
    public void keepLog(SessionLog log) {
        this.log = log;
    }
}
