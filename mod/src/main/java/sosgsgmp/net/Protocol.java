package sosgsgmp.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.CampaignRecord;
import sosgsgmp.campaign.SaveOrder;
import sosgsgmp.lobby.Lobby;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.GameFiles;
import sosgsgmp.lobby.Refusal;
import sosgsgmp.setup.FactionPick;
import sosgsgmp.setup.FactionStep;
import sosgsgmp.setup.MapOptions;
import sosgsgmp.setup.MapStatus;
import sosgsgmp.setup.MapStep;
import sosgsgmp.setup.TitlesMode;

/**
 * Byte layout of {@link Message}s. Every message starts with the protocol version (a short) and its type (a byte),
 * so a PC can recognise and refuse another version; the layout of those two fields never changes.
 * {@link TcpNode} adds a 4-byte length in front of each message.
 */
public final class Protocol {

    /** Raise whenever any message's layout changes. */
    // 42: the engine's hash records carry the shared city's parts too (SOSDET hash format 11); 41: the city report's
    // parts (hash format 10)
    public static final int VERSION = 42;

    /** Largest message accepted, in bytes. */
    public static final int MAX_MESSAGE = 64 * 1024;

    private static final int HELLO = 1, WELCOME = 2, ROSTER = 3, REFUSED = 4, START = 5, LEAVE = 6;
    private static final int MAP_BUILD = 7, BUILD_READY = 8, MAP_GENERATE = 9, MAP_RESULT = 10, MAP_CONFIRM = 11, MAP_PLAYERS = 12;
    private static final int MAP_TERRAIN = 13;
    private static final int PICK = 14, PICKS = 15, SLOT_MAP = 16, WORLD_PART = 17, LOADED = 18, START_SPOT = 19, GO = 20, WORLD_PLAYERS = 21;
    private static final int CURSOR = 22, STREAM = 23, RESYNC = 24; // 25 was Save and exit's own message, until SOS-68
    private static final int SAVE_AT = 26, SAVED = 27, SAVE_DONE = 28;
    private static final int PLAYER_GONE = 29, GONE_CHOICE = 30, QUIT_ASK = 31;
    private static final int VIEW_ASK = 32, VIEW_ANSWER = 33, VIEW_CLOSE = 34, VIEW_CITY = 35, VIEW_HASHES = 36;
    private static final int CHAT = 37, PAUSE = 38, VIEW_TAPE = 39, READY = 40;
    private static final int REPORT = 41, LOADING = 42;
    private static final int PLAYER_LOST = 43, PLAYER_BACK = 44, HEARTBEAT = 45;
    private static final int SEQUENCED = 46, RESUME = 47, RESUMED = 48;
    private static final int SETTLE_PART = 49;
    private static final int RUNNING = 50, JOIN_PICK = 51, JOIN_PICKED = 52, RESTART = 53, RESTARTED = 54; // hot-join (SOS-190)
    private static final int FREEZE_ASK = 55; // freeze (SOS-194)
    private static final int REJOIN_PART = 56; // rejoin (SOS-195)
    private static final int RESTART_CALL = 57, RESTART_VOTE = 58, RESTART_ANSWER = 59; // a battle's restart by vote (SOS-231)
    private static final int COOP_JOIN = 60, COOP_ENTER = 61, NOTICE = 62; // co-op: a join while the game runs
    /** The longest chat notice the host sends, in characters. */
    private static final int MAX_NOTICE = 512;
    /** The bytes {@link Message.Sequenced} adds in front of its message: version, type and sequence number. */
    private static final int SEQUENCED_HEADER = 2 + 1 + 8;
    /** Largest frame on a connection: a message, or one wrapped in {@link Message.Sequenced} (SOS-178). */
    public static final int MAX_FRAME = MAX_MESSAGE + SEQUENCED_HEADER;
    /** The longest text of a loading window, in characters. */
    private static final int MAX_LOADING_TEXT = 256;
    /** The largest city a view carries, in bytes ({@link Message.ViewCity}). */
    public static final int MAX_VIEW_CITY = 512 * 1024 * 1024;
    /** The largest reason a viewer's PC ends its view for ({@link Message.ViewClose}): the engine's closed to lost step. */
    public static final int MAX_VIEW_CLOSE = 5;
    /** Largest piece of an engine stream in one message, in bytes: well under {@link #MAX_MESSAGE}. */
    public static final int MAX_STREAM_PIECE = 48 * 1024;
    /** The most mods a hello lists, and the longest name or version of one, in characters (SOS-159). */
    private static final int MAX_MODS = 255, MAX_MOD_TEXT = 256;
    /** The most lines of a refusal's detail, and the longest one, in characters (SOS-159). */
    private static final int MAX_REFUSAL_LINES = 16, MAX_REFUSAL_LINE = 1024;
    /** Longest reason a location was cleared, in characters. */
    private static final int MAX_REASON = 256;
    /** Longest outcome of a campaign save, in characters: a line per PC that didn't save. */
    private static final int MAX_OUTCOME = 4096;

    private Protocol() {}

