package sosgsgmp.session;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.DataLayout;
import sosgsgmp.campaign.SaveOrder;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.log.SessionLog;
import sosgsgmp.lobby.Refusal;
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
import sosgsgmp.report.ReportStore;

/** The setup hosted on this PC: the host decides the builds and generations and collects every PC's result. */
public final class HostedSetup implements SetupSession {

    private final Node node;
    private final MapWorld world;
    private final FactionWorld factionWorld;
    /** The lobby's difficulty, set on the world the host builds. */
    private final String difficulty;
    /** The lobby's world: a living world, where every player settles on the built world (SOS-187, SOS-214). */
    private final boolean livingWorld;
    /** The lobby's titles setting, a resume's its campaign's (spec §5 Titles). */
    private final TitlesMode titles;
    /** Co-op (spec §5 Co-op): every player plays the one city the host founds. */
    private final boolean coop;
    /** Co-op from a save (spec §5 Co-op): the city stands in the host's save, which every PC loads; no map, no picks. */
    private final boolean fromSave;
    /** A living world built to settle on, until this PC takes it to load; null otherwise. */
    private byte[] settleWorld;
    /** Connected peers in the setup, to their player ids. */
    private final Map<Integer, Integer> joined;
    private final List<LobbyPlayer> players;
    private final MapStep step;
    /** The players' progress as last sent to the joining PCs. */
    private List<MapStep.PlayerStatus> sentStatuses = List.of();
    /** The options of the latest Generate; null before the first. */
    private MapOptions choices;
    /** A Generate at a new size: its options, generated once this PC's game is rebuilt at that size; else null. */
    private MapOptions waiting;
    /** This PC's picks when a vote for a new world passed, without a location; null before. */
    private FactionPick keptPick;
    /** The factions step from the confirm on; null before. */
    private FactionStep factions;
    /** The picks as last sent to the joining PCs. */
    private List<FactionStep.PlayerPick> sentPicks = List.of();
    /** Every player's progress after the build, as last sent to the joining PCs. */
    private List<FactionStep.PlayerProgress> sentProgress = List.of();
    /** The world this PC built, until it takes it to load; null otherwise. */
    private byte[] save;
    private final Cursors cursors = new Cursors();
    private final Notes notes = new Notes();
    /** The playtest log, carried from the lobby to a restart's session (SOS-246); null when none was kept. */
    private SessionLog log;
    /** Players whose PC left the running game, and the hold for them (spec §11 Disconnects, SOS-65). */
    private final Departures departures = new Departures();
    /** Each player's key, by player id: who they are in the campaign (SOS-64). */
    private final Map<Integer, Long> keys;
    private Campaign campaign;
    /** The open campaign save, until every PC reported on it; null otherwise. */
    private SaveRound saveRound;
    /** This PC's own copy of the latest order, until it takes it. */
    private SaveOrder saveOrder;
    /** The first joined player who asked to quit, until this PC takes it; -1 when none (SOS-79). */
    private int quitAsk = -1;
    /** A player asked to quit: the session ends with that ask's save, so every later ask changes nothing. */
    private boolean quitAsked;
    /** Joined players who asked to leave frozen, not yet taken, in order; and every one ever taken (SOS-194). */
    private final List<Integer> freezeAsks = new ArrayList<>();
    private final List<Integer> freezeTaken = new ArrayList<>();
    /** Players whose Leave and freeze save is done: their PC leaves without a hold. And those the host is yet to freeze. */
    private final List<Integer> leavingFrozen = new ArrayList<>();
    private final List<Integer> toFreeze = new ArrayList<>();
    private int doneNumber;
    private String doneOutcome;
    /** The engine's streams once this PC plays; null before. */
    private EngineLink link;
    /** Slots of spectators whose PC left, for the engine. */
    private final java.util.ArrayDeque<Integer> spectatorsLeft = new java.util.ArrayDeque<>();
    /** City viewing's requests once this PC plays; null before (SOS-82). */
    private ViewRequests views;
    /** The latest world resync's transfer number; 0 before the first. */
    private int resyncTransfer;
    /** The world resync this PC sent, until it takes it to load; null otherwise. */
    private WorldResync resync;
    private final Chat chat;
    /** Where joining PCs' saves and their other reports go; null until {@link #reportsTo} (SOS-133). */
    private Path reportsDir, reportLogsDir;
    /** Each joining player's reports this session, by player id. */
    private final Map<Integer, ReportStore> reports = new HashMap<>();
    private final Pauses pauses = new Pauses();
    private final RestartVotes restartVotes = new RestartVotes();
    /** The loading window on every PC (SOS-158). */
    private final Loading loading = new Loading();
    /** The number of the setup's latest loading window: its key. */
    private int loadingKey;
    /** The generation the open World generation window waits for; 0 until it runs. */
    private int loadingGenId;
    /** Generate or Initialize, run once the loading window has been drawn, so it shows during the freeze; else null. */
    private Runnable deferred;
    private int deferFrames;
    private boolean closed;
    private String closedReason;
    private int changes;
    private final Builds builds;
    /** Hot-join (SOS-190): the PC that said hello during play, while it joins; null otherwise. */
    private Candidate candidate;
    /** Hot-join: the candidate's pick, until the menu takes it to check on the live world. */
    private FactionPick candidatePick;
    /** A setup made by a hot-join restart: the restart, for every PC's load to add the newcomer; else null. */
    private Message.Restart restartInfo;
    /** After a hot-join restart: the peers whose messages still belong to the old session, until their Restarted. */
    private final java.util.Set<Integer> beforeRestarted = new java.util.HashSet<>();
    /** The founding save's file, sent to the newcomer once this restarted setup runs; null otherwise. */
    private byte[] newcomerSave;
    private int newcomerPeer = -1;
    /** After a rejoin's restart (SOS-195): the host's rejoin files, which this PC's load reads too; else null. */
    private byte[] rejoinFiles;
    /** Replaced by a hot-join restart's setup: this one reads and sends nothing more (the connection is the new one's). */
    private boolean replaced;
    /** The host started the resume with its missing players frozen, not removed. */
    private final boolean freezeMissing;
    /** Co-op (spec §5 Co-op): which joining PC is dropped, silent, stuck or desyncing, so the city plays on. */
    private final CoopDrops coopDrops = new CoopDrops();
    /**
     * Co-op: the player let into the running game, from {@link #coopJoinAt} until their PC loaded the host's game; null
     * otherwise. They are a player from the resync on, which every PC loads with them.
     */
    private Candidate coopEntering;
    /** Co-op: the newcomer's PC number while {@link #coopEntering}, and whether the host's game went to them yet. */
    private int coopEnteringPc = -1;
    private boolean coopEnteringSent;

    /** Hot-join: a PC that said hello during play, its player id, name and key, and whether the host has answered. */
    private static final class Candidate {
        final int peer;
        final int id;
        final String name;
        final long key;
        /** A frozen player coming back (SOS-195): their slot; -1 for a new player. */
        final int returningSlot;
        boolean accepted;

        Candidate(int peer, int id, String name, long key, int returningSlot) {
            this.peer = peer;
            this.id = id;
            this.name = name;
            this.key = key;
            this.returningSlot = returningSlot;
        }
    }

    /**
     * Takes over a started lobby's connection, its joined peers (peer to player id), its players (the host first), their
     * keys, its settings, its chat and this PC's builds. A resume starts at the world-loaded step: every player has the campaign's slot, and every
     * PC loads its own save (SOS-64). {@code freezeMissing}: the host started the resume with its missing players frozen,
     * not removed. {@code coopSave}: co-op from a save (spec §5 Co-op), the save the settings name; null otherwise.
     */
    HostedSetup(Node node, Map<Integer, Integer> joined, List<LobbyPlayer> players, Map<Integer, Long> keys, MapWorld world,
            FactionWorld factionWorld, LobbySettings settings, Chat chat, Builds builds, boolean freezeMissing, CoopSave coopSave) {
        this(node, joined, players, keys, world, factionWorld, settings, chat, builds, java.util.Set.of(), freezeMissing);
        if (fromSave)
            startFromSave(coopSave, settings.fromSave());
    }

