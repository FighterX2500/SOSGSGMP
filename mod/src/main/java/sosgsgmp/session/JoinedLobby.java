package sosgsgmp.session;

import java.io.IOException;
import java.util.List;

import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.lobby.LobbyState;
import sosgsgmp.log.SessionLog;
import sosgsgmp.net.ConditionedNode;
import sosgsgmp.net.Message;
import sosgsgmp.net.Node;
import sosgsgmp.net.RecordingNode;
import sosgsgmp.net.TcpNode;
import sosgsgmp.setup.FactionWorld;
import sosgsgmp.setup.MapWorld;

/** A lobby on another PC, joined over direct IP or Steam. */
public final class JoinedLobby implements LobbySession {

    private final Node node;
    /** The node, as the recorder sees it (SOS-248). */
    private final RecordingNode recording;
    private final String name;
    private final long playerKey;
    private final Builds builds;
    private LobbyState state = LobbyState.CONNECTING;
    private boolean handedOver;
    /** Hot-join (SOS-190): the game is under way, and the host is asked whether this PC joins it. */
    private boolean running;
    /** With {@link #running}: this PC's player is frozen in the campaign and comes back (SOS-195). */
    private boolean returning;
    /** The host's Start: a resume's missing players are frozen at the start, not removed. */
    private boolean freezeMissing;
    private List<LobbyPlayer> players = List.of();
    private LobbySettings settings;
    private int localId = -1;
    private String closedReason;
    private final Chat chat = new Chat();
    private int changes;
    /** The playtest log the setup carries on (SOS-246); null when none was kept. */
    private SessionLog log;

    /** Starts connecting to {@code host}:{@code port}; the outcome arrives through {@link #update()}. */
    public JoinedLobby(String host, int port, String name, long playerKey, Builds builds) throws IOException {
        this(TcpNode.connect(host, port), name, playerKey, builds);
    }

    /** Joins through a node that is reaching its host (a Steam lobby being entered); hello follows its connect. */
    public JoinedLobby(Node node, String name, long playerKey, Builds builds) {
        this.name = name;
        this.playerKey = playerKey;
        this.builds = builds;
        this.recording = new RecordingNode(ConditionedNode.wrapIfAsked(node)); // conditions: test runs only (SOS-175)
        this.node = recording;
    }

    /** Stops at Start: what follows is the setup's, read by the session this one hands over to. */
    @Override
    public void update() {
        Node.Event e;
        while ((state == LobbyState.CONNECTING || state == LobbyState.OPEN) && (e = node.poll()) != null) {
            switch (e) {
                case Node.Event.Connected c -> node.send(Node.HOST, new Message.Hello(name, playerKey, builds));
                case Node.Event.Received r -> {
                    received(r.message());
                    changes++;
                }
                case Node.Event.Disconnected d -> {
                    if (d.peer() == Node.HOST)
                        close(localId < 0 ? d.reason() : "Lost the connection to the host. " + d.reason());
                }
            }
        }
    }

    @Override
    public Chat chat() {
        return chat;
    }

    @Override
    public void say(String text) {
        String out = chat.outgoing(text, System.nanoTime());
        if (out != null)
            node.send(Node.HOST, new Message.Chat(localId, out));
    }

    private void received(Message m) {
        switch (m) {
            case Message.Welcome w -> {
                localId = w.yourId();
                settings = w.settings();
                state = LobbyState.OPEN;
            }
            case Message.Roster r -> players = r.players();
            case Message.Chat c -> chat.heard(c.playerId(), players, c.text());
            case Message.Refused f -> close(f.text());
            case Message.Start s when s.freezeMissing() && (settings == null || settings.resume() == null) ->
                    close("The host started a game that freezes missing players, but this lobby resumes no campaign.");
            case Message.Start s -> {
                state = LobbyState.STARTED;
                freezeMissing = s.freezeMissing(); // every PC freezes or removes as the host chose
            }
            case Message.Running r -> { // hot-join (SOS-190): the host is asked whether this PC joins, or comes back (SOS-195)
                running = true;
                returning = r.returning();
            }
            case Message.Leave l -> close("The host closed the lobby.");
            case Message.Unsupported u -> close("The host runs another version of the mod (protocol " + u.version() + ").");
            case Message.Hello h -> close("The host sent a message only a joining PC sends.");
            default -> close("The host sent a setup message before it started the lobby.");
        }
    }

    private void close(String reason) {
        node.close();
        state = LobbyState.CLOSED;
        closedReason = reason;
        changes++;
    }

    /** Hot-join: the host's game is under way, and the host is asked whether this PC joins it. */
    @Override
    public boolean running() {
        return running;
    }

    @Override
    public boolean returning() {
        return returning;
    }

    @Override
    public LobbyState state() {
        return state;
    }

    @Override
    public List<LobbyPlayer> players() {
        return players;
    }

    @Override
    public LobbySettings settings() {
        return settings;
    }

    @Override
    public int localPlayerId() {
        return localId;
    }

    @Override
    public boolean isHost() {
        return false;
    }

    @Override
    public boolean canStart() {
        return false;
    }

    @Override
    public void start(boolean freezeMissing) {
        throw new IllegalStateException("SOSGSGMP: only the host starts the lobby");
    }

    @Override
    public void leave() {
        if (state == LobbyState.CLOSED || handedOver)
            return;
        node.send(Node.HOST, new Message.Leave());
        close("You left the lobby.");
    }

    @Override
    public SetupSession handOver(MapWorld world, FactionWorld factions) {
        if (state != LobbyState.STARTED || handedOver)
            throw new IllegalStateException("SOSGSGMP: only a started lobby hands over, once (state " + state + ", handed over " + handedOver + ")");
        handedOver = true;
        JoinedSetup s = new JoinedSetup(node, localId, players, world, factions, settings.resume(),
                settings.livingWorld(), settings.titles(), settings.coop(), settings.fromSave() != null, chat, builds, running,
                freezeMissing);
        s.keepLog(log);
        return s;
    }

    @Override
    public void keepLog(SessionLog log) {
        this.log = log;
        recording.recordTo(log == null ? null : log.recorder());
    }

    @Override
    public String network() {
        return node.describe();
    }

    @Override
    public int changes() {
        return changes;
    }

    @Override
    public String closedReason() {
        return closedReason;
    }
}