    public static byte[] encode(Message m) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeShort(VERSION);
            switch (m) {
                case Message.Hello h -> {
                    out.writeByte(HELLO);
                    out.writeUTF(h.name());
                    out.writeLong(h.playerKey());
                    out.writeUTF(h.builds().game());
                    out.writeLong(h.builds().engine());
                    out.writeLong(h.builds().mod());
                    writeFiles(out, h.builds().files());
                }
                case Message.Welcome w -> {
                    out.writeByte(WELCOME);
                    out.writeInt(w.yourId());
                    out.writeUTF(w.settings().difficulty());
                    out.writeByte(w.settings().maxPlayers());
                    out.writeBoolean(w.settings().livingWorld());
                    out.writeByte(w.settings().titles().ordinal());
                    out.writeBoolean(w.settings().coop());
                    out.writeBoolean(w.settings().fromSave() != null);
                    if (w.settings().fromSave() != null)
                        out.writeUTF(w.settings().fromSave());
                    LobbySettings.Resume resume = w.settings().resume();
                    out.writeBoolean(resume != null);
                    if (resume != null) {
                        writeCampaign(out, resume.campaign());
                        out.writeInt(resume.number());
                    }
                }
                case Message.Roster r -> {
                    out.writeByte(ROSTER);
                    out.writeByte(r.players().size());
                    for (LobbyPlayer p : r.players()) {
                        out.writeInt(p.id());
                        out.writeUTF(p.name());
                        out.writeBoolean(p.host());
                    }
                }
                case Message.Refused f -> {
                    out.writeByte(REFUSED);
                    out.writeByte(f.reason().ordinal());
                    if (f.detail().size() > MAX_REFUSAL_LINES)
                        throw new IllegalArgumentException("SOSGSGMP: a refusal of " + f.detail().size() + " lines");
                    out.writeByte(f.detail().size());
                    for (String line : f.detail())
                        out.writeUTF(line);
                }
                case Message.Start s -> {
                    out.writeByte(START);
                    out.writeBoolean(s.freezeMissing());
                }
                case Message.Running r -> {
                    out.writeByte(RUNNING);
                    out.writeBoolean(r.returning());
                }
                case Message.Restarted r -> out.writeByte(RESTARTED);
                case Message.JoinPick p -> {
                    out.writeByte(JOIN_PICK);
                    writePick(out, p.pick());
                }
                case Message.JoinPicked p -> {
                    out.writeByte(JOIN_PICKED);
                    out.writeUTF(p.problem());
                }
                case Message.Restart r -> {
                    out.writeByte(RESTART);
                    out.writeInt(r.number());
                    writeCampaign(out, r.campaign());
                    out.writeInt(r.newcomerId());
                    out.writeInt(r.rejoinSlot());
                    if (!r.rejoins()) {
                        writePick(out, r.pick());
                        out.writeDouble(r.credits());
                    }
                }
                case Message.Leave l -> out.writeByte(LEAVE);
                case Message.QuitAsk q -> out.writeByte(QUIT_ASK);
                case Message.FreezeAsk q -> out.writeByte(FREEZE_ASK);
                case Message.RestartCall c -> {
                    out.writeByte(RESTART_CALL);
                    out.writeLong(c.battle());
                }
                case Message.RestartVote v -> {
                    out.writeByte(RESTART_VOTE);
                    out.writeInt(v.vote());
                    out.writeInt(v.callerId());
                    out.writeLong(v.battle());
                    out.writeByte(v.state());
                    out.writeShort(v.yes());
                    out.writeShort(v.voters());
                    out.writeUTF(v.reason());
                }
                case Message.RestartAnswer a -> {
                    out.writeByte(RESTART_ANSWER);
                    out.writeInt(a.vote());
                    out.writeBoolean(a.yes());
                }
                case Message.MapBuild b -> {
                    out.writeByte(MAP_BUILD);
                    out.writeInt(b.buildId());
                    out.writeShort(b.size());
                }
                case Message.BuildReady b -> {
                    out.writeByte(BUILD_READY);
                    out.writeInt(b.buildId());
                }
                case Message.MapGenerate g -> {
                    out.writeByte(MAP_GENERATE);
                    out.writeInt(g.genId());
                    out.writeInt(g.buildId());
                    out.writeUTF(g.mapType());
                    out.writeByte(g.latitude());
                    out.writeInt(g.seed());
                }
                case Message.MapTerrain t -> {
                    out.writeByte(MAP_TERRAIN);
                    writePiece(out, t.genId(), t.index(), t.count(), t.bytes());
                }
                case Message.MapResult r -> {
                    out.writeByte(MAP_RESULT);
                    out.writeInt(r.genId());
                    out.writeLong(r.hash());
                    out.writeByte(r.status().ordinal());
                }
                case Message.MapConfirm c -> {
                    out.writeByte(MAP_CONFIRM);
                    out.writeInt(c.genId());
                    out.writeLong(c.hash());
                }
                case Message.MapPlayers p -> {
                    out.writeByte(MAP_PLAYERS);
                    out.writeInt(p.buildId());
                    out.writeInt(p.genId());
                    out.writeByte(p.players().size());
                    for (MapStep.PlayerStatus s : p.players()) {
                        out.writeInt(s.playerId());
                        out.writeByte(s.state().ordinal());
                    }
                }
                case Message.Pick p -> {
                    out.writeByte(PICK);
                    writePick(out, p.pick());
                }
                case Message.Ready r -> {
                    out.writeByte(READY);
                    out.writeBoolean(r.ready());
                }
                case Message.Picks p -> {
                    out.writeByte(PICKS);
                    out.writeByte(p.picks().size());
                    for (FactionStep.PlayerPick pp : p.picks()) {
                        out.writeInt(pp.playerId());
                        writePick(out, pp.pick());
                        out.writeUTF(pp.refused() == null ? "" : pp.refused());
                        out.writeBoolean(pp.ready());
                    }
                }
                case Message.SlotMap s -> {
                    out.writeByte(SLOT_MAP);
                    out.writeInt(s.transfer());
                    writeSlots(out, s.slots());
                }
                case Message.WorldPart w -> {
                    out.writeByte(WORLD_PART);
                    writePiece(out, w.transfer(), w.index(), w.count(), w.bytes());
                }
                case Message.RejoinPart w -> {
                    out.writeByte(REJOIN_PART);
                    writePiece(out, 1, w.index(), w.count(), w.bytes()); // one per restart: its number is always 1
                }
                case Message.SettlePart w -> {
                    out.writeByte(SETTLE_PART);
                    writePiece(out, 1, w.index(), w.count(), w.bytes()); // one per setup: its number is always 1
                }
                case Message.Loaded l -> {
                    out.writeByte(LOADED);
                    out.writeInt(l.transfer());
                    out.writeLong(l.hash());
                }
                case Message.StartSpot s -> {
                    out.writeByte(START_SPOT);
                    out.writeInt(s.transfer());
                }
                case Message.WorldPlayers w -> {
                    out.writeByte(WORLD_PLAYERS);
                    out.writeInt(w.transfer());
                    out.writeByte(w.players().size());
                    for (FactionStep.PlayerProgress pp : w.players()) {
                        out.writeInt(pp.playerId());
                        out.writeByte(pp.progress().ordinal());
                    }
                }
                case Message.Go g -> {
                    out.writeByte(GO);
                    out.writeInt(g.transfer());
                }
                case Message.Stream s -> {
                    out.writeByte(STREAM);
                    out.writeByte(s.kind().ordinal());
                    out.writeByte(s.pc());
                    out.writeLong(s.offset());
                    out.writeLong(s.step());
                    out.writeInt(s.length());
                    out.write(s.bytes());
                }
                case Message.Cursor c -> {
                    out.writeByte(CURSOR);
                    out.writeInt(c.playerId());
                    out.writeShort(c.place()); // Cursors.OFF, WORLD or a city (SOS-58)
                    out.writeInt(c.x());
                    out.writeInt(c.y());
                }
                case Message.Pause p -> {
                    out.writeByte(PAUSE);
                    out.writeInt(p.playerId());
                    out.writeBoolean(p.paused());
                }
                case Message.Loading l -> {
                    out.writeByte(LOADING);
                    out.writeByte(l.kind());
                    out.writeLong(l.key());
                    out.writeUTF(l.text());
                    out.writeBoolean(l.open());
                }
                case Message.Chat c -> {
                    out.writeByte(CHAT);
                    out.writeInt(c.playerId());
                    out.writeUTF(c.text());
                }
                case Message.Resync r -> {
                    out.writeByte(RESYNC);
                    out.writeLong(r.step());
                    writePiece(out, r.transfer(), r.index(), r.count(), r.bytes());
                }
                case Message.SaveAt s -> {
                    out.writeByte(SAVE_AT);
                    SaveOrder o = s.order();
                    out.writeInt(o.number());
                    out.writeLong(o.step());
                    out.writeByte(o.kind().ordinal());
                    out.writeByte(o.keep());
                    writeCampaign(out, o.campaign());
                    out.writeBoolean(o.exit());
                    out.writeInt(o.quitter());
                }
                case Message.Saved s -> {
                    out.writeByte(SAVED);
                    out.writeInt(s.number());
                    out.writeLong(s.hash());
                    out.writeUTF(s.problem());
                }
                case Message.SaveDone d -> {
                    out.writeByte(SAVE_DONE);
                    out.writeInt(d.number());
                    out.writeUTF(d.outcome());
                }
                case Message.PlayerGone g -> {
                    out.writeByte(PLAYER_GONE);
                    out.writeInt(g.playerId());
                    out.writeLong(g.holdStep());
                }
                case Message.GoneChoice c -> {
                    out.writeByte(GONE_CHOICE);
                    out.writeLong(c.holdStep());
                    out.writeByte(c.choice());
                }
                case Message.PlayerLost l -> {
                    out.writeByte(PLAYER_LOST);
                    out.writeInt(l.playerId());
                    out.writeLong(l.holdStep());
                    out.writeLong(l.silentMs());
                }
                case Message.PlayerBack b -> {
                    out.writeByte(PLAYER_BACK);
                    out.writeInt(b.playerId());
                    out.writeLong(b.holdStep());
                }
                case Message.CoopJoin j -> {
                    out.writeByte(COOP_JOIN);
                    out.writeInt(j.playerId());
                    out.writeByte(j.pc());
                    out.writeLong(j.holdStep());
                }
                case Message.CoopEnter e -> {
                    out.writeByte(COOP_ENTER);
                    out.writeLong(e.startId());
                    out.writeInt(e.seed());
                    out.writeInt(e.transfer());
                    writeCampaign(out, e.campaign());
                    writeSlots(out, e.slots());
                }
                case Message.Notice n -> {
                    out.writeByte(NOTICE);
                    out.writeUTF(n.text());
                }
                case Message.Heartbeat h -> {
                    out.writeByte(HEARTBEAT);
                    out.writeLong(h.sentMs());
                    out.writeLong(h.echoMs());
                    out.writeInt(h.heldMs());
                    out.writeLong(h.received());
                }
                case Message.Sequenced q -> {
                    out.writeByte(SEQUENCED);
                    out.writeLong(q.seq());
                    out.write(encode(q.message()));
                }
                case Message.Resume r -> {
                    out.writeByte(RESUME);
                    out.writeLong(r.token());
                    out.writeLong(r.received());
                    out.writeInt(r.attempt());
                }
                case Message.Resumed r -> {
                    out.writeByte(RESUMED);
                    out.writeLong(r.received());
                }
                case Message.ViewAsk a -> {
                    out.writeByte(VIEW_ASK);
                    out.writeByte(a.viewer());
                    out.writeByte(a.owner());
                }
                case Message.ViewAnswer a -> {
                    out.writeByte(VIEW_ANSWER);
                    out.writeByte(a.viewer());
                    out.writeByte(a.owner());
                    out.writeBoolean(a.allowed());
                    out.writeUTF(a.reason());
                }
                case Message.ViewClose c -> {
                    out.writeByte(VIEW_CLOSE);
                    out.writeByte(c.viewer());
                    out.writeByte(c.why());
                }
                case Message.ViewCity c -> {
                    out.writeByte(VIEW_CITY);
                    out.writeByte(c.viewer());
                    out.writeLong(c.step());
                    out.writeInt(c.total());
                    out.writeInt(c.offset());
                    byte[] data = c.bytes();
                    out.writeInt(data.length);
                    out.write(data);
                }
                case Message.ViewHashes h -> {
                    out.writeByte(VIEW_HASHES);
                    out.writeByte(h.viewer());
                    byte[] data = h.bytes();
                    out.writeInt(data.length);
                    out.write(data);
                }
                case Message.ViewTape t -> {
                    out.writeByte(VIEW_TAPE);
                    out.writeByte(t.viewer());
                    byte[] data = t.bytes();
                    out.writeInt(data.length);
                    out.write(data);
                }
                case Message.Report r -> {
                    out.writeByte(REPORT);
                    out.writeUTF(r.name());
                    out.writeLong(r.total());
                    out.writeLong(r.offset());
                    byte[] data = r.bytes();
                    out.writeInt(data.length);
                    out.write(data);
                }
                case Message.Unsupported u -> throw new IllegalArgumentException("SOSGSGMP: can't send a message of protocol version " + u.version());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: writing to memory failed", e);
        }
        return bytes.toByteArray();
    }

    /**
     * {@code encoded}, one message's bytes from {@link #encode}, as the {@link Message.Sequenced} with number {@code seq}:
     * the same bytes {@code encode} would make, without encoding the message again (SOS-178).
     */
    public static byte[] sequenced(long seq, byte[] encoded) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(SEQUENCED_HEADER + encoded.length);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeShort(VERSION);
            out.writeByte(SEQUENCED);
            out.writeLong(seq);
            out.write(encoded);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Reads one message; throws {@link IOException} when it is malformed. */
    public static Message decode(byte[] bytes) throws IOException {
        if (bytes.length > MAX_FRAME)
            throw new IOException("SOSGSGMP: message of " + bytes.length + " bytes is over the limit of " + MAX_FRAME);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        int version = in.readUnsignedShort();
        if (version != VERSION)
            return new Message.Unsupported(version);
        int type = in.readUnsignedByte();
        if (type == SEQUENCED) {
            long seq = in.readLong();
            if (seq < 1)
                throw new IOException("SOSGSGMP: sequence number " + seq);
            byte[] inner = java.util.Arrays.copyOfRange(bytes, SEQUENCED_HEADER, bytes.length);
            if (inner.length > MAX_MESSAGE)
                throw new IOException("SOSGSGMP: message of " + inner.length + " bytes is over the limit of " + MAX_MESSAGE);
            Message m = decode(inner);
            if (m instanceof Message.Sequenced || m instanceof Message.Unsupported)
                throw new IOException("SOSGSGMP: sequenced message " + seq + " holds " + m);
            return new Message.Sequenced(seq, m);
        }
        Message m = switch (type) {
            case HELLO -> new Message.Hello(name(in), in.readLong(), new Builds(in.readUTF(), in.readLong(), in.readLong(), files(in)));
            case WELCOME -> new Message.Welcome(in.readInt(), settings(in));
            case ROSTER -> roster(in);
            case REFUSED -> new Message.Refused(refusal(in.readUnsignedByte()), refusalDetail(in));
            case START -> new Message.Start(in.readBoolean());
            case RUNNING -> new Message.Running(in.readBoolean());
            case RESTARTED -> new Message.Restarted();
            case JOIN_PICK -> new Message.JoinPick(pick(in));
            case JOIN_PICKED -> new Message.JoinPicked(text(in, MAX_REASON, "join problem"));
            case RESTART -> restart(in);
            case LEAVE -> new Message.Leave();
            case MAP_BUILD -> new Message.MapBuild(number(in, "build"), size(in));
            case BUILD_READY -> new Message.BuildReady(number(in, "build"));
            case MAP_GENERATE -> new Message.MapGenerate(number(in, "generation"), number(in, "build"), mapType(in), latitude(in), seed(in));
            case MAP_TERRAIN -> {
                Piece p = piece(in, "generation", "terrain");
                yield new Message.MapTerrain(p.number(), p.index(), p.count(), p.data());
            }
            case MAP_RESULT -> new Message.MapResult(number(in, "generation"), in.readLong(), status(in.readUnsignedByte()));
            case MAP_CONFIRM -> new Message.MapConfirm(number(in, "generation"), in.readLong());
            case MAP_PLAYERS -> mapPlayers(in);
            case PICK -> new Message.Pick(pick(in));
            case READY -> new Message.Ready(in.readBoolean());
            case PICKS -> picks(in);
            case SLOT_MAP -> slotMap(in);
            case WORLD_PART -> {
                Piece p = piece(in, "transfer", "world");
                yield new Message.WorldPart(p.number(), p.index(), p.count(), p.data());
            }
            case REJOIN_PART -> {
                Piece p = piece(in, "rejoin", "rejoin world");
                yield new Message.RejoinPart(p.index(), p.count(), p.data());
            }
            case SETTLE_PART -> {
                Piece p = piece(in, "settling", "settling world");
                yield new Message.SettlePart(p.index(), p.count(), p.data());
            }
            case LOADED -> new Message.Loaded(number(in, "transfer"), in.readLong());
            case START_SPOT -> new Message.StartSpot(number(in, "transfer"));
            case WORLD_PLAYERS -> worldPlayers(in);
            case GO -> new Message.Go(number(in, "transfer"));
            case STREAM -> stream(in);
            case CURSOR -> new Message.Cursor(playerId(in), cursorPlace(in.readShort()), in.readInt(), in.readInt());
            case PAUSE -> new Message.Pause(playerId(in), in.readBoolean());
            case LOADING -> loading(in);
            case CHAT -> new Message.Chat(playerId(in), text(in, sosgsgmp.session.Chat.MAX_TEXT, "chat message"));
            case RESYNC -> {
                long step = step(in, "resync");
                Piece p = piece(in, "transfer", "resync");
                yield new Message.Resync(p.number(), step, p.index(), p.count(), p.data());
            }
            case SAVE_AT -> saveAt(in);
            case SAVED -> new Message.Saved(number(in, "save"), in.readLong(), text(in, MAX_REASON, "save problem"));
            case SAVE_DONE -> new Message.SaveDone(number(in, "save"), text(in, MAX_OUTCOME, "save outcome"));
            case PLAYER_GONE -> new Message.PlayerGone(playerId(in), step(in, "player gone hold"));
            case GONE_CHOICE -> {
                long hold = step(in, "gone choice hold");
                int choice = in.readUnsignedByte();
                if (choice > Message.GoneChoice.FREEZE)
                    throw new IOException("SOSGSGMP: gone choice " + choice);
                yield new Message.GoneChoice(hold, choice);
            }
            case PLAYER_LOST -> new Message.PlayerLost(playerId(in), step(in, "player lost hold"), step(in, "player lost silence"));
            case PLAYER_BACK -> new Message.PlayerBack(playerId(in), step(in, "player back hold"));
            case COOP_JOIN -> {
                int id = playerId(in);
                int pc = in.readUnsignedByte();
                if (pc < 1 || pc >= LobbySettings.MAX_SLOTS)
                    throw new IOException("SOSGSGMP: a co-op join as PC " + pc);
                yield new Message.CoopJoin(id, pc, step(in, "co-op join hold"));
            }
            case COOP_ENTER -> {
                long startId = in.readLong();
                int seed = in.readInt();
                int transfer = number(in, "transfer");
                Campaign campaign = campaign(in);
                yield new Message.CoopEnter(startId, seed, transfer, campaign, slots(in));
            }
            case NOTICE -> new Message.Notice(text(in, MAX_NOTICE, "notice"));
            case HEARTBEAT -> new Message.Heartbeat(in.readLong(), in.readLong(), in.readInt(), received(in));
            case RESUME -> {
                long token = in.readLong();
                long received = received(in);
                int attempt = in.readInt();
                if (attempt < 0)
                    throw new IOException("SOSGSGMP: connection attempt " + attempt);
                yield new Message.Resume(token, received, attempt);
            }
            case RESUMED -> {
                long received = in.readLong();
                if (received < -1)
                    throw new IOException("SOSGSGMP: resumed after " + received + " messages");
                yield new Message.Resumed(received);
            }
            case QUIT_ASK -> new Message.QuitAsk();
            case FREEZE_ASK -> new Message.FreezeAsk();
            case RESTART_CALL -> new Message.RestartCall(battle(in));
            case RESTART_VOTE -> restartVote(in);
            case RESTART_ANSWER -> new Message.RestartAnswer(number(in, "restart vote"), in.readBoolean());
            case VIEW_ASK -> new Message.ViewAsk(slot(in), slot(in));
            case VIEW_ANSWER -> new Message.ViewAnswer(slot(in), slot(in), in.readBoolean(), text(in, MAX_REASON, "view answer"));
            case VIEW_CLOSE -> {
                int viewer = slot(in);
                int why = in.readUnsignedByte();
                if (why > MAX_VIEW_CLOSE)
                    throw new IOException("SOSGSGMP: a view closed for reason " + why);
                yield new Message.ViewClose(viewer, why);
            }
            case VIEW_CITY -> viewCity(in);
            case VIEW_HASHES -> {
                int viewer = slot(in);
                yield new Message.ViewHashes(viewer, data(in, MAX_STREAM_PIECE, "view hashes"));
            }
            case VIEW_TAPE -> {
                int viewer = slot(in);
                yield new Message.ViewTape(viewer, data(in, MAX_STREAM_PIECE, "a battle's tape"));
            }
            case REPORT -> report(in);
            default -> throw new IOException("SOSGSGMP: unknown message type " + type);
        };
        if (in.available() > 0)
            throw new IOException("SOSGSGMP: " + in.available() + " extra bytes after message type " + type);
        return m;
    }

    private static String name(DataInputStream in) throws IOException {
        String n = in.readUTF();
        if (n.isEmpty() || n.length() > Lobby.MAX_NAME)
            throw new IOException("SOSGSGMP: player name of " + n.length() + " characters");
        return n;
    }

    private static LobbySettings settings(DataInputStream in) throws IOException {
        String difficulty = in.readUTF();
        int max = in.readUnsignedByte();
        boolean livingWorld = in.readBoolean();
        TitlesMode titles = titles(in);
        boolean coop = in.readBoolean();
        String fromSave = in.readBoolean() ? in.readUTF() : null;
        LobbySettings.Resume resume = null;
        try {
            if (in.readBoolean())
                resume = new LobbySettings.Resume(campaign(in), in.readInt());
            return new LobbySettings(difficulty, max, resume, livingWorld, titles, coop, fromSave);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** A PC's game files (SOS-159): the game's hash, then each mod's name, version and hash, in load order. */
    private static void writeFiles(DataOutputStream out, GameFiles files) throws IOException {
        if (files.mods().size() > MAX_MODS)
            throw new IllegalArgumentException("SOSGSGMP: " + files.mods().size() + " mods, over the " + MAX_MODS + " a hello lists");
        out.writeLong(files.game());
        out.writeByte(files.mods().size());
        for (GameFiles.Mod m : files.mods()) {
            out.writeUTF(m.name());
            out.writeUTF(m.version());
            out.writeLong(m.hash());
        }
    }

    private static GameFiles files(DataInputStream in) throws IOException {
        long game = in.readLong();
        int n = in.readUnsignedByte();
        List<GameFiles.Mod> mods = new ArrayList<>(n);
        for (int i = 0; i < n; i++)
            mods.add(new GameFiles.Mod(text(in, MAX_MOD_TEXT, "mod name"), text(in, MAX_MOD_TEXT, "mod version"), in.readLong()));
        return new GameFiles(game, mods);
    }

    private static List<String> refusalDetail(DataInputStream in) throws IOException {
        int n = in.readUnsignedByte();
        if (n > MAX_REFUSAL_LINES)
            throw new IOException("SOSGSGMP: a refusal of " + n + " lines");
        List<String> lines = new ArrayList<>(n);
        for (int i = 0; i < n; i++)
            lines.add(text(in, MAX_REFUSAL_LINE, "refusal line"));
        return lines;
    }

    private static String text(DataInputStream in, int max, String what) throws IOException {
        String s = in.readUTF();
        if (s.length() > max)
            throw new IOException("SOSGSGMP: " + what + " of " + s.length() + " characters");
        return s;
    }

    /** A loading window's opening or closing (SOS-158). */
    private static Message.Loading loading(DataInputStream in) throws IOException {
        int kind = in.readUnsignedByte();
        if (kind >= sosgsgmp.session.Loading.Kind.values().length)
            throw new IOException("SOSGSGMP: a loading window of kind " + kind);
        long key = in.readLong();
        if (key < 0)
            throw new IOException("SOSGSGMP: a loading window of key " + key);
        return new Message.Loading(kind, key, text(in, MAX_LOADING_TEXT, "loading text"), in.readBoolean());
    }

    /** A campaign as save orders and resume lobbies carry it (SOS-64). */
    private static void writeCampaign(DataOutputStream out, Campaign c) throws IOException {
        out.writeLong(c.id());
        out.writeUTF(c.name());
        out.writeInt(c.seed());
        out.writeUTF(c.difficulty());
        out.writeByte(c.titles().ordinal());
        out.writeBoolean(c.coop());
        out.writeByte(c.players().size());
        for (Campaign.Player p : c.players()) {
            out.writeLong(p.key());
            out.writeUTF(p.name());
            out.writeByte(p.slot());
            out.writeBoolean(p.removed());
            out.writeBoolean(p.eliminated());
            out.writeBoolean(p.frozen());
        }
    }

    private static Campaign campaign(DataInputStream in) throws IOException {
        long id = in.readLong();
        String name = text(in, Campaign.MAX_NAME, "campaign name");
        int seed = in.readInt();
        String difficulty = in.readUTF();
        TitlesMode titles = titles(in);
        boolean coop = in.readBoolean();
        int n = players(in, "campaign");
        List<Campaign.Player> players = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            long key = in.readLong();
            String name2 = name(in);
            int slot = in.readUnsignedByte();
            if (slot >= LobbySettings.MAX_SLOTS)
                throw new IOException("SOSGSGMP: campaign slot " + slot);
            boolean removed = in.readBoolean();
            boolean eliminated = in.readBoolean();
            boolean frozen = in.readBoolean();
            if (frozen && removed)
                throw new IOException("SOSGSGMP: campaign player in slot " + slot + " both frozen and removed");
            players.add(new Campaign.Player(key, name2, slot, removed, eliminated, frozen));
        }
        try {
            return new Campaign(id, name, seed, difficulty, players, titles, coop);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static Message.SaveAt saveAt(DataInputStream in) throws IOException {
        int number = number(in, "save");
        long step = step(in, "save");
        int kind = in.readUnsignedByte();
        CampaignRecord.Kind[] kinds = CampaignRecord.Kind.values();
        if (kind >= kinds.length)
            throw new IOException("SOSGSGMP: unknown save kind " + kind);
        int keep = in.readUnsignedByte();
        Campaign campaign = campaign(in);
        boolean exit = in.readBoolean();
        int quitter = in.readInt();
        try {
            return new Message.SaveAt(new SaveOrder(number, step, kinds[kind], keep, campaign, exit, quitter));
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static Message.Roster roster(DataInputStream in) throws IOException {
        int n = in.readUnsignedByte();
        if (n < 1 || n > LobbySettings.MAX_PLAYERS)
            throw new IOException("SOSGSGMP: roster of " + n + " players");
        List<LobbyPlayer> players = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = in.readInt();
            String name = name(in);
            boolean host = in.readBoolean();
            if (id < 0)
                throw new IOException("SOSGSGMP: player id " + id);
            players.add(new LobbyPlayer(id, name, host));
        }
        return new Message.Roster(players);
    }

    private static Message.Restart restart(DataInputStream in) throws IOException {
        int number = number(in, "save");
        sosgsgmp.campaign.Campaign c = campaign(in);
        int id = playerId(in);
        int rejoinSlot = in.readInt();
        if (rejoinSlot < Message.Restart.NO_REJOIN || rejoinSlot >= LobbySettings.MAX_SLOTS)
            throw new IOException("SOSGSGMP: restart rejoining slot " + rejoinSlot);
        FactionPick pick = rejoinSlot == Message.Restart.NO_REJOIN ? pick(in) : null;
        double credits = rejoinSlot == Message.Restart.NO_REJOIN ? in.readDouble() : 0;
        try {
            return new Message.Restart(number, c, id, pick, credits, rejoinSlot);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static Refusal refusal(int ordinal) throws IOException {
        Refusal[] all = Refusal.values();
        if (ordinal >= all.length)
            throw new IOException("SOSGSGMP: unknown refusal " + ordinal);
        return all[ordinal];
    }

    /** A build or generation number: they count from 1. */
    private static int number(DataInputStream in, String what) throws IOException {
        int n = in.readInt();
        if (n < 1)
            throw new IOException("SOSGSGMP: " + what + " number " + n);
        return n;
    }

    /** A count of {@link Message.Sequenced} messages had (SOS-178). */
    private static long received(DataInputStream in) throws IOException {
        long n = in.readLong();
        if (n < 0)
            throw new IOException("SOSGSGMP: " + n + " messages received");
        return n;
    }

    private static long step(DataInputStream in, String what) throws IOException {
        long step = in.readLong();
        if (step < 0)
            throw new IOException("SOSGSGMP: " + what + " at step " + step);
        return step;
    }

    private static int size(DataInputStream in) throws IOException {
        int size = in.readUnsignedShort();
        if (size < MapOptions.MIN_SIZE || size > MapOptions.MAX_SIZE)
            throw new IOException("SOSGSGMP: map size " + size);
        return size;
    }

    private static String mapType(DataInputStream in) throws IOException {
        String t = in.readUTF();
        if (t.length() > MapOptions.MAX_MAP_TYPE)
            throw new IOException("SOSGSGMP: map type of " + t.length() + " characters");
        return t;
    }

    private static int latitude(DataInputStream in) throws IOException {
        int lat = in.readUnsignedByte();
        if (lat > MapOptions.MAX_LATITUDE)
            throw new IOException("SOSGSGMP: latitude " + lat);
        return lat;
    }

    private static int seed(DataInputStream in) throws IOException {
        int seed = in.readInt();
        if (seed < 0)
            throw new IOException("SOSGSGMP: seed " + seed);
        return seed;
    }

    /** One piece of a transfer ({@link Pieces}), as {@link Message.MapTerrain} and {@link Message.WorldPart} carry it. */
    private record Piece(int number, int index, int count, byte[] data) {}

    private static void writePiece(DataOutputStream out, int number, int index, int count, byte[] data) throws IOException {
        out.writeInt(number);
        out.writeShort(index);
        out.writeShort(count);
        out.writeInt(data.length);
        out.write(data);
    }

    private static Piece piece(DataInputStream in, String numbered, String what) throws IOException {
        int number = number(in, numbered);
        int index = in.readUnsignedShort();
        int count = in.readUnsignedShort();
        if (count < 1 || count > Pieces.MAX_PIECES || index >= count)
            throw new IOException("SOSGSGMP: " + what + " piece " + index + " of " + count);
        int length = in.readInt();
        if (length < 0 || length > Pieces.PIECE_BYTES)
            throw new IOException("SOSGSGMP: " + what + " piece of " + length + " bytes");
        byte[] data = new byte[length];
        in.readFully(data);
        return new Piece(number, index, count, data);
    }

    private static void writePick(DataOutputStream out, FactionPick p) throws IOException {
        out.writeUTF(p.race());
        out.writeUTF(p.name());
        out.writeUTF(p.ruler()); // SOS-98
        byte[] banner = p.banner();
        out.writeShort(banner.length);
        out.write(banner);
        out.writeShort(p.x());
        out.writeShort(p.y());
        int[] titles = p.titles();
        int[] races = p.titleRaces();
        out.writeByte(titles.length); // spec §5 Titles
        for (int i = 0; i < titles.length; i++) {
            out.writeByte(titles[i]);
            out.writeByte(races[i]);
        }
    }

    private static TitlesMode titles(DataInputStream in) throws IOException {
        int t = in.readUnsignedByte();
        if (t >= TitlesMode.values().length)
            throw new IOException("SOSGSGMP: titles setting " + t);
        return TitlesMode.values()[t];
    }

    private static FactionPick pick(DataInputStream in) throws IOException {
        String race = in.readUTF();
        String name = in.readUTF();
        String ruler = in.readUTF(); // SOS-98
        int length = in.readUnsignedShort();
        if (length > FactionPick.MAX_BANNER)
            throw new IOException("SOSGSGMP: banner of " + length + " bytes");
        byte[] banner = new byte[length];
        in.readFully(banner);
        int x = in.readShort();
        int y = in.readShort();
        if (x >= MapOptions.MAX_SIZE || y >= MapOptions.MAX_SIZE)
            throw new IOException("SOSGSGMP: location " + x + "," + y);
        int n = in.readUnsignedByte(); // spec §5 Titles
        if (n > TitlesMode.MAX_TITLES)
            throw new IOException("SOSGSGMP: " + n + " titles");
        int[] titles = new int[n];
        int[] races = new int[n];
        for (int i = 0; i < n; i++) {
            titles[i] = in.readUnsignedByte();
            races[i] = in.readUnsignedByte();
        }
        try {
            return new FactionPick(race, name, ruler, banner, x, y, titles, races);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static int players(DataInputStream in, String what) throws IOException {
        int n = in.readUnsignedByte();
        if (n < 1 || n > LobbySettings.MAX_PLAYERS)
            throw new IOException("SOSGSGMP: " + what + " of " + n + " players");
        return n;
    }

    private static Message.Stream stream(DataInputStream in) throws IOException {
        int kind = in.readUnsignedByte();
        if (kind >= StreamKind.values().length)
            throw new IOException("SOSGSGMP: stream kind " + kind);
        int pc = in.readUnsignedByte();
        if (pc >= LobbySettings.MAX_SLOTS)
            throw new IOException("SOSGSGMP: stream of PC " + pc);
        long offset = in.readLong();
        long step = in.readLong();
        if (offset < 0 || step < 0)
            throw new IOException("SOSGSGMP: stream offset " + offset + ", step " + step);
        int n = in.readInt();
        if (n < 0 || n > MAX_STREAM_PIECE)
            throw new IOException("SOSGSGMP: stream piece of " + n + " bytes");
        byte[] bytes = new byte[n];
        in.readFully(bytes);
        return new Message.Stream(StreamKind.values()[kind], pc, offset, step, bytes);
    }

    /** A player's slot: their PC's number. */
    private static int slot(DataInputStream in) throws IOException {
        int slot = in.readUnsignedByte();
        if (slot >= LobbySettings.MAX_SLOTS)
            throw new IOException("SOSGSGMP: slot " + slot);
        return slot;
    }

    private static byte[] data(DataInputStream in, int max, String what) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max)
            throw new IOException("SOSGSGMP: " + what + " of " + n + " bytes");
        byte[] bytes = new byte[n];
        in.readFully(bytes);
        return bytes;
    }

    private static Message.ViewCity viewCity(DataInputStream in) throws IOException {
        int viewer = slot(in);
        long step = step(in, "view city");
        int total = in.readInt();
        int offset = in.readInt();
        if (total < 0 || total > MAX_VIEW_CITY || offset < 0 || offset > total)
            throw new IOException("SOSGSGMP: a view's city piece at " + offset + " of " + total + " bytes");
        byte[] bytes = data(in, Math.min(MAX_STREAM_PIECE, total - offset), "view city piece");
        return new Message.ViewCity(viewer, step, total, offset, bytes);
    }

    private static Message.Report report(DataInputStream in) throws IOException {
        String name = text(in, Message.Report.MAX_NAME, "report file name");
        long total = in.readLong();
        long offset = in.readLong();
        byte[] bytes = data(in, MAX_STREAM_PIECE, "report piece");
        try {
            return new Message.Report(name, total, offset, bytes);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static int cursorPlace(int place) throws IOException {
        if (place < sosgsgmp.session.Cursors.OFF || place > sosgsgmp.session.Cursors.BATTLE)
            throw new IOException("SOSGSGMP: cursor place " + place);
        return place;
    }

    /** A battle's key ({@code BattleKey}), never negative (SOS-231). */
    private static long battle(DataInputStream in) throws IOException {
        long battle = in.readLong();
        if (battle < 0 && battle != Message.RestartCall.NEW_WORLD)
            throw new IOException("SOSGSGMP: a restart vote for battle " + battle);
        return battle;
    }

    private static Message.RestartVote restartVote(DataInputStream in) throws IOException {
        int vote = in.readInt();
        if (vote < 0)
            throw new IOException("SOSGSGMP: restart vote " + vote);
        int caller = playerId(in);
        long battle = battle(in);
        int state = in.readUnsignedByte();
        if (state > Message.RestartVote.REFUSED)
            throw new IOException("SOSGSGMP: a restart vote in state " + state);
        int yes = in.readUnsignedShort();
        int voters = in.readUnsignedShort();
        if (yes > voters)
            throw new IOException("SOSGSGMP: a restart vote with " + yes + " of " + voters + " players for it");
        return new Message.RestartVote(vote, caller, battle, state, yes, voters, text(in, MAX_REASON, "restart vote reason"));
    }

    private static int playerId(DataInputStream in) throws IOException {
        int id = in.readInt();
        if (id < 0)
            throw new IOException("SOSGSGMP: player id " + id);
        return id;
    }

    private static Message.Picks picks(DataInputStream in) throws IOException {
        int n = players(in, "picks");
        List<FactionStep.PlayerPick> all = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = playerId(in);
            FactionPick p = pick(in);
            String refused = in.readUTF();
            if (refused.length() > MAX_REASON)
                throw new IOException("SOSGSGMP: reason of " + refused.length() + " characters");
            all.add(new FactionStep.PlayerPick(id, p, refused.isEmpty() ? null : refused, in.readBoolean()));
        }
        return new Message.Picks(all);
    }

    private static Message.SlotMap slotMap(DataInputStream in) throws IOException {
        int transfer = number(in, "transfer");
        return new Message.SlotMap(transfer, slots(in));
    }

    private static void writeSlots(DataOutputStream out, List<FactionStep.PlayerSlot> slots) throws IOException {
        out.writeByte(slots.size());
        for (FactionStep.PlayerSlot ps : slots) {
            out.writeInt(ps.playerId());
            out.writeByte(ps.slot());
        }
    }

    private static List<FactionStep.PlayerSlot> slots(DataInputStream in) throws IOException {
        int n = players(in, "slot map");
        List<FactionStep.PlayerSlot> all = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = playerId(in);
            int slot = in.readUnsignedByte();
            if (slot >= LobbySettings.MAX_SLOTS)
                throw new IOException("SOSGSGMP: slot " + slot);
            all.add(new FactionStep.PlayerSlot(id, slot));
        }
        return all;
    }

    private static Message.WorldPlayers worldPlayers(DataInputStream in) throws IOException {
        int transfer = number(in, "transfer");
        int n = players(in, "progress");
        FactionStep.Progress[] states = FactionStep.Progress.values();
        List<FactionStep.PlayerProgress> all = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = playerId(in);
            int ordinal = in.readUnsignedByte();
            if (ordinal >= states.length)
                throw new IOException("SOSGSGMP: unknown progress " + ordinal);
            all.add(new FactionStep.PlayerProgress(id, states[ordinal]));
        }
        return new Message.WorldPlayers(transfer, all);
    }

    private static Message.MapPlayers mapPlayers(DataInputStream in) throws IOException {
        int buildId = number(in, "build");
        int genId = in.readInt();
        if (genId < 0)
            throw new IOException("SOSGSGMP: generation number " + genId);
        int n = in.readUnsignedByte();
        if (n < 1 || n > LobbySettings.MAX_PLAYERS)
            throw new IOException("SOSGSGMP: progress of " + n + " players");
        MapStep.PlayerState[] states = MapStep.PlayerState.values();
        List<MapStep.PlayerStatus> players = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int id = in.readInt();
            if (id < 0)
                throw new IOException("SOSGSGMP: player id " + id);
            int ordinal = in.readUnsignedByte();
            if (ordinal >= states.length)
                throw new IOException("SOSGSGMP: unknown player state " + ordinal);
            players.add(new MapStep.PlayerStatus(id, states[ordinal]));
        }
        return new Message.MapPlayers(buildId, genId, players);
    }

    private static MapStatus status(int ordinal) throws IOException {
        MapStatus[] all = MapStatus.values();
        if (ordinal >= all.length)
            throw new IOException("SOSGSGMP: unknown map status " + ordinal);
        return all[ordinal];
    }

}