    /**
     * {@code beforeRestarted}: after a hot-join restart (SOS-190), the peers whose messages are the old session's until
     * their {@link Message.Restarted}.
     */
    private HostedSetup(Node node, Map<Integer, Integer> joined, List<LobbyPlayer> players, Map<Integer, Long> keys,
            MapWorld world, FactionWorld factionWorld, LobbySettings settings, Chat chat, Builds builds,
            java.util.Set<Integer> beforeRestarted, boolean freezeMissing) {
        if (freezeMissing && settings.resume() == null)
            throw new IllegalArgumentException("SOSGSGMP: missing players frozen at the start of a game that resumes nothing");
        this.beforeRestarted.addAll(beforeRestarted);
        this.freezeMissing = freezeMissing;
        this.node = node;
        this.chat = chat;
        this.builds = builds;
        this.world = world;
        this.factionWorld = factionWorld;
        this.difficulty = settings.difficulty();
        this.livingWorld = settings.livingWorld();
        this.titles = settings.titles();
        this.coop = settings.coop();
        this.fromSave = settings.fromSave() != null;
        this.joined = new HashMap<>(joined);
        this.players = new ArrayList<>(players);
        this.keys = new HashMap<>(keys);
        this.step = MapStep.host(players.get(0).id(), joined.values());
        if (settings.resume() != null) {
            campaign = settings.resume().campaign();
            Map<Integer, Integer> slots = new HashMap<>();
            for (LobbyPlayer p : players)
                slots.put(p.id(), campaign.player(keys.get(p.id())).slot());
            // whoever of the campaign is missing is frozen or removed at the start, as the host chose (spec §11
            // Resuming), and saves say so from now; a missing player's hello in play is then a return from a freeze
            List<Integer> missing = Campaign.missingSlots(campaign, slots.values());
            campaign = freezeMissing ? campaign.freezing(missing) : campaign.removing(missing);
            factions = FactionStep.resumed(players.get(0).id(), slots);
            announceLoading(Loading.Kind.WORLD_INITIALIZATION, ++loadingKey, "Loading the campaign. Every PC loads the world.", true);
            sendAll(new Message.SlotMap(factions.transfer(), factions.slotMap()));
        }
    }

    /**
     * Co-op from a save (spec §5 Co-op), at the start: no map and no picks. Every player gets a slot in join order, the
     * host's 0, which is only their PC's number; the campaign is the save's co-op campaign with these players, or a new
     * one named after the save; and every PC, this one too, gets the save to load, where the one city stands already.
     */
    private void startFromSave(CoopSave from, String name) {
        if (from == null)
            throw new IllegalArgumentException("SOSGSGMP: co-op from save " + name + " without its bytes");
        byte[] bytes = from.save();
        Map<Integer, Integer> slots = new HashMap<>();
        List<Campaign.Player> inCampaign = new ArrayList<>();
        for (int i = 0; i < players.size(); i++) {
            LobbyPlayer p = players.get(i);
            slots.put(p.id(), i);
            inCampaign.add(new Campaign.Player(keys.get(p.id()), p.name(), i));
        }
        Campaign c = from.campaign();
        campaign = c != null ? new Campaign(c.id(), c.name(), c.seed(), c.difficulty(), inCampaign, c.titles(), true)
                : new Campaign(Campaign.idOf(bytes), Campaign.nameOfSave(name), Campaign.seedOf(bytes), difficulty, inCampaign,
                        titles, true);
        factions = FactionStep.coopFromSave(players.get(0).id(), slots);
        announceLoading(Loading.Kind.WORLD_INITIALIZATION, ++loadingKey, "Loading " + name + ". Every PC loads the shared city.", true);
        sendAll(new Message.SlotMap(factions.transfer(), factions.slotMap()));
        List<byte[]> pieces = Pieces.split(bytes);
        for (int i = 0; i < pieces.size(); i++)
            sendAll(new Message.WorldPart(factions.transfer(), i, pieces.size(), pieces.get(i)));
        save = bytes;
        notes.add("co-op from " + name + ": " + bytes.length + " bytes to every PC, in " + pieces.size() + " pieces");
    }

    @Override
    public void update() {
        if (replaced)
            return;
        Node.Event e;
        while (!closed && !waitingToPlay() && (e = node.poll()) != null) {
            switch (e) {
                case Node.Event.Connected c -> {
                    // A late PC: refused when it says hello.
                    notes.add("peer " + c.peer() + " connected after the start");
                }
                case Node.Event.Received r -> received(r.peer(), r.message());
                case Node.Event.Disconnected d -> {
                    if (coopEnteringBefore(d.peer())) {
                        notes.add(coopEntering.name + ", who was joining, disconnected: " + d.reason());
                        coopAbandoned();
                        continue;
                    }
                    if (candidate != null && d.peer() == candidate.peer) {
                        notes.add(candidate.name + ", who was joining, disconnected: " + d.reason());
                        candidate = null;
                        candidatePick = null;
                        continue;
                    }
                    notes.add(peerName(d.peer()) + " disconnected: " + d.reason());
                    removeJoined(d.peer());
                }
            }
        }
        checkSilence();
        if (deferred != null && --deferFrames <= 0) {
            Runnable r = deferred;
            deferred = null;
            r.run();
        }
        closeSetupLoading();
        loading.frame(nowMs());
    }

    /** The setup's loading window closes on every PC once every PC is done: results in, or the world loaded. */
    private void closeSetupLoading() {
        Loading.Window w = loading.shown();
        if (w == null)
            return;
        boolean done = switch (w.kind()) {
            case WORLD_GENERATION -> loadingGenId != 0 && step.resultsIn(loadingGenId);
            case WORLD_INITIALIZATION -> factions != null && factions.allLoaded();
            default -> false; // play's windows close in the game, by the steps every PC has passed
        };
        if (done)
            announceLoading(w.kind(), w.key(), "", false);
    }

    @Override
    public Loading loading() {
        return loading;
    }

    @Override
    public void announceLoading(Loading.Kind kind, long key, String text, boolean open) {
        if (loading.wasClosed(kind, key) || open && loading.isOpen(kind, key))
            return;
        if (open)
            loading.open(kind, key, text, nowMs());
        else
            loading.close(kind, key, nowMs(), "by the host");
        sendAll(new Message.Loading(kind.ordinal(), key, text, open));
    }

    /** Runs {@code action} after the loading window has been drawn: two updates later, a frame between them. */
    private void afterLoadingShows(Runnable action) {
        deferred = action;
        deferFrames = 2;
    }

    /** The step a player-gone or lost hold counts its lead from: the host's, or later when a peer may run further. */
    private long holdBase() {
        return Math.max(link.step(), link.stepPastPeers() - Departures.LEAD);
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000;
    }

    @Override
    public Chat chat() {
        return chat;
    }

    @Override
    public void say(String text) {
        String out = chat.outgoing(text, System.nanoTime());
        if (out == null)
            return;
        chat.heard(localPlayerId(), players, out);
        relay(new Message.Chat(localPlayerId(), out));
    }

    /** Every joined PC gets it, its sender too: the host's order is every PC's. */
    private void relay(Message m) {
        for (int peer : joined.keySet())
            node.send(peer, m);
    }

    @Override
    public Pauses pauses() {
        return pauses;
    }

    @Override
    public void pause(boolean paused) {
        heard(new Message.Pause(localPlayerId(), paused));
    }

    private void heard(Message.Pause p) {
        pauses.heard(p);
        relay(p);
    }

    @Override
    public RestartVotes restartVotes() {
        return restartVotes;
    }

    @Override
    public void callRestart(long battle) {
        restartCall(localPlayerId(), battle);
    }

    private void restartCall(int caller, long battle) {
        String refusal = battle == Message.RestartCall.NEW_WORLD ? newWorldRefusal(caller) : null;
        Message.RestartVote v = refusal != null ? new Message.RestartVote(0, caller, battle, Message.RestartVote.REFUSED, 0, 0, refusal)
                : restartVotes.call(caller, battle, playerIds(), nowMs());
        if (v.state() == Message.RestartVote.REFUSED)
            tellPlayer(caller, v);
        else
            announce(v);
    }

    @Override
    public void answerRestart(int vote, boolean yes) {
        restartAnswer(localPlayerId(), vote, yes);
    }

    private void restartAnswer(int id, int vote, boolean yes) {
        Message.RestartVote v = restartVotes.answer(id, vote, yes, playerIds(), nowMs());
        if (v != null)
            closed(v);
    }

    @Override
    public void checkRestart(String refusal) {
        Message.RestartVote v = refusal != null ? restartVotes.cancel(refusal) : restartVotes.check(playerIds(), nowMs());
        if (v != null)
            closed(v);
    }

    /** A vote's result for every PC; a new world's that passed sends every PC back to the map step. */
    private void closed(Message.RestartVote v) {
        announce(v);
        if (v.state() == Message.RestartVote.PASSED && v.battle() == Message.RestartCall.NEW_WORLD)
            newWorld();
    }

    /** Why the setup can't go back to the map step for a new world now; null when it can (spec §5). */
    private String newWorldRefusal(int caller) {
        if (caller != localPlayerId())
            return "Only the host proposes a new world.";
        if (factions == null || !step.confirmed())
            return "The map isn't confirmed yet: generate again instead.";
        if (factions.initialized() || deferred != null || settleWorld != null)
            return "The world is being initialized.";
        return null;
    }

    /**
     * Host, a vote for a new world passed: every PC heard it in this order and goes back to the map step the same way;
     * this PC's picks are kept without a location, and the host builds again at the same size.
     */
    private void newWorld() {
        if (factions != null && factions.ownPick() != null)
            keptPick = factions.ownPick().at(FactionPick.NONE, FactionPick.NONE);
        factions = null;
        settleWorld = null;
        sentPicks = List.of(); // the new factions step starts with nobody ready, and no notice says so
        sentProgress = List.of();
        step.reopen();
        build(step.size());
        changed();
    }

    /** A new world's open vote ends when the host goes on without it (Initialize World, Build World). */
    private void callOffNewWorld() {
        RestartTally open = restartVotes.open();
        if (open != null && open.battle() == Message.RestartCall.NEW_WORLD)
            announce(restartVotes.cancel("The host went on with this world."));
    }

    @Override
    public FactionPick keptPick() {
        return keptPick;
    }

    @Override
    public TitlesMode titles() {
        return titles;
    }

    /** A vote's opening or result: every PC hears it, this one too, in the host's order. */
    private void announce(Message.RestartVote v) {
        restartVotes.heard(v);
        relay(v);
    }

    /** A message for player {@code id} only: heard here when it is the host's own player. */
    private void tellPlayer(int id, Message.RestartVote v) {
        if (id == localPlayerId()) {
            restartVotes.heard(v);
            return;
        }
        for (Map.Entry<Integer, Integer> p : joined.entrySet())
            if (p.getValue() == id)
                node.send(p.getKey(), v);
    }

    /** Every player in the session now, the host first: the voters (spec §8). */
    private List<Integer> playerIds() {
        List<Integer> ids = new ArrayList<>(players.size());
        for (LobbyPlayer p : players)
            ids.add(p.id());
        return ids;
    }

    private void received(int peer, Message m) {
        if (beforeRestarted.contains(peer)) { // the old session's messages, still in flight at a hot-join restart
            if (m instanceof Message.Restarted)
                beforeRestarted.remove(peer);
            return;
        }
        if (candidate != null && peer == candidate.peer) {
            fromCandidate(m);
            return;
        }
        if (coopEnteringBefore(peer)) { // co-op: let in, the host's game not yet sent: only its leaving counts
            if (!(m instanceof Message.Chat)) {
                notes.add(coopEntering.name + ", who was joining, sent " + m.getClass().getSimpleName() + ": the join ends");
                node.disconnect(peer);
                coopAbandoned();
            }
            return;
        }
        Integer id = joined.get(peer);
        switch (m) {
            case Message.BuildReady b when id != null -> {
                if (step.onBuildReady(id, b.buildId()))
                    changed();
            }
            case Message.MapResult r when id != null -> {
                if (step.onResult(id, r.genId(), r.hash(), r.status()))
                    changed();
            }
            case Message.Ready r when id != null && factions != null -> {
                if (factions.onReady(id, r.ready()))
                    picksChanged();
            }
            case Message.Pick p when id != null && factions != null -> {
                if (factions.onPick(id, p.pick()))
                    picksChanged();
            }
            // sent before that PC heard a vote for a new world pass: the old world's, dropped (spec §5)
            case Message.Pick p when id != null -> {}
            case Message.Ready r when id != null -> {}
            case Message.Loaded l when id != null && factions != null -> {
                if (factions.onLoaded(id, l.transfer(), l.hash()))
                    progressChanged();
            }
            case Message.StartSpot s when id != null && coopEntering != null && id == coopEntering.id && coopEnteringSent ->
                coopEntered();
            case Message.StartSpot s when id != null && factions != null -> {
                if (factions.onStartSpot(id, s.transfer())) {
                    progressChanged();
                    goWhenReady();
                }
            }
            case Message.Stream s when id != null && link != null -> stream(peer, id, s);
            case Message.ViewAsk v when id != null && views != null -> view(id, v);
            case Message.ViewAnswer v when id != null && views != null -> view(id, v);
            case Message.ViewClose v when id != null && views != null -> view(id, v);
            case Message.ViewCity v when id != null && views != null -> view(id, v);
            case Message.ViewTape v when id != null && views != null -> view(id, v);
            case Message.ViewHashes v when id != null && views != null -> view(id, v);
            case Message.Report r when id != null -> {
                if (link != null)
                    report(id, r);
            }
            case Message.Cursor c when id != null -> {
                cursors.set(id, c.place(), c.x(), c.y());
                Message relayed = new Message.Cursor(id, c.place(), c.x(), c.y());
                for (Map.Entry<Integer, Integer> p : joined.entrySet())
                    if (p.getKey() != peer)
                        node.send(p.getKey(), relayed);
            }
            case Message.Pause p when id != null -> heard(new Message.Pause(id, p.paused()));
            // a battle's vote once the game runs; a new world's during the setup (spec §5)
            case Message.RestartCall c when id != null && (link != null || c.battle() == Message.RestartCall.NEW_WORLD) ->
                restartCall(id, c.battle());
            case Message.RestartAnswer a when id != null -> restartAnswer(id, a.vote(), a.yes());
            case Message.Chat c when id != null -> {
                chat.heard(id, players, c.text());
                relay(new Message.Chat(id, Chat.clean(c.text())));
            }
            case Message.Saved s when id != null && saveRound != null && s.number() == saveRound.order.number() -> {
                if (saveRound.report(id, s.hash(), s.problem().isEmpty() ? null : s.problem()))
                    saveDoneWhenComplete();
            }
            case Message.QuitAsk q when id != null && link != null -> {
                if (!quitAsked) {
                    quitAsked = true;
                    quitAsk = id;
                }
            }
            case Message.FreezeAsk q when id != null && link != null -> {
                if (!freezeAsks.contains(id) && !freezeTaken.contains(id))
                    freezeAsks.add(id);
            }
            case Message.Leave l when id != null -> {
                notes.add(name(id) + " left");
                node.disconnect(peer);
                removeJoined(peer);
            }
            case Message.Hello h when id == null -> hello(peer, h);
            case Message.Unsupported u when id == null -> {
                notes.add("peer " + peer + " runs protocol " + u.version() + ": refused (" + Refusal.WRONG_VERSION + ")");
                refuse(peer, Refusal.WRONG_VERSION);
            }
            default -> {
                // Anything else breaks the protocol: drop the PC.
                notes.add(peerName(peer) + " sent " + m.getClass().getSimpleName() + ", which doesn't belong here: dropped");
                node.disconnect(peer);
                removeJoined(peer);
            }
        }
    }

    /** A peer's piece: checked, fed to the engine, and its reports and hashes relayed to the other peers. */
    private void stream(int peer, int id, Message.Stream s) {
        String problem = s.pc() != factions.slotOf(id) ? "a stream of PC " + s.pc() + " from PC " + factions.slotOf(id) : link.problem(s);
        if (problem != null) {
            closedByPeer(id, name(id) + " sent a broken game stream: " + problem);
            return;
        }
        if (!link.in(s) || !EngineLink.relayed(s.kind()))
            return;
        for (Map.Entry<Integer, Integer> other : joined.entrySet())
            if (other.getKey() != peer && link.relays(s.pc(), factions.slotOf(other.getValue())))
                node.send(other.getKey(), s);
    }

    /** A peer's view message: routed by the host; one that breaks the protocol is noted and dropped. */
    private void view(int id, Message m) {
        String problem = views.received(factions.slotOf(id), m);
        if (problem != null)
            notes.add(name(id) + " sent a view message that doesn't fit, dropped: " + problem);
    }

    /** Sends to the PC in {@code slot}: the peer whose player has it. */
    private void sendToSlot(int slot, Message m) {
        for (Map.Entry<Integer, Integer> p : joined.entrySet())
            if (factions.slotOf(p.getValue()) == slot) {
                node.send(p.getKey(), m);
                return;
            }
        notes.add("a view message for slot " + slot + ", whose PC is gone: dropped");
    }

    private void removeJoined(int peer) {
        Integer id = joined.remove(peer);
        if (id == null)
            return;
        if (link != null) {
            gone(id);
            return;
        }
        if (factions != null && factions.initialized()) {
            // Their slot is in the world every PC loads: the game can't start without them (a resume can: spec §11).
            closedByPeer(id, name(id) + (factions.started() ? " left; the game can't go on without them."
                    : " left after the world was built; the game can't start without them."));
            return;
        }
        players.removeIf(p -> p.id() == id);
        cursors.removePlayer(id);
        step.remove(id);
        sendAll(new Message.Roster(players));
        changed();
        if (factions != null && factions.remove(id))
            picksChanged();
    }

    /**
     * Player {@code id}'s PC left the running game (spec §11 Disconnects): every PC holds at one step until this PC's
     * player chooses ({@link #chooseGone}). Nothing more comes from that PC, so nothing of it is relayed.
     */
    private void gone(int id) {
        Campaign.Player who = campaign == null ? null : campaign.inSlot(factions.slotOf(id));
        if (who != null && who.eliminated()) {
            spectatorGone(id, who.slot());
            return;
        }
        if (leavingFrozen.remove((Integer) id)) {
            frozenGone(id);
            return;
        }
        if (coop) {
            coopGone(id);
            return;
        }
        Departures.Gone g = new Departures.Gone(id, name(id), factions.slotOf(id));
        players.removeIf(p -> p.id() == id);
        cursors.removePlayer(id);
        long hold = departures.left(g, holdBase());
        views.gone(g.slot()); // an ask or a view they are in ends (SOS-82)
        notes.add(g.name() + " left at step " + link.step() + "; every PC holds at " + hold);
        sendAll(new Message.PlayerGone(id, hold));
        if (saveRound != null && saveRound.report(id, 0, "left the game")) // the open save waits for them no more
            saveDoneWhenComplete();
        changes++;
    }

    /**
     * Co-op (spec §5 Co-op): a joining player's PC left. Their city is everyone's and plays on, so nobody holds: they go
     * off the roster, and the host's pace stops waiting for their PC ({@code MpPlay} paces by the players left).
     */
    private void coopGone(int id) {
        coopGone(id, name(id) + " left the game. The city plays on.");
    }

    /**
     * Co-op: player {@code id} is out of the running game, their PC gone or dropped; every PC's chat says {@code notice}.
     * Their PC number is never given again in this game, so nothing of theirs still on its way can be taken for another's.
     */
    private void coopGone(int id, String notice) {
        int pc = factions.slotOf(id);
        notes.add(name(id) + " (PC " + pc + ") is out of the co-op game at step " + link.step());
        players.removeIf(p -> p.id() == id);
        cursors.removePlayer(id);
        link.gone(pc);
        coopDrops.gone(pc);
        if (coopEntering != null && coopEntering.id == id) {
            coopEntering = null; // the join ends with them: the others loaded the host's game, and play on
            coopEnteringPc = -1;
        }
        sendAll(new Message.Roster(players));
        notice(notice);
        if (saveRound != null && saveRound.report(id, 0, "left the game"))
            saveDoneWhenComplete();
        changes++;
    }

    /** A line in every PC's chat, this one's too. */
    private void notice(String text) {
        chat.notice(text);
        sendAll(new Message.Notice(text));
    }

    /**
     * Host, co-op: drops player {@code id}'s PC from the running game, telling it {@code why}; the city plays on without
     * it, and the player can join again.
     */
    private void coopDrop(int peer, int id, Refusal why, String notice) {
        notes.add(name(id) + " is dropped: " + why);
        refuse(peer, why);
        joined.remove(peer);
        coopGone(id, notice);
    }

    @Override
    public boolean dropIfDesyncing(int pc) {
        if (!coop || link == null || !coopDrops.desynced(pc))
            return false;
        for (Map.Entry<Integer, Integer> p : new ArrayList<>(joined.entrySet()))
            if (factions.slotOf(p.getValue()) == pc) {
                String name = name(p.getValue());
                coopDrop(p.getKey(), p.getValue(), Refusal.OUT_OF_SYNC, name + "'s game kept getting out of step, so it was"
                        + " dropped. The city plays on; " + name + " can join again.");
                return true;
            }
        return false;
    }

    /**
     * Player {@code id} left after their Leave and freeze save (SOS-194): no hold, as their human is frozen already or
     * about to be; the others see them off the roster.
     */
    private void frozenGone(int id) {
        int slot = factions.slotOf(id);
        notes.add(name(id) + " left frozen at step " + link.step());
        players.removeIf(p -> p.id() == id);
        cursors.removePlayer(id);
        views.gone(slot);
        sendAll(new Message.Roster(players));
        changes++;
    }

    /**
     * In play, a player's PC silent for {@link Departures#LOST_MS} with its connection open is lost: every PC holds as
     * for one gone, and waits. Heard again before the host chose, they are back, and the hold ends once nobody else is
     * in it (SOS-177). A spectator holds nobody.
     */
    private void checkSilence() {
        if (link == null || closed || departures.choice() != null)
            return;
        if (coop) {
            coopCheck();
            return;
        }
        for (Map.Entry<Integer, Integer> p : joined.entrySet()) {
            int id = p.getValue();
            long silent = node.silentMs(p.getKey());
            if (departures.lost(id)) {
                long hold = departures.holdStep();
                if (silent < Departures.BACK_MS && departures.back(id)) {
                    notes.add(name(id) + " is heard again at step " + link.step() + (departures.waiting() ? "" : "; the hold at " + hold + " ends"));
                    sendAll(new Message.PlayerBack(id, hold));
                    changes++;
                }
            } else if (silent >= Departures.LOST_MS && !inHold(id) && !spectator(id)) {
                Departures.Gone g = new Departures.Gone(id, name(id), factions.slotOf(id));
                long hold = departures.lost(g, holdBase(), nowMs() - silent);
                notes.add(g.name() + " silent for " + silent / 1000 + " s at step " + link.step() + "; every PC holds at " + hold);
                sendAll(new Message.PlayerLost(id, hold, silent));
                changes++;
            }
        }
    }

    /**
     * Co-op (spec §5 Co-op), in play: a PC silent for {@link Departures#LOST_MS}, or standing still while the host runs
     * ahead of it ({@link CoopDrops}), is dropped, and the city plays on; nobody holds for it, and it can join again.
     */
    private void coopCheck() {
        long now = nowMs();
        for (Map.Entry<Integer, Integer> p : new ArrayList<>(joined.entrySet())) {
            int id = p.getValue();
            int pc = factions.slotOf(id);
            CoopDrops.Why why = coopDrops.check(pc, link.step(), link.peerStep(pc), node.silentMs(p.getKey()), now);
            if (why == null)
                continue;
            String name = name(id);
            coopDrop(p.getKey(), id, Refusal.DROPPED, why == CoopDrops.Why.SILENT
                    ? name + " lost the connection, so their PC was dropped. The city plays on; " + name + " can join again."
                    : name + "'s game stopped keeping up, so their PC was dropped. The city plays on; " + name + " can join again.");
        }
    }

    @Override
    public int rttMs(int playerId) {
        for (Map.Entry<Integer, Integer> p : joined.entrySet())
            if (p.getValue() == playerId)
                return node.rttMs(p.getKey());
        return -1;
    }

    private boolean inHold(int id) {
        for (Departures.Gone g : departures.gone())
            if (g.playerId() == id)
                return true;
        return false;
    }

    private boolean spectator(int id) {
        Campaign.Player who = campaign == null ? null : campaign.inSlot(factions.slotOf(id));
        return who != null && who.eliminated();
    }

    /**
     * Host, Continue without them: a lost player's PC may still be there, so it is told it was removed and dropped, and
     * leaves as one gone does.
     */
    private void dropLost(Departures.Gone g) {
        for (Map.Entry<Integer, Integer> p : new ArrayList<>(joined.entrySet()))
            if (p.getValue() == g.playerId()) {
                refuse(p.getKey(), Refusal.REMOVED);
                joined.remove(p.getKey());
            }
        players.removeIf(p -> p.id() == g.playerId());
        cursors.removePlayer(g.playerId());
        views.gone(g.slot());
        if (saveRound != null && saveRound.report(g.playerId(), 0, "was removed"))
            saveDoneWhenComplete();
        notes.add(g.name() + ", lost, is removed");
    }

    /** A spectator's PC left: nobody holds and nobody is asked (spec §11); the engine hears of it from the next frame. */
    private void spectatorGone(int id, int slot) {
        notes.add(name(id) + ", a spectator, left at step " + link.step());
        chat.notice(name(id) + " stopped watching and left the game.");
        players.removeIf(p -> p.id() == id);
        cursors.removePlayer(id);
        views.gone(slot);
        spectatorsLeft.add(slot);
        sendAll(new Message.Roster(players));
        if (saveRound != null && saveRound.report(id, 0, "left the game"))
            saveDoneWhenComplete();
        changes++;
    }

    @Override
    public void dropSpectator(int slot) {
        for (Map.Entry<Integer, Integer> p : new ArrayList<>(joined.entrySet()))
            if (factions.slotOf(p.getValue()) == slot) {
                node.send(p.getKey(), new Message.Refused(Refusal.TOO_SLOW));
                node.disconnect(p.getKey());
                removeJoined(p.getKey());
                return;
            }
    }

    @Override
    public Integer takeSpectatorLeft() {
        return spectatorsLeft.poll();
    }

    @Override
    public void eliminated(int slot) {
        campaign = campaign.eliminating(slot);
    }

    @Override
    public Departures departures() {
        return departures;
    }

    @Override
    public void chooseGone(Departures.Choice choice) {
        if (!departures.waiting())
            throw new IllegalStateException("SOSGSGMP: a choice with no player gone, or chosen already");
        long hold = departures.holdStep();
        departures.chosen(hold, choice);
        sendAll(new Message.GoneChoice(hold, wire(choice)));
        changes++;
        if (choice == Departures.Choice.RETURN) {
            leave();
            closedReason = "You chose to return to the last save. Resume the campaign from Load Saved Lobby.";
        } else {
            for (Departures.Gone g : departures.gone())
                if (departures.lost(g.playerId()))
                    dropLost(g);
            campaign = choice == Departures.Choice.FREEZE ? campaign.freezing(slotsOf(departures.gone()))
                    : campaign.removing(slotsOf(departures.gone()));
        }
    }

    private static int wire(Departures.Choice c) {
        return switch (c) {
            case RETURN -> Message.GoneChoice.RETURN;
            case CONTINUE -> Message.GoneChoice.CONTINUE;
            case FREEZE -> Message.GoneChoice.FREEZE;
        };
    }

    static List<Integer> slotsOf(List<Departures.Gone> gone) {
        List<Integer> slots = new ArrayList<>();
        for (Departures.Gone g : gone)
            slots.add(g.slot());
        return slots;
    }

    /** Closes the setup for everyone because of player {@code id}: they left, or broke the protocol. */
    private void closedByPeer(int id, String reason) {
        leave();
        closedReason = reason;
    }

    /** A peer for the log: its player's name, or its peer number before it joined. */
    private String peerName(int peer) {
        Integer id = joined.get(peer);
        return id != null ? name(id) + " (peer " + peer + ")" : "peer " + peer;
    }

    @Override
    public void reportsTo(Path saves, Path logs) {
        reportsDir = saves;
        reportLogsDir = logs;
    }

    /** A piece of player {@code id}'s files: into their folders of this campaign's reports and logs. */
    private void report(int id, Message.Report r) {
        if (reportsDir == null)
            return;
        ReportStore store = reports.computeIfAbsent(id, i -> {
            String folder = campaign == null ? "new game" : DataLayout.folder(campaign.id());
            String player = factions.slotOf(i) + "-" + ReportStore.clean(name(i));
            return new ReportStore(reportsDir.resolve(folder).resolve(player), reportLogsDir.resolve(folder).resolve(player), name(i));
        });
        String line = store.accept(r);
        if (line != null)
            notes.add(line);
    }

    private String name(int id) {
        for (LobbyPlayer p : players)
            if (p.id() == id)
                return p.name();
        return "A player";
    }

    /** A player's progress after the build changed: count it, and send it to the joining PCs when it differs. */
    private void progressChanged() {
        changes++;
        List<FactionStep.PlayerProgress> now = factions.progress();
        if (now.isEmpty() || now.equals(sentProgress))
            return;
        sentProgress = now;
        sendAll(new Message.WorldPlayers(factions.transfer(), now));
    }

    /** The table of picks changed: count it, and send it to the joining PCs when it differs from what was sent. */
    private void picksChanged() {
        changes++;
        List<FactionStep.PlayerPick> now = factions.table();
        if (now.isEmpty() || now.equals(sentPicks))
            return;
        chat.readyChanged(sentPicks, now, players);
        sentPicks = now;
        sendAll(new Message.Picks(now));
    }

    /** A player's progress may have changed: count it, and tell the joining PCs if it did. */
    private void changed() {
        changes++;
        sendStatuses(false);
    }

    /** Sends every player's progress when it differs from what was sent last, or {@code always}. */
    private void sendStatuses(boolean always) {
        if (step.buildId() == 0)
            return;
        List<MapStep.PlayerStatus> now = step.statuses();
        if (!always && now.equals(sentStatuses))
            return;
        sentStatuses = now;
        sendAll(new Message.MapPlayers(step.buildId(), step.genId(), now));
    }

    /**
     * A hello after the start (hot-join, SOS-190): a running game takes it as a candidate, if its builds and files are
     * the host's, there is room and nobody else is joining; the host is then asked. Before the game runs, it is refused.
     * A removed player's key is taken as a new player's; an eliminated player's is refused. A new player is refused too
     * once the campaign lists {@link LobbySettings#MAX_PLAYERS} players, the removed ones included.
     */
    private void hello(int peer, Message.Hello h) {
        if (link == null || restartInfo != null && !beforeRestarted.isEmpty()) {
            refuseHello(peer, h, Refusal.STARTED);
            return;
        }
        Refusal refusal = builds.mismatch(h.builds());
        if (refusal == Refusal.WRONG_FILES) {
            notes.add(h.name() + " (peer " + peer + ") may not join: " + refusal);
            node.send(peer, new Message.Refused(refusal, builds.files().differences(h.builds().files())));
            node.disconnect(peer);
            return;
        }
        if (coop) {
            coopHello(peer, h, refusal);
            return;
        }
        Campaign.Player known = campaign == null ? null : campaign.player(h.playerKey());
        if (known != null && known.refused()) // removed, not eliminated: they join again as a new player (spec §11)
            known = null;
        if (refusal == null && known != null && !known.frozen()) // a frozen player comes back here (SOS-195)
            refusal = known.eliminated() ? Refusal.ELIMINATED : Refusal.STARTED; // theirs is the resume
        if (refusal == null && present(h.playerKey())) // not a key whose player left: a frozen one comes back (SOS-195)
            refusal = Refusal.ALREADY_JOINED;
        if (refusal == null && players.size() >= LobbySettings.MAX_PLAYERS)
            refusal = Refusal.GAME_FULL;
        // a new player adds an entry, and a campaign carries no more than MAX_PLAYERS, the removed ones included
        if (refusal == null && known == null && campaign != null && campaign.players().size() >= LobbySettings.MAX_PLAYERS)
            refusal = Refusal.GAME_FULL;
        if (refusal == null && candidate != null)
            refusal = Refusal.JOIN_BUSY;
        if (refusal != null) {
            refuseHello(peer, h, refusal);
            return;
        }
        // a player coming back keeps the campaign's name, whatever their game calls them now (SOS-196 G2)
        candidate = new Candidate(peer, nextPlayerId(), known == null ? h.name() : known.name(), h.playerKey(),
                known == null ? -1 : known.slot());
        node.send(peer, new Message.Welcome(candidate.id, new LobbySettings(difficulty, LobbySettings.MAX_PLAYERS)
                .withTitles(titles))); // a newcomer picks titles as the campaign's setting says (spec §5 Titles)
        node.send(peer, new Message.Running(known != null));
        notes.add(h.name() + (known == null ? " asks to join the running game" : " asks to come back from a freeze, slot " + known.slot()));
    }

    /**
     * Co-op (spec §5 Co-op): anyone may ask to join the running game, a player who left or was dropped as well as a new
     * one, while nobody else is joining, there is room and a PC number is left. The host is asked.
     */
    private void coopHello(int peer, Message.Hello h, Refusal refusal) {
        boolean known = campaign != null && campaign.player(h.playerKey()) != null;
        if (refusal == null && present(h.playerKey()))
            refusal = Refusal.ALREADY_JOINED;
        if (refusal == null && (players.size() >= LobbySettings.MAX_PLAYERS || !factions.coopRoom()
                || !known && campaign != null && campaign.players().size() >= LobbySettings.MAX_PLAYERS))
            refusal = Refusal.GAME_FULL;
        if (refusal == null && (candidate != null || coopEntering != null))
            refusal = Refusal.JOIN_BUSY;
        if (refusal != null) {
            refuseHello(peer, h, refusal);
            return;
        }
        candidate = new Candidate(peer, nextPlayerId(), h.name(), h.playerKey(), -1);
        node.send(peer, new Message.Welcome(candidate.id, new LobbySettings(difficulty, LobbySettings.MAX_PLAYERS).withTitles(titles)
                .withCoop(true)));
        node.send(peer, new Message.Running(false));
        notes.add(h.name() + (known ? " asks to join the running co-op game again" : " asks to join the running co-op game"));
    }

    @Override
    public int coopJoinAt(long hold, long startId, int seed) {
        if (!coop || link == null || candidate == null || !candidate.accepted || coopEntering != null)
            throw new IllegalStateException("SOSGSGMP: a co-op join without a player let in, or during another");
        int pc = factions.coopAdd(candidate.id);
        if (pc < 0)
            throw new IllegalStateException("SOSGSGMP: no PC number left for " + candidate.name);
        coopEntering = candidate;
        coopEnteringPc = pc;
        coopEnteringSent = false;
        candidate = null;
        keys.put(coopEntering.id, coopEntering.key);
        campaign = campaign.coopJoining(coopEntering.key, coopEntering.name, pc);
        sendAll(new Message.CoopJoin(coopEntering.id, pc, hold));
        List<FactionStep.PlayerSlot> slots = new ArrayList<>();
        for (LobbyPlayer p : players)
            slots.add(new FactionStep.PlayerSlot(p.id(), factions.slotOf(p.id())));
        slots.add(new FactionStep.PlayerSlot(coopEntering.id, pc));
        node.send(coopEntering.peer, new Message.CoopEnter(startId, seed, factions.transfer(), campaign, slots));
        notes.add(coopEntering.name + " joins the running co-op game as PC " + pc + "; every PC holds at step " + hold);
        changes++;
        return pc;
    }

    /**
     * Co-op: the host's game at the join's step goes to the newcomer too, who is a player from now: in the roster of
     * every PC, its own copy of the AI log from this step ({@link EngineLink#late}), and the host's pace.
     */
    private void coopEnteringResync(long step) {
        Candidate c = coopEntering;
        joined.put(c.peer, c.id);
        players.add(new LobbyPlayer(c.id, c.name, false));
        link.late(coopEnteringPc, step);
        coopDrops.playing(coopEnteringPc, nowMs());
        coopEnteringSent = true;
        sendAll(new Message.Roster(players)); // the newcomer's too: its load sets every player's PC
    }

    /** Co-op: whether {@code peer} is the newcomer's, let in, before the host's game went to it. */
    private boolean coopEnteringBefore(int peer) {
        return coopEntering != null && !coopEnteringSent && peer == coopEntering.peer;
    }

    /**
     * Co-op: the newcomer left before the host's game went to it. The others still hold for the join's step and load
     * the host's game there, which costs a moment and changes nothing; its PC number is never given again.
     */
    private void coopAbandoned() {
        coopEntering = null;
        coopEnteringPc = -1;
        changes++;
    }

    /** Co-op: the newcomer's PC loaded the host's game and plays: the join is over. */
    private void coopEntered() {
        String name = coopEntering.name;
        notes.add(name + " plays in the co-op game from step " + link.step());
        coopEntering = null;
        coopEnteringPc = -1;
        notice(name + " joined the game.");
        changes++;
    }

    /** Whether a player of this game with {@code key} is in it now. */
    private boolean present(long key) {
        for (LobbyPlayer p : players)
            if (keys.containsKey(p.id()) && keys.get(p.id()) == key)
                return true;
        return false;
    }

    /** An id no player of this game has had. */
    private int nextPlayerId() {
        int max = 0;
        for (LobbyPlayer p : players)
            max = Math.max(max, p.id());
        for (int id : keys.keySet())
            max = Math.max(max, id);
        for (int id : joined.values())
            max = Math.max(max, id);
        return max + 1;
    }

    /** The candidate's messages: its pick, or its leaving; anything else drops it. */
    private void fromCandidate(Message m) {
        switch (m) {
            case Message.JoinPick p when candidate.accepted -> candidatePick = p.pick();
            case Message.Chat c -> { } // the candidate isn't in the game's chat yet
            case Message.Leave l -> {
                notes.add(candidate.name + " stopped joining");
                node.disconnect(candidate.peer);
                candidate = null;
                candidatePick = null;
            }
            default -> {
                notes.add(candidate.name + ", who was joining, sent " + m.getClass().getSimpleName() + ": dropped");
                node.disconnect(candidate.peer);
                candidate = null;
                candidatePick = null;
            }
        }
    }

    @Override
    public String joinAsk() {
        return candidate != null && !candidate.accepted ? candidate.name : null;
    }

    @Override
    public String joining() {
        if (coopEntering != null)
            return coopEntering.name;
        return candidate != null && candidate.accepted ? candidate.name : null;
    }

    @Override
    public void answerJoin(Refusal refusal) {
        if (candidate == null || candidate.accepted)
            throw new IllegalStateException("SOSGSGMP: nobody waits for an answer to join");
        if (refusal != null) {
            notes.add(candidate.name + " may not join: " + refusal);
            refuse(candidate.peer, refusal);
            candidate = null;
            return;
        }
        candidate.accepted = true;
        node.send(candidate.peer, new Message.Start(false)); // its lobby hands over to a setup that waits for the snapshot
        notes.add(candidate.name + " may join");
    }

    @Override
    public void sendSnapshot(byte[] save) {
        if (candidate == null || !candidate.accepted)
            throw new IllegalStateException("SOSGSGMP: no accepted candidate for a snapshot");
        List<byte[]> pieces = Pieces.split(save);
        for (int i = 0; i < pieces.size(); i++)
            node.send(candidate.peer, new Message.SettlePart(i, pieces.size(), pieces.get(i)));
    }

    @Override
    public FactionPick takeJoinPick() {
        FactionPick p = candidatePick;
        candidatePick = null;
        return p;
    }

    @Override
    public void answerJoinPick(String problem) {
        if (candidate == null || !candidate.accepted)
            throw new IllegalStateException("SOSGSGMP: no candidate to answer");
        node.send(candidate.peer, new Message.JoinPicked(problem == null ? "" : problem));
    }

    @Override
    public boolean joinReturning() {
        return candidate != null && candidate.returningSlot >= 0;
    }

    @Override
    public SetupSession restart(int number, int slot, FactionPick pick, double credits, byte[] foundingSave) {
        if (candidate == null || !candidate.accepted || campaign == null || candidate.returningSlot >= 0)
            throw new IllegalStateException("SOSGSGMP: a restart without an accepted new player or a campaign");
        Campaign next = campaign.adding(candidate.key, candidate.name, slot);
        HostedSetup h = restartWith(new Message.Restart(number, next, candidate.id, pick, credits),
                candidate.name + " joins in slot " + slot + ": every PC restarts from campaign save " + number);
        h.sendNewcomerSave(foundingSave);
        return h;
    }

    @Override
    public SetupSession restartRejoin(int number, byte[] rejoinFiles) {
        if (candidate == null || !candidate.accepted || campaign == null || candidate.returningSlot < 0)
            throw new IllegalStateException("SOSGSGMP: a rejoin without an accepted frozen player or a campaign");
        int slot = candidate.returningSlot;
        List<byte[]> pieces = Pieces.split(rejoinFiles);
        for (int i = 0; i < pieces.size(); i++) { // before the restart: every PC's load reads them
            Message.RejoinPart part = new Message.RejoinPart(i, pieces.size(), pieces.get(i));
            sendAll(part);
            node.send(candidate.peer, part);
        }
        HostedSetup h = restartWith(Message.Restart.rejoin(number, campaign.thawing(slot), candidate.id, slot),
                candidate.name + " comes back in slot " + slot + ": every PC restarts from campaign save " + number);
        h.rejoinFiles = rejoinFiles.clone();
        return h;
    }

    @Override
    public byte[] rejoinFiles() {
        return rejoinFiles == null ? null : rejoinFiles.clone();
    }

    /** The restart to every PC and the candidate; the setup that takes over this connection, the candidate in it. */
    private HostedSetup restartWith(Message.Restart r, String note) {
        sendAll(r);
        node.send(candidate.peer, r);
        Map<Integer, Integer> joined2 = new HashMap<>(joined);
        joined2.put(candidate.peer, candidate.id);
        List<LobbyPlayer> players2 = new ArrayList<>(players);
        players2.add(new LobbyPlayer(candidate.id, candidate.name, false));
        Map<Integer, Long> keys2 = new HashMap<>(keys);
        keys2.put(candidate.id, candidate.key);
        Message.Roster roster = new Message.Roster(players2); // before the new slot map: every PC's load reads the players
        for (int peer : joined2.keySet())
            node.send(peer, roster);
        notes.add(note);
        replaced = true; // not left: the connection stays with the new setup, and this one sends nothing more
        LobbySettings s = LobbySettings.resuming(new LobbySettings.Resume(r.campaign(), r.number()));
        // a restart has nobody missing: nothing is frozen or removed at its start
        HostedSetup h = new HostedSetup(node, joined2, players2, keys2, world, factionWorld, s, chat, builds, joined2.keySet(), false);
        h.restartInfo = r;
        h.log = log; // the same file goes on (SOS-246)
        h.newcomerPeer = candidate.peer;
        return h;
    }

    /** The newcomer has no copy of the founding save: the host's, in pieces, after the slot map. */
    private void sendNewcomerSave(byte[] save) {
        List<byte[]> pieces = Pieces.split(save);
        for (int i = 0; i < pieces.size(); i++)
            node.send(newcomerPeer, new Message.WorldPart(factions.transfer(), i, pieces.size(), pieces.get(i)));
    }

    @Override
    public Message.Restart restartInfo() {
        return restartInfo;
    }

    @Override
    public boolean freezesMissing() {
        return freezeMissing;
    }

    /** A hello during play refused: the host's playtest log says who and why (SOS-241), the PC is told and dropped. */
    private void refuseHello(int peer, Message.Hello h, Refusal refusal) {
        notes.add(h.name() + " (peer " + peer + ") may not join: " + refusal);
        refuse(peer, refusal);
    }

    private void refuse(int peer, Refusal refusal) {
        node.send(peer, new Message.Refused(refusal));
        node.disconnect(peer);
    }

    private void sendAll(Message m) {
        for (int peer : joined.keySet())
            node.send(peer, m);
    }

    private boolean waitingToPlay() {
        return factions != null && factions.started() && link == null;
    }

    @Override
    public void play(EnginePort port) {
        if (factions == null || !factions.started() || link != null)
            throw new IllegalStateException("SOSGSGMP: play before the start, or twice");
        int pc = factions.slotOf(localPlayerId());
        link = new EngineLink(true, pc, pc, port);
        views = new ViewRequests(true, pc, pc, this::sendToSlot, System::nanoTime);
        if (coop)
            for (int id : joined.values())
                coopDrops.playing(factions.slotOf(id), nowMs());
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

    /**
     * Every PC there at the start gets the pieces of this PC's streams; a PC that joined the running game gets its own
     * copy of the AI log instead, and none of the streams that began before it came (co-op, {@link EngineLink#late}).
     */
    @Override
    public void exchange() {
        if (closed || replaced)
            return;
        List<Message.Stream> pieces = link.out();
        for (Map.Entry<Integer, Integer> p : joined.entrySet()) {
            int pc = factions.slotOf(p.getValue());
            if (!link.isLate(pc)) {
                for (Message.Stream s : pieces)
                    node.send(p.getKey(), s);
                continue;
            }
            for (Message.Stream s : link.takeLate(pc))
                node.send(p.getKey(), s);
        }
    }

    @Override
    public void resync(WorldResync r) {
        if (closed || link == null && !coopLanding())
            throw new IllegalStateException("SOSGSGMP: a resync outside the game");
        resyncTransfer++;
        if (coopEntering != null && !coopEnteringSent) // co-op: the join's step; the newcomer loads it too
            coopEnteringResync(r.step());
        List<byte[]> pieces = Pieces.split(r.pack());
        for (int i = 0; i < pieces.size(); i++)
            sendAll(new Message.Resync(resyncTransfer, r.step(), i, pieces.size(), pieces.get(i)));
        resync = r;
        changes++;
    }

    @Override
    public WorldResync takeResync() {
        WorldResync r = resync;
        resync = null;
        return r;
    }

    /** Co-op, the world loaded and the game not started: the host's landing goes to every PC as a resync (spec §5 Co-op). */
    private boolean coopLanding() {
        return coop && factions != null && factions.initialized() && !factions.started();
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
    public Campaign campaign() {
        return campaign;
    }

    @Override
    public void orderSave(SaveOrder order) {
        if (link == null || closed)
            throw new IllegalStateException("SOSGSGMP: a campaign save outside the game");
        if (saveRound != null)
            throw new IllegalStateException("SOSGSGMP: save " + order.number() + " while save " + saveRound.order.number() + " is open");
        List<Integer> ids = new ArrayList<>();
        for (LobbyPlayer p : players)
            ids.add(p.id());
        saveRound = new SaveRound(order, localPlayerId(), ids);
        saveOrder = order;
        sendAll(new Message.SaveAt(order));
        changes++;
    }

    @Override
    public SaveOrder takeSaveOrder() {
        SaveOrder o = saveOrder;
        saveOrder = null;
        return o;
    }

    @Override
    public void askQuit() {
        throw new IllegalStateException("SOSGSGMP: the host quits through its own campaign save");
    }

    @Override
    public int takeQuitAsk() {
        int id = quitAsk;
        quitAsk = -1;
        return id;
    }

    @Override
    public void askFreeze() {
        throw new IllegalStateException("SOSGSGMP: the host can't leave frozen: its leaving ends the session");
    }

    @Override
    public int takeFreezeAsk() {
        if (freezeAsks.isEmpty())
            return -1;
        int id = freezeAsks.remove(0);
        freezeTaken.add(id);
        return id;
    }

    @Override
    public int takeFrozenLeaver() {
        return toFreeze.isEmpty() ? -1 : toFreeze.remove(0);
    }

    @Override
    public void saved(int number, long hash, String problem) {
        if (saveRound == null || saveRound.order.number() != number)
            throw new IllegalStateException("SOSGSGMP: saved for order " + number + ", which isn't open");
        saveRound.report(localPlayerId(), hash, problem);
        saveDoneWhenComplete();
    }

    /** Every PC reported on the open save: every PC, this one too, gets the outcome and plays on. */
    private void saveDoneWhenComplete() {
        if (!saveRound.complete())
            return;
        String outcome = saveRound.outcome(this::name);
        doneNumber = saveRound.order.number();
        doneOutcome = outcome;
        int leaver = saveRound.order.quitter();
        // Leave and freeze (SOS-194): a leaver still here is frozen now and leaves without a hold; one who dropped
        // during the save is in the hold for them already, where the host chooses
        if (saveRound.order.freezes() && joined.containsValue(leaver)) {
            leavingFrozen.add(leaver);
            toFreeze.add(leaver);
            campaign = campaign.freezing(List.of(factions.slotOf(leaver)));
        }
        sendAll(new Message.SaveDone(doneNumber, outcome));
        saveRound = null;
        changes++;
    }

    @Override
    public String takeSaveDone(int number) {
        if (doneOutcome == null || doneNumber != number)
            return null;
        String o = doneOutcome;
        doneOutcome = null;
        return o;
    }

    @Override
    public void cursor(int place, int x, int y) {
        if (!closed && cursors.own(place, x, y, System.nanoTime()))
            sendAll(new Message.Cursor(localPlayerId(), place, x, y));
    }

    @Override
    public Cursors cursors() {
        return cursors;
    }

    @Override
    public boolean isHost() {
        return true;
    }

    @Override
    public int localPlayerId() {
        return step.localPlayerId();
    }

    @Override
    public List<LobbyPlayer> players() {
        return List.copyOf(players);
    }

    @Override
    public MapStep step() {
        return step;
    }

    @Override
    public void build(int size) {
        int buildId = step.build(size);
        sendAll(new Message.MapBuild(buildId, size));
        changes++;
        sendStatuses(true);
    }

    @Override
    public void built() {
        step.built(step.pendingBuild());
        changed();
        if (waiting != null) {
            MapOptions o = waiting;
            waiting = null;
            generateNow(o);
        }
    }

    /**
     * Opens the World generation window on every PC, then, once it shows: at the current size, generates here and sends
     * the generation and its terrain to every joining PC. At another size, every PC rebuilds its game first, and the
     * generation runs when this PC's rebuild is done ({@link #built}). A Generate while one waits to run changes nothing.
     */
    @Override
    public void generate(MapOptions options) {
        if (!options.isRandom() && !MapOptions.presetsAllowed(options.size()))
            throw new IllegalArgumentException("SOSGSGMP: map type '" + options.mapType() + "' at size " + options.size() + "; presets only at " + MapOptions.DEFAULT_SIZE);
        if (deferred != null)
            return;
        choices = options; // the panel shows the choices at once
        loadingGenId = 0;
        announceLoading(Loading.Kind.WORLD_GENERATION, ++loadingKey, "The host is generating the world.", true);
        afterLoadingShows(() -> generateNow(options));
    }

    private void generateNow(MapOptions options) {
        choices = options;
        if (options.size() != step.size()) {
            waiting = options;
            build(options.size());
            return;
        }
        int genId = step.generate(options);
        loadingGenId = genId;
        sendAll(new Message.MapGenerate(genId, step.buildId(), options.mapType(), options.latitude(), options.seed()));
        MapWorld.Terrain terrain = world.generate(options);
        step.generated(genId, terrain.hash(), MapStatus.OK);
        List<byte[]> pieces = Pieces.split(terrain.bytes());
        for (int i = 0; i < pieces.size(); i++)
            sendAll(new Message.MapTerrain(genId, i, pieces.size(), pieces.get(i)));
        changes++;
        sendStatuses(true);
    }

    @Override
    public MapOptions choices() {
        return choices;
    }

    @Override
    public void confirm() {
        step.confirm();
        sendAll(new Message.MapConfirm(step.genId(), step.confirmedHash()));
        world.lock();
        List<Integer> joiners = new ArrayList<>();
        for (LobbyPlayer p : players.subList(1, players.size()))
            joiners.add(p.id());
        factions = coop ? FactionStep.coopHost(step.localPlayerId(), joiners, factionWorld::locationProblem)
                : livingWorld ? FactionStep.host(step.localPlayerId(), joiners, factionWorld::locationProblem, factionWorld::settleProblem)
                : FactionStep.host(step.localPlayerId(), joiners, factionWorld::locationProblem);
        changed();
    }

    @Override
    public FactionStep factions() {
        return factions;
    }

    @Override
    public void pick(FactionPick pick) {
        if (factions == null)
            throw new IllegalStateException("SOSGSGMP: picks before the map is confirmed");
        factions.ownPick(pick);
        if (factions.onPick(step.localPlayerId(), pick))
            picksChanged();
    }

    @Override
    public void ready(boolean ready) {
        if (factions == null)
            throw new IllegalStateException("SOSGSGMP: ready before the map is confirmed");
        if (factions.onReady(step.localPlayerId(), ready))
            picksChanged();
    }

    @Override
    public String locationProblem(int x, int y) {
        if (factions == null)
            throw new IllegalStateException("SOSGSGMP: a location before the map is confirmed");
        return factions.locationProblem(x, y, factions.settling() ? factionWorld::settleProblem : factionWorld::locationProblem);
    }

    /**
     * Opens the World initialization window on every PC, then, once it shows: builds the world here (the game holds
     * this thread for a few seconds; nothing arrives meanwhile), locks the picks and sends every joining PC the slots and
     * the save in pieces. A build that fails locks nothing. An Initialize while one waits to run changes nothing.
     */
    @Override
    public void initialize() {
        if (factions == null || !(factions.canInitialize() || factions.canBuildForSettling()))
            throw new IllegalStateException("SOSGSGMP: the world can't be initialized now");
        if (deferred != null)
            return;
        callOffNewWorld();
        int key = ++loadingKey;
        if (factions.canBuildForSettling()) {
            announceLoading(Loading.Kind.WORLD_INITIALIZATION, key,
                    "Building the world. Every PC loads it, and every player picks their spot on it.", true);
            afterLoadingShows(() -> buildForSettlingNow(key));
            return;
        }
        announceLoading(Loading.Kind.WORLD_INITIALIZATION, key, "Initializing the world. Every PC loads it.", true);
        afterLoadingShows(() -> initializeNow(key));
    }

    /**
     * A living world's first Initialize (SOS-187), once the loading window shows: the world is built around a stand-in
     * capital for the host (SOS-214), every Ready goes, and every PC gets the save to settle on, this one too. The window
     * closes once it is sent: each PC's load shows the game's own loading screen.
     */
    private void buildForSettlingNow(int key) {
        if (factions == null || !factions.canBuildForSettling()) { // a player left meanwhile: the host presses again
            announceLoading(Loading.Kind.WORLD_INITIALIZATION, key, "", false);
            return;
        }
        List<FactionPick> humans = factions.humans();
        byte[] built = factionWorld.buildForSettling(titles.apply(humans.get(0), humans.get(0)), humans.size());
        factions.beginSettling();
        List<byte[]> pieces = Pieces.split(built);
        for (int i = 0; i < pieces.size(); i++)
            sendAll(new Message.SettlePart(i, pieces.size(), pieces.get(i)));
        settleWorld = built;
        announceLoading(Loading.Kind.WORLD_INITIALIZATION, key, "", false);
        picksChanged();
    }

    @Override
    public byte[] takeSettleWorld() {
        byte[] s = settleWorld;
        settleWorld = null;
        return s;
    }

    private void initializeNow(int key) {
        if (factions == null || !factions.canInitialize()) { // a player left meanwhile: the host initializes again
            announceLoading(Loading.Kind.WORLD_INITIALIZATION, key, "", false);
            return;
        }
        List<FactionPick> humans = titles.apply(factions.humans()); // who holds which titles (spec §5 Titles)
        byte[] built = factions.living() ? factionWorld.settle(humans, difficulty) : factionWorld.buildWorld(humans, difficulty);
        int transfer = factions.initialize();
        List<Campaign.Player> inCampaign = new ArrayList<>();
        for (LobbyPlayer p : players)
            inCampaign.add(new Campaign.Player(keys.get(p.id()), p.name(), factions.slotOf(p.id())));
        campaign = new Campaign(Campaign.idOf(built), Campaign.nameFor(players.get(0).name()), choices.seed(), difficulty, inCampaign,
                titles, coop);
        sendAll(new Message.SlotMap(transfer, factions.slotMap()));
        List<byte[]> pieces = Pieces.split(built);
        for (int i = 0; i < pieces.size(); i++)
            sendAll(new Message.WorldPart(transfer, i, pieces.size(), pieces.get(i)));
        save = built;
        progressChanged();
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
        progressChanged();
    }

    @Override
    public void startSpot() {
        factions.startSpot();
        progressChanged();
        goWhenReady();
    }

    /** Every PC loaded the same world and placed its landing party: the game starts on every PC. */
    private void goWhenReady() {
        if (!factions.canGo())
            return;
        factions.go();
        sendAll(new Message.Go(factions.transfer()));
        changes++;
    }

    @Override
    public void leave() {
        if (closed)
            return;
        sendAll(new Message.Leave());
        node.close();
        closed = true;
        closedReason = "You closed the game.";
        changes++;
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
