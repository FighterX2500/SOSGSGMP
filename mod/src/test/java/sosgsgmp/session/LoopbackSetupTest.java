package sosgsgmp.session;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.CampaignRecord;
import sosgsgmp.campaign.SaveOrder;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.GameFiles;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.lobby.LobbyState;
import sosgsgmp.lobby.Refusal;
import sosgsgmp.net.Message;
import sosgsgmp.net.NetConditions;
import sosgsgmp.net.Pieces;
import sosgsgmp.net.Protocol;
import sosgsgmp.net.StreamKind;
import sosgsgmp.setup.FactionPick;
import sosgsgmp.setup.FactionStep.PlayerPick;
import sosgsgmp.setup.FactionStep.Progress;
import sosgsgmp.setup.FactionWorld;
import sosgsgmp.setup.MapOptions;
import sosgsgmp.setup.MapStatus;
import sosgsgmp.setup.MapStep.PlayerState;
import sosgsgmp.setup.MapWorld;

/**
 * A real host and two joining PCs over localhost, from Start Lobby through the map step and the picks, with a fake
 * world in place of the game. Each PC's frame updates its session and, when a build is pending, "rebuilds" at once.
 */
class LoopbackSetupTest {

    private static final Builds BUILDS = new Builds("0.71.44", 1, 2, new GameFiles(3, List.of()));

    private static final MapOptions A = new MapOptions(256, MapOptions.RANDOM, 50, 11);
    private static final MapOptions B = new MapOptions(256, "Continent", 20, 22);

    /**
     * Terrain as a function of the options, sent as bytes that take several pieces; a per-PC offset fakes a PC whose
     * loaded map comes out different, and {@code refuse} one whose game can't load it.
     */
    private static final class FakeWorld implements MapWorld, FactionWorld {
        final List<MapOptions> generated = new ArrayList<>();
        final List<MapOptions> loaded = new ArrayList<>();
        long offset;
        boolean refuse;
        int locks;
        final List<List<FactionPick>> built = new ArrayList<>();
        String difficulty;
        /** A living world's builds around the host (SOS-187): the host's pick, and the room kept for humans. */
        final List<FactionPick> settleBuilt = new ArrayList<>();
        int settleRoom;
        /** A living world's settlements: the humans in slot order. */
        final List<List<FactionPick>> settled = new ArrayList<>();

        @Override
        public Terrain generate(MapOptions options) {
            generated.add(options);
            return new Terrain(hash(options), bytes(options));
        }

        @Override
        public long load(MapOptions options, byte[] terrain) {
            if (refuse)
                throw new IllegalArgumentException("fake: this game can't load it");
            MapOptions sent = options(terrain);
            assertEquals(options, sent, "the terrain belongs to the generation it came with");
            loaded.add(sent);
            return hash(sent);
        }

        private long hash(MapOptions o) {
            return o.hashCode() * 31L + offset;
        }

        private static byte[] bytes(MapOptions o) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(b)) {
                out.writeShort(o.size());
                out.writeUTF(o.mapType());
                out.writeByte(o.latitude());
                out.writeInt(o.seed());
                out.write(new byte[2 * Pieces.PIECE_BYTES]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return b.toByteArray();
        }

        private static MapOptions options(byte[] terrain) {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(terrain))) {
                return new MapOptions(in.readUnsignedShort(), in.readUTF(), in.readUnsignedByte(), in.readInt());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void lock() {
            locks++;
        }

        /** The engine's rule as far as these tests need it: no closer than 6 tiles. */
        @Override
        public String locationProblem(int x, int y, int[] otherX, int[] otherY) {
            for (int i = 0; i < otherX.length; i++)
                if (Math.hypot(x - otherX[i], y - otherY[i]) < 6)
                    return "too close";
            return null;
        }

        /** A save over three pieces whose bytes follow the humans' names, so every PC can check it got this one. */
        @Override
        public byte[] buildWorld(List<FactionPick> humans, String difficulty) {
            built.add(humans);
            this.difficulty = difficulty;
            return save(humans);
        }

        /** The carving rule as far as these tests need it: nothing at x 99 (say, a road), and the 6-tile rule. */
        @Override
        public String settleProblem(int x, int y, int[] otherX, int[] otherY) {
            return x == 99 ? "on a road" : locationProblem(x, y, otherX, otherY);
        }

        @Override
        public byte[] buildForSettling(FactionPick host, int humans) {
            settleBuilt.add(host);
            settleRoom = humans;
            return save(List.of(host));
        }

        @Override
        public byte[] settle(List<FactionPick> humans, String difficulty) {
            settled.add(humans);
            this.difficulty = difficulty;
            return save(humans);
        }

        static byte[] save(List<FactionPick> humans) {
            byte[] s = new byte[2 * Pieces.PIECE_BYTES + 77];
            for (int i = 0; i < s.length; i++)
                s[i] = (byte) (i * 31 + humans.toString().hashCode());
            return s;
        }
    }

    private final List<LobbySession> lobbies = new ArrayList<>();
    private final List<SetupSession> setups = new ArrayList<>();
    private final FakeWorld hostWorld = new FakeWorld();
    private final FakeWorld bobWorld = new FakeWorld();
    private final FakeWorld cidWorld = new FakeWorld();
    private HostedLobby lobby;
    private SetupSession host;
    private SetupSession bob;
    private SetupSession cid;

    @AfterEach
    void closeAll() {
        for (SetupSession s : setups)
            s.leave();
        for (LobbySession s : lobbies)
            s.leave();
        System.clearProperty(NetConditions.PROPERTY);
    }

    /** Ann hosts, Bob and Cid join, Ann starts the lobby, and every PC hands its lobby over to the setup. */
    private void startSetup() throws Exception {
        startSetup(false);
    }

    /** As {@link #startSetup()}; {@code living}: the lobby's world is a living world (SOS-187). */
    private void startSetup(boolean living) throws Exception {
        startSetup(living, sosgsgmp.setup.TitlesMode.NONE);
    }

    /** As {@link #startSetup(boolean)}, with the lobby's titles setting (spec §5 Titles). */
    private void startSetup(boolean living, sosgsgmp.setup.TitlesMode titles) throws Exception {
        startSetup(living, titles, false);
    }

    /** As {@link #startSetup(boolean, sosgsgmp.setup.TitlesMode)}; {@code coop}: the lobby is co-op (spec §5 Co-op). */
    private void startSetup(boolean living, sosgsgmp.setup.TitlesMode titles, boolean coop) throws Exception {
        HostedLobby h = new HostedLobby(new LobbySettings("normal", 4).withLivingWorld(living).withTitles(titles).withCoop(coop),
                "Ann", "Ann".hashCode(), BUILDS, 0);
        lobby = h;
        lobbies.add(h);
        JoinedLobby jb = join(h, "Bob");
        // Cid joins once the host has Bob, so the ids follow the names: Ann 0, Bob 1, Cid 2
        untilLobbies("Bob joined", () -> h.players().size() == 2);
        JoinedLobby jc = join(h, "Cid");
        untilLobbies("everyone joined", () -> h.players().size() == 3 && jb.players().size() == 3 && jc.players().size() == 3);
        h.start();
        untilLobbies("everyone started", () -> jb.state() == LobbyState.STARTED && jc.state() == LobbyState.STARTED);
        host = h.handOver(hostWorld, hostWorld);
        bob = jb.handOver(bobWorld, bobWorld);
        cid = jc.handOver(cidWorld, cidWorld);
        setups.addAll(List.of(host, bob, cid));
    }

    private JoinedLobby join(HostedLobby h, String name) throws IOException {
        JoinedLobby j = new JoinedLobby("127.0.0.1", h.port(), name, name.hashCode(), BUILDS);
        lobbies.add(j);
        return j;
    }

    private void untilLobbies(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            for (LobbySession s : lobbies)
                s.update();
            if (condition.getAsBoolean())
                return;
            Thread.sleep(5);
        }
        fail("timed out waiting for: " + what);
    }

    /** Runs every PC's frame, as the map stage would, until the condition holds. */
    private void until(String what, BooleanSupplier condition) throws InterruptedException {
        until(what, 5_000, condition);
    }

    private void until(String what, long ms, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            for (SetupSession s : setups) {
                s.update();
                if (!s.closed() && s.step().pendingBuild() > 0)
                    s.built();
            }
            if (condition.getAsBoolean())
                return;
            Thread.sleep(5);
        }
        fail("timed out waiting for: " + what);
    }

    /** The host builds at {@code size}; returns once every PC has the build and the host knows it. */
    private void build(int size) throws InterruptedException {
        host.build(size);
        int buildId = host.step().buildId();
        until("build " + buildId + " everywhere", () -> host.step().state(1) == PlayerState.READY && host.step().state(2) == PlayerState.READY
                && host.step().canGenerate() && bob.step().buildId() == buildId && cid.step().buildId() == buildId);
    }

    @Test
    void buildGenerateAndConfirmReachEveryPc() throws Exception {
        startSetup();
        assertEquals(List.of("Ann", "Bob", "Cid"), bob.players().stream().map(LobbyPlayer::name).toList());
        build(256);
        assertEquals(256, bob.step().size());

        host.generate(A);
        until("matching results", host.step()::canConfirm);
        assertEquals(List.of(A), hostWorld.generated);
        assertEquals(List.of(A), bobWorld.loaded);
        assertEquals(List.of(A), cidWorld.loaded);
        assertTrue(bobWorld.generated.isEmpty(), "a joining PC loads the host's map, never generates its own");
        assertEquals(PlayerState.MATCH, host.step().state(1));
        assertEquals(host.step().hash(), bob.step().hash());

        host.confirm();
        until("confirmed everywhere", () -> bob.step().confirmed() && cid.step().confirmed());
        assertEquals(1, hostWorld.locks);
        assertEquals(1, bobWorld.locks);
        assertEquals(host.step().hash(), cid.step().confirmedHash());
        assertFalse(host.step().canGenerate());
    }

    /** Through the map step to the confirm on every PC. */
    private void confirmMap() throws Exception {
        confirmMap(false);
    }

    private void confirmMap(boolean living) throws Exception {
        confirmMap(living, sosgsgmp.setup.TitlesMode.NONE);
    }

    private void confirmMap(boolean living, sosgsgmp.setup.TitlesMode titles) throws Exception {
        startSetup(living, titles);
        build(256);
        host.generate(A);
        until("matching results", host.step()::canConfirm);
        host.confirm();
        until("factions everywhere", () -> bob.factions() != null && cid.factions() != null);
    }

    private static FactionPick pick(String name, int x, int y) {
        return new FactionPick("HUMAN", name, "Ruler", new byte[] {1, 2, 3}, x, y);
    }

    private static List<String> names(SetupSession s) {
        return s.factions().table().stream().map(p -> p.pick().name()).toList();
    }

    @Test
    void picksReachEveryPcInTheHostsOrder() throws Exception {
        confirmMap();
        assertThrows(IllegalStateException.class, () -> host.factions().onPicks(List.of()), "the host decides; it follows no table");
        cid.pick(pick("Cid", 40, 40));
        bob.pick(pick("Bob", FactionPick.NONE, FactionPick.NONE));
        host.pick(pick("Ann", 10, 10));
        until("every pick on every PC", () -> names(bob).size() == 3 && names(cid).size() == 3);
        assertEquals(List.of("Ann", "Bob", "Cid"), names(bob), "the host first, then the join order");
        assertEquals(host.factions().table(), cid.factions().table());
        assertFalse(host.factions().canInitialize(), "Bob has no location");

        bob.pick(pick("Bob", 20, 10));
        until("Bob's location on his PC", () -> bob.factions().canReady());
        assertFalse(host.factions().canInitialize(), "nobody is ready");
    }

    @Test
    void readyReachesEveryPcAndOpensInitializeWorld() throws Exception {
        confirmMap();
        host.pick(pick("Ann", 10, 10));
        bob.pick(pick("Bob", 20, 10));
        cid.pick(pick("Cid", 30, 10));
        until("every location on every PC", () -> bob.factions().canReady() && cid.factions().canReady()
                && names(bob).size() == 3 && names(cid).size() == 3);
        bob.ready(true);
        assertTrue(bob.factions().ready(), "Bob's PC locks at once");
        until("Bob ready on Cid's PC", () -> cid.factions().table().get(1).ready());
        until("the chat line on every PC", () -> said(host, "Bob is ready.") && said(bob, "Bob is ready.") && said(cid, "Bob is ready."));

        bob.pick(pick("Bob", 50, 50));
        until("a move of a ready city left the host unchanged", () -> host.factions().table().get(1).pick().x() == 20);

        bob.ready(false);
        until("Bob no longer ready on Cid's PC", () -> !cid.factions().table().get(1).ready());
        until("the chat says so", () -> said(host, "Bob is no longer ready.") && said(cid, "Bob is no longer ready."));

        host.ready(true);
        cid.ready(true);
        bob.ready(true);
        until("everyone ready on the host", host.factions()::canInitialize);
        until("everyone ready on Bob's PC", () -> bob.factions().table().stream().allMatch(PlayerPick::ready));
        until("the host's own Ready goes out too", () -> said(cid, "Ann is ready."));
    }

    @Test
    void aPlayerLeavingNoLongerHoldsUpInitializeWorld() throws Exception {
        confirmMap();
        host.pick(pick("Ann", 10, 10));
        bob.pick(pick("Bob", 20, 10));
        cid.pick(pick("Cid", 30, 10));
        until("Bob's location on his PC", () -> bob.factions().canReady());
        host.ready(true);
        bob.ready(true);
        until("Bob ready on the host", () -> host.factions().table().get(1).ready());
        assertFalse(host.factions().canInitialize(), "Cid isn't ready");
        cid.leave();
        until("Cid gone from the host", host.factions()::canInitialize);
    }

    private static boolean said(SetupSession s, String line) {
        for (int i = 0; i < s.chat().size(); i++)
            if (s.chat().line(i).text().equals(line))
                return true;
        return false;
    }

    @Test
    void aLocationTooCloseIsClearedOnEveryPc() throws Exception {
        confirmMap();
        host.pick(pick("Ann", 10, 10));
        until("Ann's pick on Bob's PC", () -> names(bob).size() == 1);
        assertEquals("too close", bob.locationProblem(12, 12), "Bob's PC checks before it sends");
        assertEquals(null, bob.locationProblem(30, 30));
        bob.pick(pick("Bob", 12, 12));
        until("Bob's refusal on Cid's PC", () -> names(cid).size() == 2);
        PlayerPick refused = cid.factions().table().get(1);
        assertFalse(refused.pick().hasLocation());
        assertEquals("too close", refused.refused());
        assertEquals(refused, bob.factions().table().get(1), "Bob sees why too");
        assertEquals(pick("Bob", 12, 12), bob.factions().ownPick(), "this PC's own pick stays as sent until it changes it");
    }

    @Test
    void aPlayerLeavingDuringThePicksLeavesEveryTable() throws Exception {
        confirmMap();
        host.pick(pick("Ann", 10, 10));
        bob.pick(pick("Bob", 20, 10));
        cid.pick(pick("Cid", 30, 10));
        until("three picks on Bob's PC", () -> names(bob).size() == 3);
        cid.leave();
        until("Cid gone from Bob's table", () -> names(bob).equals(List.of("Ann", "Bob")));
        assertEquals(List.of("Ann", "Bob"), names(host));
        assertEquals("Cid left", host.takeNote(), "the host's playtest log learns why (SOS-63)");
        for (String more; (more = host.takeNote()) != null;)
            assertTrue(more.endsWith("disconnected: The other side closed the connection."), more); // if Cid closed first
        assertNull(bob.takeNote(), "a joining PC's problems close it instead");
        assertTrue(host.network().startsWith("direct IP, listening on port "), host.network());
        assertTrue(bob.network().startsWith("direct IP to "), bob.network());
    }

    /** Through the picks, every player with a location and ready, to the host's Initialize World; returns the host's save. */
    private byte[] initialize() throws Exception {
        confirmMap();
        host.pick(pick("Ann", 10, 10));
        bob.pick(pick("Bob", 20, 10));
        cid.pick(pick("Cid", 30, 10));
        until("every location on its PC", () -> bob.factions().canReady() && cid.factions().canReady());
        host.ready(true);
        bob.ready(true);
        cid.ready(true);
        until("everyone ready on the host", host.factions()::canInitialize);
        host.initialize();
        assertNull(host.takeWorld(), "the build waits until the loading window has shown (SOS-158)");
        return world(host);
    }

    /**
     * Spec §5 Titles: every PC knows the setting, only the host picks in Host-Titles mode, and the host's build gives every
     * human the host's titles as strong; the campaign keeps the setting for hot-joins.
     */
    @Test
    void hostTitlesGoToEveryHumanAtTheBuild() throws Exception {
        confirmMap(false, sosgsgmp.setup.TitlesMode.HOST);
        assertEquals(sosgsgmp.setup.TitlesMode.HOST, bob.titles());
        assertEquals(sosgsgmp.setup.TitlesMode.HOST, host.titlesToPick());
        assertNull(bob.titlesToPick(), "a joiner picks no titles here");
        host.pick(pick("Ann", 10, 10).withTitles(new int[] {4, 2}, new int[] {3, 1}));
        bob.pick(pick("Bob", 20, 10).withTitles(new int[] {9}, new int[] {7})); // not the host's: replaced
        cid.pick(pick("Cid", 30, 10));
        until("every location on its PC", () -> bob.factions().canReady() && cid.factions().canReady());
        host.ready(true);
        bob.ready(true);
        cid.ready(true);
        until("everyone ready on the host", host.factions()::canInitialize);
        host.initialize();
        world(host);
        for (FactionPick p : hostWorld.built.get(0)) {
            assertArrayEquals(new int[] {4, 2}, p.titles(), p.name());
            assertArrayEquals(new int[] {3, 1}, p.titleRaces(), p.name());
        }
        assertEquals(sosgsgmp.setup.TitlesMode.HOST, host.campaign().titles());
    }

    /** Runs the frames until this PC has the whole world to settle on (SOS-187), and takes it. */
    private byte[] settleWorld(SetupSession s) throws InterruptedException {
        byte[][] got = new byte[1][];
        until("the world to settle on", () -> (got[0] = s.takeSettleWorld()) != null);
        return got[0];
    }

    /**
     * SOS-187, SOS-214: in a living world nobody places a capital on the terrain; the first Initialize builds the world,
     * every PC gets it, and every player, the host too, settles on it by the carving rule before the second Initialize
     * carves them in and sends the world every PC starts from.
     */
    @Test
    void aLivingWorldIsBuiltAndEveryPlayerSettlesOnIt() throws Exception {
        confirmMap(true);
        assertTrue(bob.factions().living() && cid.factions().living(), "every PC knows the lobby's world");
        host.pick(pick("Ann", 10, 10));
        bob.pick(pick("Bob", 20, 10));
        cid.pick(pick("Cid", FactionPick.NONE, FactionPick.NONE));
        until("every pick on every PC", () -> names(bob).size() == 3 && names(cid).size() == 3);
        assertFalse(host.factions().table().get(0).pick().hasLocation(), "the host settles later too: no location on the terrain");
        assertFalse(host.factions().table().get(1).pick().hasLocation(), "a joiner settles later: no location on the terrain");
        assertTrue(host.factions().canReady() && bob.factions().canReady() && cid.factions().canReady(),
                "Ready needs no location before settling");
        host.ready(true);
        bob.ready(true);
        cid.ready(true);
        until("everyone ready on the host", host.factions()::canBuildForSettling);
        assertFalse(host.factions().canInitialize(), "the first Initialize builds for settling");

        host.initialize();
        byte[] settle = settleWorld(host);
        assertEquals(List.of("Ann"), hostWorld.settleBuilt.stream().map(FactionPick::name).toList(), "built once, for the host's faction");
        assertFalse(hostWorld.settleBuilt.get(0).hasLocation(), "with no host spot: the engine places a stand-in");
        assertEquals(3, hostWorld.settleRoom, "with room for every player");
        assertTrue(hostWorld.built.isEmpty(), "no classic build");
        assertArrayEquals(settle, settleWorld(bob));
        assertArrayEquals(settle, settleWorld(cid));
        assertTrue(bob.factions().settling() && !bob.factions().ready(), "Bob settles now, not ready");
        until("Bob's Ready gone on every PC", () -> !cid.factions().table().get(1).ready() && !host.factions().table().get(1).ready());
        assertFalse(host.factions().table().get(0).ready() || host.factions().ready(), "the host settles too: their Ready goes");
        assertFalse(host.factions().canReady() || bob.factions().canReady(), "settling, Ready needs a spot");

        host.pick(pick("Ann", 10, 10));
        until("the host's spot on every PC", () -> bob.factions().table().get(0).pick().hasLocation());
        bob.pick(pick("Bob", 99, 40));
        until("a spot on a road cleared", () -> "on a road".equals(bob.factions().table().get(1).refused()));
        bob.pick(pick("Bob", 12, 10));
        until("a spot too close to the host's capital cleared", () -> "too close".equals(bob.factions().table().get(1).refused()));
        assertEquals("too close", bob.locationProblem(12, 10), "the PC's own check follows the carving rule while settling");
        bob.pick(pick("Bob", 30, 10));
        cid.pick(pick("Cid", 50, 10));
        until("both spots held", () -> bob.factions().canReady() && cid.factions().canReady());
        bob.ready(true);
        cid.ready(true);
        until("the others ready on the host", () -> host.factions().table().get(1).ready() && host.factions().table().get(2).ready());
        assertFalse(host.factions().canInitialize(), "the host isn't ready yet");
        host.ready(true);
        until("everyone settled", host.factions()::canInitialize);

        host.initialize();
        byte[] save = world(host);
        assertEquals(1, hostWorld.settled.size(), "carved once");
        assertEquals(List.of("Ann 10,10", "Bob 30,10", "Cid 50,10"),
                hostWorld.settled.get(0).stream().map(p -> p.name() + " " + p.x() + "," + p.y()).toList(), "slot order, at the spots");
        assertEquals("normal", hostWorld.difficulty, "the lobby's difficulty");
        assertTrue(hostWorld.built.isEmpty() && bobWorld.settled.isEmpty(), "only the host carves, and builds no classic world");
        assertArrayEquals(save, world(bob));
        assertArrayEquals(save, world(cid));
        assertEquals(1, bob.factions().slotOf(1));
        assertEquals(2, cid.factions().slotOf(2));
    }

    /** Runs the frames until this PC has the whole save, and takes it. */
    private byte[] world(SetupSession s) throws InterruptedException {
        byte[][] got = new byte[1][];
        until("the world on a joining PC", () -> (got[0] = s.takeWorld()) != null);
        return got[0];
    }

    /**
     * Spec §5 Co-op: every PC knows the lobby is co-op; only the host picks and is ready, and a joiner's pick changes
     * nothing; the world is built with the host's pick alone. Every player keeps their slot as their PC's number, but
     * plays slot 0. Before the start, the host's landing reaches every PC as a resync at step 0, and the game starts
     * once every PC said it loaded it.
     */
    @Test
    void aCoopSetupBuildsOneHumanAndTheHostsLandingReachesEveryPcBeforeTheStart() throws Exception {
        startSetup(false, sosgsgmp.setup.TitlesMode.NONE, true);
        assertTrue(host.coop() && bob.coop() && cid.coop(), "the Welcome carries co-op");
        build(256);
        host.generate(A);
        until("matching results", host.step()::canConfirm);
        host.confirm();
        until("factions everywhere", () -> bob.factions() != null && cid.factions() != null);
        assertTrue(host.factions().coop() && bob.factions().coop());
        bob.pick(pick("Bob", 20, 10));
        host.pick(pick("Ann", 10, 10));
        until("the host's pick on every PC", () -> names(bob).equals(List.of("Ann")) && names(cid).equals(List.of("Ann")));
        until("a few more rounds", () -> true);
        assertEquals(List.of("Ann"), names(host), "a joiner's pick changes nothing");
        assertFalse(host.factions().canInitialize(), "the host isn't ready");
        host.ready(true);
        until("only the host's Ready is needed", host.factions()::canInitialize);
        host.initialize();
        byte[] save = world(host);
        assertEquals(List.of(List.of("Ann")), hostWorld.built.stream().map(h -> h.stream().map(FactionPick::name).toList()).toList(),
                "one human: the host's pick");
        assertArrayEquals(save, world(bob));
        assertArrayEquals(save, world(cid));
        assertEquals(2, bob.factions().slotOf(2), "Cid's PC number");
        assertEquals(0, bob.factions().humanSlotOf(2), "every player plays slot 0");
        assertEquals(-1, bob.factions().humanSlotOf(9), "a player without a slot");
        assertTrue(host.campaign().coop());
        for (SetupSession s : List.of(host, bob, cid))
            s.worldLoaded(77);
        WorldResync landing = new WorldResync(0, new byte[] {4, 2}, save);
        assertThrows(IllegalStateException.class, () -> bob.resync(landing), "only the host resyncs");
        host.resync(landing);
        assertNotNull(host.takeResync(), "the host loads its own landing too");
        WorldResync[] got = new WorldResync[2];
        until("the landing at both joiners", () -> {
            if (got[0] == null)
                got[0] = bob.takeResync();
            if (got[1] == null)
                got[1] = cid.takeResync();
            return got[0] != null && got[1] != null;
        });
        for (WorldResync r : got) {
            assertEquals(0, r.step());
            assertArrayEquals(save, r.save());
        }
        host.startSpot();
        bob.startSpot();
        until("Ann and Bob ready on Cid's PC", () -> cid.factions().progress(1) == Progress.READY);
        assertFalse(host.factions().started(), "Cid hasn't loaded the landing");
        cid.startSpot();
        until("started everywhere", () -> host.factions().started() && bob.factions().started() && cid.factions().started());
    }

    /** A game save of a few pieces, as a single player save a co-op lobby starts from (spec §5 Co-op). */
    private static byte[] gameSave() {
        byte[] s = new byte[3 * Pieces.PIECE_BYTES + 123];
        for (int i = 0; i < s.length; i++)
            s[i] = (byte) (i * 7 + 3);
        return s;
    }

    /** Ann hosts a co-op lobby from {@code from}, named {@code name}; Bob and Cid join; every PC hands over. */
    private void startFromSave(CoopSave from, String name) throws Exception {
        HostedLobby h = new HostedLobby(new LobbySettings("normal", 4).withFromSave(name), "Ann", "Ann".hashCode(), BUILDS, 0);
        h.startFrom(from);
        lobby = h;
        lobbies.add(h);
        JoinedLobby jb = join(h, "Bob");
        untilLobbies("Bob joined", () -> h.players().size() == 2);
        JoinedLobby jc = join(h, "Cid");
        untilLobbies("everyone joined", () -> h.players().size() == 3 && jb.players().size() == 3 && jc.players().size() == 3);
        assertEquals(name, jb.settings().fromSave(), "the Welcome names the save");
        assertTrue(jb.settings().coop());
        h.start();
        untilLobbies("everyone started", () -> jb.state() == LobbyState.STARTED && jc.state() == LobbyState.STARTED);
        host = h.handOver(hostWorld, hostWorld);
        bob = jb.handOver(bobWorld, bobWorld);
        cid = jc.handOver(cidWorld, cidWorld);
        setups.addAll(List.of(host, bob, cid));
    }

    /**
     * Spec §5 Co-op from a save: no map, no picks, no build and no landing. Every PC gets the host's save whole at the
     * start; every player has a slot, only their PC's number, and plays slot 0; the campaign is a new co-op one named
     * after the save. Once every PC loaded it, the host's game at step 0 reaches every PC as the co-op resync, as a
     * landing's does, and the game starts once every PC loaded that, and plays.
     */
    @Test
    void aCoopLobbyFromASaveSendsItToEveryPcAndStartsWithNoPicksOrLanding() throws Exception {
        byte[] save = gameSave();
        startFromSave(new CoopSave(save, null), "Jamtopia");
        assertTrue(host.fromSave() && bob.fromSave() && cid.fromSave());
        assertTrue(host.coop() && bob.coop() && cid.coop());
        assertTrue(host.factions().initialized(), "no map, picks or build");
        assertEquals(0, host.step().buildId(), "no map step");
        assertArrayEquals(save, world(host), "the host loads its save too");
        assertArrayEquals(save, world(bob));
        assertArrayEquals(save, world(cid));
        assertTrue(hostWorld.built.isEmpty(), "nothing was built");
        for (SetupSession s : List.of(bob, cid)) {
            assertTrue(s.factions().coop());
            assertEquals(1, s.factions().slotOf(1), "Bob's PC number");
            assertEquals(2, s.factions().slotOf(2), "Cid's PC number");
            assertEquals(0, s.factions().humanSlotOf(s.localPlayerId()), "every player plays slot 0");
        }
        Campaign c = host.campaign();
        assertTrue(c.coop());
        assertEquals("Jamtopia", c.name());
        assertEquals(Campaign.idOf(save), c.id());
        assertEquals(Campaign.seedOf(save), c.seed());
        assertEquals(List.of(new Campaign.Player("Ann".hashCode(), "Ann", 0), new Campaign.Player("Bob".hashCode(), "Bob", 1),
                new Campaign.Player("Cid".hashCode(), "Cid", 2)), c.players());
        for (SetupSession s : List.of(host, bob, cid))
            s.worldLoaded(77);
        until("every PC loaded, on Bob's PC", () -> bob.factions().progress(2) == Progress.LANDING);
        host.resync(new WorldResync(0, new byte[] {4, 2}, save));
        assertNotNull(host.takeResync(), "the host loads its own game too");
        WorldResync[] got = new WorldResync[2];
        until("the host's game at both joiners", () -> {
            if (got[0] == null)
                got[0] = bob.takeResync();
            if (got[1] == null)
                got[1] = cid.takeResync();
            return got[0] != null && got[1] != null;
        });
        host.startSpot();
        bob.startSpot();
        until("a few more rounds", () -> true);
        assertFalse(host.factions().started(), "Cid hasn't loaded the host's game");
        cid.startSpot();
        until("started everywhere", () -> host.factions().started() && bob.factions().started() && cid.factions().started());

        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort bp = new EngineLinkTest.FakePort();
        host.play(hp);
        bob.play(bp);
        cid.play(new EngineLinkTest.FakePort());
        hp.make(StreamKind.AI_LOG, (byte) 1, (byte) 2);
        bp.make(StreamKind.ORDERS, (byte) 3);
        playUntil("the host's log at Bob, Bob's orders at the host", () -> bp.took(StreamKind.AI_LOG, 0).length == 2
                && hp.took(StreamKind.ORDERS, 1).length == 1);
        SaveOrder order = new SaveOrder(1, 660, CampaignRecord.Kind.SAVE, 0, c, false);
        host.orderSave(order);
        playUntil("the co-op campaign at Bob", () -> bob.takeSaveOrder() != null);
        assertEquals(c, bob.campaign());
    }

    /** Ann, Bob and Cid play a co-op game from a save (spec §5 Co-op) with these engines. */
    private void coopPlaying(EnginePort hp, EnginePort bp, EnginePort cp) throws Exception {
        byte[] save = gameSave();
        startFromSave(new CoopSave(save, null), "Jamtopia");
        for (SetupSession s : List.of(host, bob, cid))
            world(s);
        for (SetupSession s : List.of(host, bob, cid))
            s.worldLoaded(77);
        until("every PC loaded, on the host", () -> host.factions().progress(2) == Progress.LANDING);
        host.resync(new WorldResync(0, new byte[] {4, 2}, save));
        assertNotNull(host.takeResync());
        until("the host's game at Bob", () -> bob.takeResync() != null);
        until("the host's game at Cid", () -> cid.takeResync() != null);
        for (SetupSession s : List.of(host, bob, cid))
            s.startSpot();
        until("started everywhere", () -> host.factions().started() && bob.factions().started() && cid.factions().started());
        host.play(hp);
        bob.play(bp);
        cid.play(cp);
    }

    /**
     * Spec §5 Co-op: a joining player who leaves goes off every roster, every PC's chat says so, and nobody holds: the
     * city plays on.
     */
    @Test
    void aCoopPlayerWhoLeavesGoesOffEveryRosterAndNobodyHolds() throws Exception {
        coopPlaying(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        cid.leave();
        playUntil("Cid off every roster, and Bob told", () -> names(host.players()).equals(List.of("Ann", "Bob"))
                && names(bob.players()).equals(List.of("Ann", "Bob")) && said(bob, "Cid left the game. The city plays on."));
        assertTrue(said(host, "Cid left the game. The city plays on."));
        assertFalse(host.departures().waiting() || bob.departures().waiting(), "nobody holds");
        assertFalse(host.closed() || bob.closed());
    }

    /**
     * Spec §5 Co-op: a joining PC silent for {@link Departures#LOST_MS} is dropped instead of holding every PC; the city
     * plays on, and the PC is told once it is heard again, so it can join again.
     */
    @Test
    void aSilentCoopPlayerIsDroppedAndToldSoWhileTheCityPlaysOn() throws Exception {
        System.setProperty(NetConditions.PROPERTY, "delay=0");
        coopPlaying(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        cid.testNetwork().outage(12);
        cid.testNetwork().cutAll();
        playUntil("Cid dropped on the host and Bob", 10_000, () -> names(host.players()).equals(List.of("Ann", "Bob"))
                && names(bob.players()).equals(List.of("Ann", "Bob")));
        assertFalse(host.departures().waiting() || bob.departures().waiting(), "nobody holds");
        assertTrue(said(bob, "Cid lost the connection, so their PC was dropped. The city plays on; Cid can join again."));
        playUntil("Cid told it was dropped", 15_000, () -> cid.closed());
        assertEquals(Refusal.DROPPED.text, cid.closedReason());
        assertFalse(bob.closed() || host.closed());
    }

    /** Spec §5 Co-op: a PC that desyncs {@link CoopDrops#DESYNCS} times is dropped at the last, not resynced again. */
    @Test
    void aCoopPcThatKeepsDesyncingIsDropped() throws Exception {
        coopPlaying(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        assertFalse(bob.dropIfDesyncing(2), "only the host drops");
        for (int i = 1; i < CoopDrops.DESYNCS; i++)
            assertFalse(host.dropIfDesyncing(2), "desync " + i + " is resynced");
        assertTrue(host.dropIfDesyncing(2));
        playUntil("Cid told it was dropped", () -> cid.closed() && names(bob.players()).equals(List.of("Ann", "Bob")));
        assertEquals(Refusal.OUT_OF_SYNC.text, cid.closedReason());
    }

    /**
     * Spec §5 Co-op: Cid leaves the running game and asks to join it again, while Eve is turned away. The host lets Cid
     * in at a step every PC holds at; Cid's PC gets a number nobody had, the AI log's start and every player's PC; at the
     * step the host's game reaches every PC, Cid's too, which loads it. Then Cid plays: its copy of the AI log starts
     * with the log's first bytes and goes on from the join, none of the hashes made before it came reach it, its own
     * reach every PC, and every PC's chat says it joined.
     */
    @Test
    void aPlayerJoinsTheRunningCoopGameAtOneStepWithANewPcNumber() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort bp = new EngineLinkTest.FakePort();
        coopPlaying(hp, bp, new EngineLinkTest.FakePort());
        hp.make(StreamKind.AI_LOG, (byte) 1, (byte) 2, (byte) 3); // the log's first bytes: its header
        playUntil("the log's head at Bob", () -> bp.took(StreamKind.AI_LOG, 0).length == 3);
        hp.make(StreamKind.AI_LOG, (byte) 4, (byte) 5);
        cid.leave();
        playUntil("Cid gone", () -> names(host.players()).equals(List.of("Ann", "Bob")) && bp.took(StreamKind.AI_LOG, 0).length == 5);
        setups.remove(cid);

        JoinedLobby jc = join(lobby, "Cid");
        playUntil("Cid's ask at the host", () -> {
            jc.update();
            return "Cid".equals(host.joinAsk()) && jc.running();
        });
        assertTrue(jc.settings().coop(), "the Welcome says the game is co-op");
        JoinedLobby je = join(lobby, "Eve");
        playUntil("Eve turned away", () -> {
            je.update();
            return je.closedReason() != null;
        });
        assertTrue(je.closedReason().contains(Refusal.JOIN_BUSY.text), je.closedReason());
        host.answerJoin(null);
        assertEquals("Cid", host.joining());
        playUntil("Cid let in", () -> {
            jc.update();
            return jc.state() == LobbyState.STARTED;
        });
        FakeWorld cidWorld2 = new FakeWorld();
        SetupSession cid2 = jc.handOver(cidWorld2, cidWorld2);
        setups.add(cid2);
        assertTrue(cid2.coop() && cid2.candidate());
        int cidId = jc.localPlayerId();

        hp.step = 700;
        assertEquals(3, host.coopJoinAt(760, 0xABCDEFL, 99), "a PC number nobody of this game had: Cid's old 2 stays unused");
        playUntil("the hold at Bob, and Cid's entry", () -> bob.coopJoinHold() == 760 && cid2.coopEnter() != null);
        assertEquals(0xABCDEFL, cid2.coopEnter().startId());
        assertEquals(99, cid2.coopEnter().seed());
        assertEquals(3, cid2.factions().slotOf(cidId));
        assertEquals(1, cid2.factions().slotOf(idOf(bob, "Bob")));
        assertEquals(3, bob.factions().slotOf(cidId), "every PC knows the newcomer's PC");
        assertEquals(3, host.campaign().player("Cid".hashCode()).slot(), "the campaign has Cid back, as PC 3");
        assertTrue(host.campaign().coop());
        assertNotNull(cid2.campaign());
        assertEquals(List.of("Ann", "Bob"), names(host.players()), "a player once the host's game goes out");
        hp.make(StreamKind.AI_LOG, (byte) 6);
        playUntil("the log before the join at Bob", () -> bp.took(StreamKind.AI_LOG, 0).length == 6);

        byte[] save = gameSave();
        host.resync(new WorldResync(760, new byte[] {9}, save));
        assertNotNull(host.takeResync(), "the host loads it too");
        playUntil("the host's game at Bob", () -> bob.takeResync() != null);
        byte[][] got = new byte[1][];
        playUntil("the host's game at Cid", () -> (got[0] = cid2.takeWorld()) != null);
        assertArrayEquals(save, got[0], "Cid loads the save first");
        WorldResync r = cid2.takeResync();
        assertEquals(760, r.step(), "then takes the host's game at the join's step");
        for (SetupSession s : List.of(host, bob, cid2))
            assertEquals(List.of("Ann", "Bob", "Cid"), names(s.players()), "Cid in every roster");

        hp.make(StreamKind.AI_LOG, (byte) 7, (byte) 8);
        playUntil("the log after the join at Bob", () -> bp.took(StreamKind.AI_LOG, 0).length == 8);
        cid2.startSpot();
        assertTrue(cid2.factions().started(), "Cid plays at once");
        EngineLinkTest.FakePort cp2 = new EngineLinkTest.FakePort();
        cid2.play(cp2);
        playUntil("Cid's log, and the join over on every PC", () -> cp2.took(StreamKind.AI_LOG, 0).length == 5
                && host.joining() == null && said(bob, "Cid joined the game."));
        assertArrayEquals(new byte[] {1, 2, 3, 7, 8}, cp2.took(StreamKind.AI_LOG, 0), "the log's head, then the log from the join on");
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}, bp.took(StreamKind.AI_LOG, 0), "Bob's log, whole and once");
        cp2.make(StreamKind.HASHES, (byte) 11);
        playUntil("Cid's hashes at the host and Bob", () -> hp.took(StreamKind.HASHES, 3).length == 1 && bp.took(StreamKind.HASHES, 3).length == 1);
        bp.make(StreamKind.HASHES, (byte) 12);
        hp.make(StreamKind.HASHES, (byte) 13);
        cp2.make(StreamKind.ORDERS, (byte) 14);
        playUntil("Bob's hashes at the host, the host's at Bob, Cid's orders at the host", () -> hp.took(StreamKind.HASHES, 1).length == 1
                && bp.took(StreamKind.HASHES, 0).length == 1 && hp.took(StreamKind.ORDERS, 3).length == 1);
        assertEquals(0, cp2.took(StreamKind.HASHES, 1).length + cp2.took(StreamKind.HASHES, 0).length,
                "no hashes that began before Cid came");
        assertFalse(host.closed() || bob.closed() || cid2.closed());
    }

    /** A save that loads into another world on a PC never starts, as a built world doesn't. */
    @Test
    void aCoopSaveLoadedDifferentlyNeverStarts() throws Exception {
        startFromSave(new CoopSave(gameSave(), null), "Jamtopia");
        world(bob);
        world(cid);
        host.worldLoaded(77);
        bob.worldLoaded(77);
        cid.worldLoaded(78);
        for (SetupSession s : List.of(host, bob, cid))
            s.startSpot();
        until("Cid's mismatch on Bob's PC", () -> bob.factions().progress(2) == Progress.MISMATCH);
        assertFalse(host.factions().started());
    }

    /**
     * Spec §5 Co-op: a co-op campaign resumes as co-op from the host's save, with any players: Dan, who played it, isn't
     * here, and Bob and Cid, who never did, join. The campaign goes on under its id, name and seed, with these players.
     */
    @Test
    void aCoopCampaignResumesFromTheHostsSaveWithAnyPlayers() throws Exception {
        Campaign before = new Campaign(0x77L, "Jamtopia", 5, "hard", List.of(new Campaign.Player("Ann".hashCode(), "Ann", 0),
                new Campaign.Player("Dan".hashCode(), "Dan", 1)), sosgsgmp.setup.TitlesMode.NONE, true);
        byte[] save = gameSave();
        startFromSave(new CoopSave(save, before), "Jamtopia, save 4");
        assertArrayEquals(save, world(cid));
        assertEquals(new Campaign(0x77L, "Jamtopia", 5, "hard", List.of(new Campaign.Player("Ann".hashCode(), "Ann", 0),
                new Campaign.Player("Bob".hashCode(), "Bob", 1), new Campaign.Player("Cid".hashCode(), "Cid", 2)),
                sosgsgmp.setup.TitlesMode.NONE, true), host.campaign());
    }

    /** The save a co-op lobby starts from is the host's: a lobby from none takes none, and one from a save needs it. */
    @Test
    void aCoopLobbyFromASaveNeedsItsSave() throws Exception {
        HostedLobby plain = new HostedLobby(new LobbySettings("normal", 4).withCoop(true), "Ann", 1, BUILDS, 0);
        lobbies.add(plain);
        assertThrows(IllegalStateException.class, () -> plain.startFrom(new CoopSave(gameSave(), null)));
        HostedLobby from = new HostedLobby(new LobbySettings("normal", 4).withFromSave("Jamtopia"), "Ann", 1, BUILDS, 0);
        lobbies.add(from);
        join(from, "Bob");
        untilLobbies("Bob joined", () -> from.players().size() == 2);
        from.start();
        assertThrows(IllegalStateException.class, () -> from.handOver(hostWorld, hostWorld), "no save to send");
        assertThrows(IllegalArgumentException.class, () -> new CoopSave(new byte[0], null));
        Campaign own = new Campaign(1, "Own", 1, "normal", List.of(new Campaign.Player(1, "Ann", 0), new Campaign.Player(2, "Bob", 1)));
        assertThrows(IllegalArgumentException.class, () -> new CoopSave(gameSave(), own), "not a co-op campaign");
    }

    @Test
    void initializeBuildsOnceAndSendsTheSaveToEveryPc() throws Exception {
        byte[] save = initialize();
        assertEquals(1, hostWorld.built.size());
        assertEquals(List.of("Ann", "Bob", "Cid"), hostWorld.built.get(0).stream().map(FactionPick::name).toList(), "slot order");
        assertEquals("normal", hostWorld.difficulty, "the lobby's difficulty");
        assertTrue(bobWorld.built.isEmpty() && cidWorld.built.isEmpty(), "only the host builds");
        assertArrayEquals(FakeWorld.save(hostWorld.built.get(0)), save);
        assertEquals(null, host.takeWorld(), "taken once");
        assertArrayEquals(save, world(bob));
        assertArrayEquals(save, world(cid));
        assertEquals(1, bob.factions().slotOf(1));
        assertEquals(2, cid.factions().slotOf(2));
        assertFalse(host.factions().canInitialize(), "the picks are locked");
    }

    /** SOS-158: the host's Generate opens the window on every PC, generates once it shows, and closes it with the results. */
    @Test
    void theWorldGenerationWindowOpensBeforeTheBuildAndClosesWithEveryResult() throws Exception {
        startSetup();
        build(256);
        host.generate(A);
        assertEquals(Loading.Kind.WORLD_GENERATION, host.loading().shown().kind());
        assertTrue(hostWorld.generated.isEmpty(), "the host generates only once its window has been drawn");
        boolean[] opened = new boolean[2]; // each opening is told once: kept here as it comes
        until("the window on every joining PC", () -> (opened[0] |= bob.loading().takeOpened() != null)
                & (opened[1] |= cid.loading().takeOpened() != null));
        until("matching results", host.step()::canConfirm);
        until("closed on every PC", () -> host.loading().shown() == null && bob.loading().shown() == null && cid.loading().shown() == null);
        assertEquals("by the host", bob.loading().takeClosed().how());
        assertEquals(List.of(A), hostWorld.generated);
    }

    /** SOS-158: Initialize World opens the window on every PC; it closes once the last PC has loaded the world. */
    @Test
    void theWorldInitializationWindowClosesOnceEveryPcLoaded() throws Exception {
        initialize();
        until("the window on every joining PC", () -> bob.loading().shown() != null && cid.loading().shown() != null);
        assertEquals(Loading.Kind.WORLD_INITIALIZATION, cid.loading().shown().kind());
        world(bob);
        world(cid);
        host.worldLoaded(77);
        bob.worldLoaded(77);
        until("Bob's load on the host", () -> host.factions().progress(1) == Progress.LANDING);
        assertEquals(Loading.Kind.WORLD_INITIALIZATION, host.loading().shown().kind(), "Cid is still loading");
        cid.worldLoaded(78); // a mismatch is loaded too: the setup shows it, the window has nothing more to wait for
        until("closed on every PC", () -> host.loading().shown() == null && bob.loading().shown() == null && cid.loading().shown() == null);
    }

    @Test
    void everyPcsLoadReachesEveryPc() throws Exception {
        initialize();
        world(bob);
        world(cid);
        host.worldLoaded(77);
        bob.worldLoaded(77);
        cid.worldLoaded(78);
        until("every load on the host", () -> host.factions().progress(1) == Progress.LANDING && host.factions().progress(2) == Progress.MISMATCH);
        until("Cid's mismatch on Bob's PC", () -> bob.factions().progress(2) == Progress.MISMATCH && bob.factions().progress(0) == Progress.LANDING);
        until("Bob loaded on Cid's PC", () -> cid.factions().progress(1) == Progress.LANDING);
    }

    @Test
    void theGameStartsEverywhereOnceEveryLandingPartyIsPlaced() throws Exception {
        initialize();
        world(bob);
        world(cid);
        host.worldLoaded(77);
        bob.worldLoaded(77);
        cid.worldLoaded(77);
        bob.startSpot();
        host.startSpot();
        until("Ann and Bob ready on Cid's PC", () -> cid.factions().progress(0) == Progress.READY && cid.factions().progress(1) == Progress.READY);
        assertFalse(host.factions().started() || cid.factions().started(), "Cid hasn't placed");
        until("Cid still landing on Bob's PC", () -> bob.factions().progress(2) == Progress.LANDING);
        cid.startSpot();
        until("started everywhere", () -> host.factions().started() && bob.factions().started() && cid.factions().started());
    }

    @Test
    void theEngineStreamsReachTheirTakersOnceEach() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort bp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort cp = new EngineLinkTest.FakePort();
        playing(hp, bp, cp);
        int b = host.factions().slotOf(bob.localPlayerId());
        int c = host.factions().slotOf(cid.localPlayerId());
        hp.make(StreamKind.AI_LOG, (byte) 1, (byte) 2, (byte) 3);
        hp.make(StreamKind.HASHES, (byte) 9);
        bp.make(StreamKind.ORDERS, (byte) 4, (byte) 5);
        bp.make(StreamKind.REPORTS, (byte) 6);
        cp.make(StreamKind.HASHES, (byte) 7);
        playUntil("every stream at its takers", () -> cp.took(StreamKind.AI_LOG, 0).length == 3 && bp.took(StreamKind.AI_LOG, 0).length == 3
                && hp.took(StreamKind.ORDERS, b).length == 2 && cp.took(StreamKind.REPORTS, b).length == 1
                && bp.took(StreamKind.HASHES, c).length == 1 && bp.took(StreamKind.HASHES, 0).length == 1 && cp.took(StreamKind.HASHES, 0).length == 1
                && hp.took(StreamKind.REPORTS, b).length == 1 && hp.took(StreamKind.HASHES, c).length == 1);
        assertArrayEquals(new byte[] {1, 2, 3}, cp.took(StreamKind.AI_LOG, 0));
        assertArrayEquals(new byte[] {4, 5}, hp.took(StreamKind.ORDERS, b));
        assertEquals(0, cp.took(StreamKind.ORDERS, b).length, "orders go to the host only");
        assertEquals(0, bp.took(StreamKind.REPORTS, b).length, "a PC gets none of its own back");
        hp.make(StreamKind.AI_LOG, (byte) 8);
        playUntil("more of the log", () -> cp.took(StreamKind.AI_LOG, 0).length == 4);
        assertArrayEquals(new byte[] {1, 2, 3, 8}, cp.took(StreamKind.AI_LOG, 0), "in order, each byte once");
    }

    @Test
    void aJoinersBattleSaveReachesEveryOtherPcWhole() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort bp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort cp = new EngineLinkTest.FakePort();
        playing(hp, bp, cp);
        int b = host.factions().slotOf(bob.localPlayerId());
        byte[] save = new byte[Protocol.MAX_STREAM_PIECE * 3 + 11];
        for (int i = 0; i < save.length; i++)
            save[i] = (byte) (i * 7);
        bp.make(StreamKind.BATTLE, BattleSaves.frame(900, save));
        playUntil("the battle save at the host and Cid", () -> hp.took(StreamKind.BATTLE, b).length == save.length + 12
                && cp.took(StreamKind.BATTLE, b).length == save.length + 12);
        BattleSaves at = new BattleSaves();
        at.in(b, cp.took(StreamKind.BATTLE, b));
        assertArrayEquals(save, at.take(900), "relayed by the host, whole and in order");
    }

    /**
     * City viewing over the network (SOS-82): Bob asks to view Cid's city, the host checks and passes the ask on, Cid
     * allows, the host begins the view; Cid's city (several pieces) and hashes reach Bob only, and Bob's close reaches the
     * host. Then the host views Bob's city, which Bob refuses.
     */
    @Test
    void aViewsAskAnswerCityHashesAndCloseTravelThroughTheHost() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int b = host.factions().slotOf(bob.localPlayerId());
        int c = host.factions().slotOf(cid.localPlayerId());
        int a = host.factions().slotOf(host.localPlayerId());
        bob.views().ask(c);
        ViewRequests.Pair[] check = new ViewRequests.Pair[1];
        playUntil("Bob's ask at the host", () -> (check[0] = host.views().takeCheck()) != null);
        assertEquals(new ViewRequests.Pair(b, c), check[0]);
        host.views().checked(check[0], null);
        playUntil("the ask at Cid", () -> cid.views().ask() != null);
        assertEquals(b, cid.views().ask().viewer());
        cid.views().answer(b, true);
        ViewRequests.Pair[] begin = new ViewRequests.Pair[1];
        playUntil("Cid's Allow at the host", () -> (begin[0] = host.views().takeBegin()) != null);
        host.views().begun(begin[0], null);
        sosgsgmp.net.Message.ViewAnswer[] answer = new sosgsgmp.net.Message.ViewAnswer[1];
        playUntil("the Allow at Bob", () -> (answer[0] = bob.views().takeAnswer()) != null);
        assertTrue(answer[0].allowed());

        byte[] city = new byte[Protocol.MAX_STREAM_PIECE * 3 + 11];
        for (int i = 0; i < city.length; i++)
            city[i] = (byte) (i * 5);
        cid.views().city(b, 1200, city);
        cid.views().hashes(b, new byte[] {4, 5, 6});
        byte[][] got = new byte[1][];
        playUntil("the city at Bob", () -> (got[0] = bob.views().takeCity(1200)) != null);
        assertArrayEquals(city, got[0]);
        playUntil("the hashes at Bob", () -> bob.views().takeHashes().length == 3);
        assertEquals(0, host.views().takeHashes().length, "the host only passes them on");
        bob.views().close(ViewRequests.CLOSED);
        ViewRequests.End[] end = new ViewRequests.End[1];
        playUntil("Bob's close at the host", () -> (end[0] = host.views().takeEnd()) != null);
        assertEquals(new ViewRequests.End(b, ViewRequests.CLOSED), end[0]);

        host.views().ask(b);
        host.views().checked(host.views().takeCheck(), null);
        playUntil("the host's ask at Bob", () -> bob.views().ask() != null);
        assertEquals(a, bob.views().ask().viewer());
        bob.views().answer(a, false);
        playUntil("Bob's refusal at the host", () -> (answer[0] = host.views().takeAnswer()) != null);
        assertFalse(answer[0].allowed());
        assertEquals(ViewRequests.REFUSED, answer[0].reason());
        assertFalse(host.closed() || bob.closed() || cid.closed());
    }

    /**
     * Hot-join (SOS-190): Dan says hello to the running game, and Eve is turned away while he joins. The host lets Dan
     * in, sends the snapshot and takes his pick; the restart reaches every PC, and every PC's new setup has Dan in its
     * roster and slot map, Dan the founding save, and the new session starts on every PC.
     */
    @Test
    void aPlayerJoinsTheRunningGameAndEveryPcRestartsWithThem() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        HostedLobby h = lobby;
        JoinedLobby jd = join(h, "Dan");
        playUntil("Dan's ask at the host", () -> {
            jd.update();
            return "Dan".equals(host.joinAsk()) && jd.running();
        });
        JoinedLobby je = join(h, "Eve");
        playUntil("Eve turned away", () -> {
            je.update();
            return je.closedReason() != null;
        });
        assertTrue(je.closedReason().contains(Refusal.JOIN_BUSY.text), je.closedReason());
        List<String> hostNotes = new ArrayList<>();
        for (String n; (n = host.takeNote()) != null;)
            hostNotes.add(n);
        assertTrue(hostNotes.stream().anyMatch(n -> n.startsWith("Eve (peer ") && n.endsWith("may not join: JOIN_BUSY")),
                "the host's playtest log says who was turned away and why (SOS-241): " + hostNotes);

        host.answerJoin(null);
        assertNull(host.joinAsk());
        assertEquals("Dan", host.joining());
        playUntil("Dan let in", () -> {
            jd.update();
            return jd.state() == LobbyState.STARTED;
        });
        FakeWorld danWorld = new FakeWorld();
        SetupSession dan = jd.handOver(danWorld, danWorld);
        assertTrue(dan.candidate());
        byte[] snapshot = new byte[Pieces.PIECE_BYTES + 21];
        for (int i = 0; i < snapshot.length; i++)
            snapshot[i] = (byte) (i * 3);
        host.sendSnapshot(snapshot);
        byte[][] snap = new byte[1][];
        playUntil("the snapshot at Dan", () -> {
            dan.update();
            return (snap[0] = dan.takeSettleWorld()) != null;
        });
        assertArrayEquals(snapshot, snap[0]);

        FactionPick pick = new FactionPick("HUMAN", "Dan's", "", new byte[0], 50, 60);
        dan.pick(pick);
        FactionPick[] got = new FactionPick[1];
        playUntil("Dan's pick at the host", () -> {
            dan.update();
            return (got[0] = host.takeJoinPick()) != null;
        });
        assertEquals(pick.name(), got[0].name());
        assertEquals(50, got[0].x());
        host.answerJoinPick(null);
        String[] picked = new String[1];
        playUntil("the host's answer at Dan", () -> {
            dan.update();
            return (picked[0] = dan.takeJoinPicked()) != null;
        });
        assertEquals("", picked[0], "taken");

        byte[] founding = new byte[Pieces.PIECE_BYTES * 2 + 5];
        for (int i = 0; i < founding.length; i++)
            founding[i] = (byte) (i * 7);
        int danId = jd.localPlayerId();
        SetupSession host2 = host.restart(4, 37, got[0], 1500, founding);
        SetupSession[] next = new SetupSession[3];
        SetupSession[] olds = {bob, cid, dan};
        until("the restart at every joined PC", () -> {
            host2.update();
            boolean all = true;
            for (int i = 0; i < 3; i++) {
                olds[i].update();
                if (next[i] == null)
                    next[i] = olds[i].takeRestart();
                all &= next[i] != null;
            }
            return all;
        });
        setups.clear();
        setups.add(host2);
        setups.addAll(List.of(next));
        for (SetupSession s : setups) {
            assertEquals(danId, s.restartInfo().newcomerId());
            assertEquals(4, s.restartInfo().number());
            assertEquals(1500, s.restartInfo().credits());
            assertEquals(37, s.restartInfo().campaign().player("Dan".hashCode()).slot());
        }
        byte[][] save = new byte[1][];
        until("the slot maps, and the founding save at Dan", () -> {
            if (save[0] == null && next[2].factions() != null && next[2].factions().initialized())
                save[0] = next[2].takeWorld();
            for (SetupSession s : setups)
                if (s.factions() == null || !s.factions().initialized())
                    return false;
            return save[0] != null && next[0].players().size() == 4;
        });
        assertArrayEquals(founding, save[0]);
        for (SetupSession s : setups)
            assertEquals(37, s.factions().slotOf(danId), "Dan's slot on every PC");
        for (SetupSession s : setups)
            s.worldLoaded(77);
        for (SetupSession s : setups)
            s.startSpot();
        until("the new session started everywhere", () -> {
            for (SetupSession s : setups)
                if (!s.factions().started())
                    return false;
            return true;
        });
        assertFalse(host2.closed() || next[0].closed() || next[1].closed() || next[2].closed());
    }

    /** Every PC loaded the world, landed and plays with these engines. */
    private void playing(EnginePort hp, EnginePort bp, EnginePort cp) throws Exception {
        initialize();
        world(bob);
        world(cid);
        for (SetupSession s : List.of(host, bob, cid))
            s.worldLoaded(77);
        for (SetupSession s : List.of(host, bob, cid))
            s.startSpot();
        until("started everywhere", () -> host.factions().started() && bob.factions().started() && cid.factions().started());
        host.play(hp);
        bob.play(bp);
        cid.play(cp);
    }

    @Test
    void theHostsWorldResyncReachesEveryPcWholeAndOnce() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        byte[] save = new byte[Pieces.PIECE_BYTES * 2 + 17];
        for (int i = 0; i < save.length; i++)
            save[i] = (byte) i;
        WorldResync sent = new WorldResync(1234, new byte[] {5, 6, 7}, save);
        host.resync(sent);
        WorldResync own = host.takeResync();
        assertEquals(1234, own.step());
        assertNull(host.takeResync(), "taken once");
        WorldResync[] got = new WorldResync[2];
        playUntil("the resync at both joiners", () -> {
            if (got[0] == null)
                got[0] = bob.takeResync();
            if (got[1] == null)
                got[1] = cid.takeResync();
            return got[0] != null && got[1] != null;
        });
        for (WorldResync r : got) {
            assertEquals(1234, r.step());
            assertArrayEquals(new byte[] {5, 6, 7}, r.state());
            assertArrayEquals(save, r.save());
        }
        playUntil("a few more rounds", () -> true);
        assertNull(bob.takeResync(), "taken once, and nothing more came");
        assertThrows(IllegalStateException.class, () -> bob.resync(sent), "only the host resyncs");
    }

    @Test
    void saveAndExitsCampaignSaveReachesEveryPcAsOneThatEndsTheSession() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        SaveOrder order = new SaveOrder(1, 960, CampaignRecord.Kind.SAVE, 0, host.campaign(), true);
        host.orderSave(order);
        assertEquals(order, host.takeSaveOrder());
        SaveOrder[] got = new SaveOrder[2];
        playUntil("the order at both joiners", () -> {
            if (got[0] == null)
                got[0] = bob.takeSaveOrder();
            if (got[1] == null)
                got[1] = cid.takeSaveOrder();
            return got[0] != null && got[1] != null;
        });
        assertEquals(order, got[0]);
        assertEquals(order, got[1]);
        assertTrue(got[0].exit() && got[1].exit(), "the session ends after it on every PC");
        assertThrows(IllegalStateException.class, () -> cid.orderSave(order), "only the host chooses Save and exit");
    }

    @Test
    void aCampaignSaveReachesEveryPcAndEndsOnceEveryPcReported() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        Campaign c = host.campaign();
        assertEquals(List.of(new Campaign.Player("Ann".hashCode(), "Ann", 0), new Campaign.Player("Bob".hashCode(), "Bob", 1),
                new Campaign.Player("Cid".hashCode(), "Cid", 2)), c.players(), "every player's key and slot");
        assertNull(bob.campaign(), "a joining PC learns the campaign from the first save order");
        SaveOrder order = new SaveOrder(1, 660, CampaignRecord.Kind.SAVE, 0, c, false);
        host.orderSave(order);
        assertEquals(order, host.takeSaveOrder());
        assertNull(host.takeSaveOrder(), "taken once");
        assertThrows(IllegalStateException.class, () -> host.orderSave(new SaveOrder(2, 700, CampaignRecord.Kind.AUTO, 3, c, false)),
                "one save at a time");
        SaveOrder[] got = new SaveOrder[2];
        playUntil("the order at both joiners", () -> {
            if (got[0] == null)
                got[0] = bob.takeSaveOrder();
            if (got[1] == null)
                got[1] = cid.takeSaveOrder();
            return got[0] != null && got[1] != null;
        });
        assertEquals(order, got[0]);
        assertEquals(order, got[1]);
        assertEquals(c, bob.campaign());

        host.saved(1, 55, null);
        bob.saved(1, 55, null);
        playUntil("a few rounds", () -> true);
        assertNull(host.takeSaveDone(1), "Cid hasn't reported");
        assertNull(bob.takeSaveDone(1));
        cid.saved(1, 56, null);
        String[] done = new String[3];
        playUntil("the outcome on every PC", () -> {
            if (done[0] == null)
                done[0] = host.takeSaveDone(1);
            if (done[1] == null)
                done[1] = bob.takeSaveDone(1);
            if (done[2] == null)
                done[2] = cid.takeSaveDone(1);
            return done[0] != null && done[1] != null && done[2] != null;
        });
        for (String o : done)
            assertEquals("Cid's world differs from the host's", o);
        assertNull(host.takeSaveDone(1), "given once");
        host.orderSave(new SaveOrder(2, 700, CampaignRecord.Kind.AUTO, 3, c, false)); // the next save can start
        assertThrows(IllegalStateException.class, () -> bob.orderSave(order), "only the host orders saves");
    }

    /**
     * Bob hosts a campaign Ann started: Ann is slot 0 and Bob slot 2, so the host isn't slot 0. Cid isn't in it, and
     * Ann's key can't join twice.
     */
    @Test
    void aResumedCampaignKeepsEverySlotAndPlaysWithAnyHostSlot() throws Exception {
        Campaign c = new Campaign(0x1234L, "Ann's campaign", 99, "normal",
                List.of(new Campaign.Player("Ann".hashCode(), "Ann", 0), new Campaign.Player("Bob".hashCode(), "Bob", 2)));
        HostedLobby h = new HostedLobby(LobbySettings.resuming(new LobbySettings.Resume(c, 3)), "Bob", "Bob".hashCode(), BUILDS, 0);
        lobby = h;
        lobbies.add(h);
        JoinedLobby jc = join(h, "Cid");
        untilLobbies("Cid refused", () -> jc.state() == LobbyState.CLOSED);
        assertEquals(Refusal.NOT_IN_CAMPAIGN.text, jc.closedReason());
        assertFalse(h.canStart(), "Ann isn't in");
        JoinedLobby ja = join(h, "Ann");
        untilLobbies("Ann joined", () -> h.players().size() == 2 && ja.players().size() == 2);
        assertEquals(new LobbySettings.Resume(c, 3), ja.settings().resume(), "the joiner knows what resumes");
        JoinedLobby again = join(h, "Ann");
        untilLobbies("Ann's key refused the second time", () -> again.state() == LobbyState.CLOSED);
        assertEquals(Refusal.ALREADY_JOINED.text, again.closedReason());
        h.start();
        untilLobbies("Ann started", () -> ja.state() == LobbyState.STARTED);
        host = h.handOver(hostWorld, hostWorld);
        SetupSession ann = ja.handOver(bobWorld, bobWorld);
        setups.addAll(List.of(host, ann));

        assertTrue(host.factions().initialized(), "a resume needs no map, picks or build");
        assertEquals(2, host.factions().slotOf(host.localPlayerId()));
        until("the slots on Ann's PC", () -> ann.factions().initialized());
        assertEquals(0, ann.factions().slotOf(ann.localPlayerId()));
        assertEquals(c, ann.campaign());
        host.worldLoaded(42);
        ann.worldLoaded(42);
        host.startSpot();
        ann.startSpot();
        until("started on both", () -> host.factions().started() && ann.factions().started());
        assertTrue(hostWorld.built.isEmpty(), "nothing was built");

        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort ap = new EngineLinkTest.FakePort();
        host.play(hp);
        ann.play(ap);
        hp.make(StreamKind.AI_LOG, (byte) 1, (byte) 2);
        ap.make(StreamKind.ORDERS, (byte) 3);
        playUntil("the host's log at Ann, Ann's orders at the host", () -> ap.took(StreamKind.AI_LOG, 2).length == 2
                && hp.took(StreamKind.ORDERS, 0).length == 1);
    }

    /** {@link #until}, with every playing PC sending what its engine made each round. */
    private void playUntil(String what, BooleanSupplier condition) throws InterruptedException {
        playUntil(what, 5_000, condition);
    }

    private void playUntil(String what, long ms, BooleanSupplier condition) throws InterruptedException {
        until(what, ms, () -> {
            for (SetupSession s : setups)
                if (s.playing())
                    s.exchange();
            return condition.getAsBoolean();
        });
    }

    /**
     * Cid's PC leaves while a campaign save is open: every PC holds at the host's step plus the lead, the save stops
     * waiting for Cid, and the host's Continue reaches Bob once and marks Cid removed in the campaign (SOS-65).
     */
    @Test
    void aPlayerLeavingHoldsEveryPcUntilTheHostContinuesWithoutThem() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        playing(hp, new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int cidId = idOf(host, "Cid");
        SaveOrder order = new SaveOrder(1, 660, CampaignRecord.Kind.SAVE, 0, host.campaign(), false);
        host.orderSave(order);
        playUntil("the order at Bob", () -> bob.takeSaveOrder() != null);
        hp.step = 500;
        cid.leave();
        playUntil("Bob holds for Cid", () -> bob.departures().waiting());
        Departures.Gone g = new Departures.Gone(cidId, "Cid", 2);
        assertEquals(List.of(g), host.departures().gone());
        assertEquals(List.of(g), bob.departures().gone());
        assertEquals(500 + Departures.LEAD, host.departures().holdStep());
        assertEquals(500 + Departures.LEAD, bob.departures().holdStep(), "one hold step on every PC");
        assertEquals(List.of("Ann", "Bob"), names(host.players()));
        assertEquals(List.of("Ann", "Bob"), names(bob.players()));
        assertFalse(host.closed());

        host.saved(1, 9, null);
        bob.saved(1, 9, null);
        String[] done = new String[1];
        playUntil("the save done without Cid", () -> (done[0] = bob.takeSaveDone(1)) != null);
        assertTrue(done[0].contains("left the game"), done[0]);

        assertThrows(IllegalStateException.class, () -> bob.chooseGone(Departures.Choice.CONTINUE), "only the host chooses");
        host.chooseGone(Departures.Choice.CONTINUE);
        assertThrows(IllegalStateException.class, () -> host.chooseGone(Departures.Choice.RETURN), "once");
        playUntil("Bob hears Continue", () -> bob.departures().choice() == Departures.Choice.CONTINUE);
        assertTrue(host.campaign().players().get(2).removed(), "the next save marks Cid removed");
        assertFalse(host.campaign().players().get(1).removed());
        for (SetupSession s : List.of(host, bob)) {
            s.departures().continued();
            assertFalse(s.departures().waiting());
            assertEquals(List.of(g), s.departures().removed());
        }
        assertFalse(bob.closed());
    }

    /**
     * SOS-177: Cid's PC goes silent with its connection open. Once silent for {@link Departures#LOST_MS}, every PC
     * holds at one step with Cid lost, and Cid stays a player; heard again, the hold ends on every PC by itself and
     * nobody is removed.
     */
    @Test
    void aSilentPlayerIsLostThenBackAndTheHoldEndsByItself() throws Exception {
        System.setProperty(NetConditions.PROPERTY, "delay=0"); // every node gets the test outages
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        playing(hp, new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int cidId = idOf(host, "Cid");
        hp.step = 500;
        cid.testNetwork().outage(8);
        playUntil("Bob holds for Cid, lost", 10_000, () -> bob.departures().lost(cidId));
        assertTrue(host.departures().lost(cidId));
        assertEquals(500 + Departures.LEAD, host.departures().holdStep());
        assertEquals(500 + Departures.LEAD, bob.departures().holdStep(), "one hold step on every PC");
        assertEquals(List.of("Ann", "Bob", "Cid"), names(host.players()), "a lost player stays");
        assertNull(bob.departures().choice(), "nobody chose");
        playUntil("the hold over on every PC", 10_000, () -> !host.departures().waiting() && !bob.departures().waiting()
                && !cid.departures().waiting() && !host.departures().lost(cidId));
        assertEquals(-1, bob.departures().holdStep());
        assertEquals(List.of(), host.departures().removed());
        assertEquals(List.of(), bob.departures().removed());
        assertFalse(cid.closed());
        assertEquals(List.of("Ann", "Bob", "Cid"), names(bob.players()));
    }

    /**
     * SOS-178: the engine streams flow while Cid's connection is cut, then the host's (Bob's and Cid's both), then
     * Cid's again inside an 8 s outage. Every byte reaches its takers once and in order; the outage alone makes Cid
     * lost, and the hold ends by itself; nobody is removed and no session ends.
     */
    @Test
    void cutConnectionsComeBackWithEveryEngineByteOnceAndNobodyRemoved() throws Exception {
        System.setProperty(NetConditions.PROPERTY, "delay=0");
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort bp = new EngineLinkTest.FakePort();
        EngineLinkTest.FakePort cp = new EngineLinkTest.FakePort();
        playing(hp, bp, cp);
        int cidId = idOf(host, "Cid");
        int c = host.factions().slotOf(cid.localPlayerId());
        ByteArrayOutputStream log = new ByteArrayOutputStream(), orders = new ByteArrayOutputStream();
        for (int i = 0; i < 120; i++) {
            byte[] l = {(byte) i, (byte) (i * 7)};
            hp.make(StreamKind.AI_LOG, l);
            log.writeBytes(l);
            byte[] o = {(byte) (i * 3)};
            cp.make(StreamKind.ORDERS, o);
            orders.writeBytes(o);
            if (i == 30)
                cid.testNetwork().cutAll();
            if (i == 70)
                host.testNetwork().cutAll();
            for (SetupSession s : setups)
                s.exchange();
            Thread.sleep(5);
        }
        playUntil("every byte at its taker", 10_000, () -> cp.took(StreamKind.AI_LOG, 0).length == log.size()
                && bp.took(StreamKind.AI_LOG, 0).length == log.size() && hp.took(StreamKind.ORDERS, c).length == orders.size());
        assertArrayEquals(log.toByteArray(), cp.took(StreamKind.AI_LOG, 0));
        assertArrayEquals(log.toByteArray(), bp.took(StreamKind.AI_LOG, 0));
        assertArrayEquals(orders.toByteArray(), hp.took(StreamKind.ORDERS, c));
        assertFalse(host.departures().waiting(), "a cut that comes back at once holds nobody");

        hp.step = 500;
        cid.testNetwork().outage(8);
        cid.testNetwork().cutAll();
        hp.make(StreamKind.AI_LOG, (byte) 99);
        playUntil("every PC holds for Cid, lost", 10_000, () -> host.departures().lost(cidId) && bob.departures().lost(cidId));
        playUntil("the hold over on every PC", 15_000, () -> !host.departures().waiting() && !bob.departures().waiting()
                && !cid.departures().waiting() && cp.took(StreamKind.AI_LOG, 0).length == log.size() + 1);
        assertEquals(List.of(), host.departures().removed());
        assertFalse(cid.closed());
        assertFalse(bob.closed());
        assertEquals(List.of("Ann", "Bob", "Cid"), names(bob.players()));
    }

    /**
     * SOS-180: a peer may run past the host's step plus the lead, up to the AI log's horizon (N1-jcuts: Joiner was 65
     * steps ahead and crashed on a hold it had passed). The hold then starts past the furthest a peer may have run.
     */
    @Test
    void aHoldStartsPastTheFurthestAPeerMayHaveRun() throws Exception {
        System.setProperty(NetConditions.PROPERTY, "delay=0");
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        playing(hp, new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int cidId = idOf(host, "Cid");
        hp.step = 500;
        hp.pastPeers = 600;
        cid.testNetwork().outage(8);
        playUntil("Bob holds for Cid, lost", 10_000, () -> bob.departures().lost(cidId));
        assertEquals(600, host.departures().holdStep());
        assertEquals(600, bob.departures().holdStep(), "one hold step on every PC");
        playUntil("the hold over on every PC", 10_000, () -> !host.departures().waiting() && !bob.departures().waiting()
                && !cid.departures().waiting());
    }

    /**
     * SOS-177: the host continues without a lost player: they are removed as one who left, and their PC, heard again,
     * is told so and its session ends.
     */
    @Test
    void theHostCanContinueWithoutALostPlayerWhoIsToldSo() throws Exception {
        System.setProperty(NetConditions.PROPERTY, "delay=0");
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int cidId = idOf(host, "Cid");
        cid.testNetwork().outage(12);
        cid.testNetwork().cutAll(); // and its connection breaks: it comes back to be told (SOS-178)
        playUntil("every PC holds for Cid, lost", 10_000, () -> host.departures().lost(cidId) && bob.departures().lost(cidId));
        host.chooseGone(Departures.Choice.CONTINUE);
        playUntil("Bob hears Continue", () -> bob.departures().choice() == Departures.Choice.CONTINUE);
        assertTrue(host.campaign().players().get(2).removed(), "the next save marks Cid removed");
        assertEquals(List.of("Ann", "Bob"), names(host.players()));
        playUntil("Cid told it was removed", 15_000, () -> cid.closed());
        assertEquals(Refusal.REMOVED.text, cid.closedReason());
        assertFalse(bob.closed());
    }

    /** Spec §11 Host disconnect: the host's game ends without a word in play; every joining PC's session says so. */
    @Test
    void aHostThatDisconnectsInPlayEndsEveryJoiningSessionWithWhatToDo() throws Exception {
        System.setProperty(NetConditions.PROPERTY, "delay=0"); // the host's node can close without its Leave
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        host.testNetwork().close();
        playUntil("both joining sessions ended", () -> bob.closed() && cid.closed());
        for (SetupSession s : List.of(bob, cid)) {
            assertTrue(s.closedReason().startsWith("The host disconnected. "), s.closedReason());
            assertTrue(s.closedReason().endsWith(" Resume the campaign from Load Saved Lobby."), s.closedReason());
        }
    }

    @Test
    void returnToTheLastSaveEndsTheSessionOnEveryPc() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        cid.leave();
        playUntil("Bob holds for Cid", () -> bob.departures().waiting());
        host.chooseGone(Departures.Choice.RETURN);
        until("Bob's session ended", () -> bob.closed());
        assertEquals(Departures.Choice.RETURN, bob.departures().choice());
        assertTrue(host.closed());
        assertEquals("The host chose to return to the last save. Resume the campaign from Load Saved Lobby.", bob.closedReason());
        assertEquals("You chose to return to the last save. Resume the campaign from Load Saved Lobby.", host.closedReason());
    }

    /** A joining player's Quit reaches the host once; asking again, or another player asking, changes nothing (SOS-79). */
    @Test
    void aQuitAskReachesTheHostOnce() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int bobId = idOf(host, "Bob");
        int cidId = idOf(host, "Cid");
        assertThrows(IllegalStateException.class, () -> host.askQuit(), "the host quits through its own save");
        bob.askQuit();
        bob.askQuit();
        int[] asked = {-1};
        playUntil("Bob's ask at the host", () -> (asked[0] = host.takeQuitAsk()) >= 0);
        assertEquals(bobId, asked[0]);
        cid.askQuit();
        bob.cursor(Cursors.WORLD, 1, 2); // each PC's messages arrive in order: once their cursors are here, so are their asks
        cid.cursor(Cursors.WORLD, 3, 4);
        playUntil("both cursors at the host", () -> at(host, bobId, 1, 2) && at(host, cidId, 3, 4));
        assertEquals(-1, host.takeQuitAsk(), "the session ends with Bob's ask: later asks change nothing");
        assertEquals(-1, bob.takeQuitAsk(), "only the host takes asks");
        assertFalse(host.closed());
    }

    /**
     * SOS-231, a battle's restart by vote: Bob's call reaches the host, which opens it for all three players; a second
     * call while it is open is refused to its caller only; Cid's Yes makes the majority, and every PC hears the opening
     * and the result once, in the host's order.
     */
    @Test
    void aRestartVoteTravelsThroughTheHostAndEveryPcHearsItsResult() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int bobId = idOf(host, "Bob");
        bob.callRestart(1234);
        Message.RestartVote[] heard = new Message.RestartVote[3];
        playUntil("the opening on every PC", () -> {
            List<SetupSession> all = List.of(host, bob, cid);
            for (int i = 0; i < 3; i++)
                if (heard[i] == null)
                    heard[i] = all.get(i).restartVotes().take();
            return heard[0] != null && heard[1] != null && heard[2] != null;
        });
        for (Message.RestartVote v : heard) {
            assertEquals(Message.RestartVote.OPEN, v.state());
            assertEquals(bobId, v.callerId());
            assertEquals(1234, v.battle());
            assertEquals(3, v.voters());
        }
        int vote = heard[0].vote();
        assertEquals(1234, host.restartVotes().open().battle());
        host.callRestart(55);
        Message.RestartVote refused = host.restartVotes().take();
        assertEquals(Message.RestartVote.REFUSED, refused.state(), "the host's own second call, for it only");
        cid.answerRestart(vote, true);
        playUntil("the result on every PC", () -> {
            List<SetupSession> all = List.of(host, bob, cid);
            for (int i = 0; i < 3; i++)
                if (heard[i].state() == Message.RestartVote.OPEN) {
                    Message.RestartVote v = all.get(i).restartVotes().take();
                    if (v != null)
                        heard[i] = v;
                }
            return heard[0].state() != Message.RestartVote.OPEN && heard[1].state() != Message.RestartVote.OPEN
                    && heard[2].state() != Message.RestartVote.OPEN;
        });
        for (Message.RestartVote v : heard) {
            assertEquals(Message.RestartVote.PASSED, v.state());
            assertEquals(2, v.yes());
        }
        assertNull(host.restartVotes().open());
        host.checkRestart(null);
        bob.cursor(Cursors.WORLD, 5, 6); // once it is at Cid, so would be anything the host sent before it
        playUntil("Bob's cursor at Cid", () -> at(cid, bobId, 5, 6));
        assertNull(bob.restartVotes().take(), "heard once");
        assertNull(cid.restartVotes().take());
    }

    /**
     * SOS-194, Leave and freeze: Bob's ask reaches the host once; the host's save names him its quitter and plays on;
     * once every PC saved, the campaign has Bob frozen, the host takes him once to freeze, and his leaving holds nobody:
     * Cid sees him off the roster.
     */
    @Test
    void aPlayerWhoLeavesFrozenLeavesAfterTheSaveWithoutAHold() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        int bobId = idOf(host, "Bob");
        assertThrows(IllegalStateException.class, () -> host.askFreeze(), "the host can't leave frozen");
        bob.askFreeze();
        bob.askFreeze();
        int[] asked = {-1};
        playUntil("Bob's ask at the host", () -> (asked[0] = host.takeFreezeAsk()) >= 0);
        assertEquals(bobId, asked[0]);
        bob.cursor(Cursors.WORLD, 1, 2); // Bob's messages arrive in order: once his cursor is here, so is his second ask
        playUntil("Bob's cursor at the host", () -> at(host, bobId, 1, 2));
        assertEquals(-1, host.takeFreezeAsk(), "asking again changes nothing");
        assertEquals(-1, bob.takeFreezeAsk(), "only the host takes asks");

        SaveOrder order = new SaveOrder(1, 660, CampaignRecord.Kind.SAVE, 0, host.campaign(), false, bobId);
        host.orderSave(order);
        playUntil("the order at Bob and Cid", () -> bob.takeSaveOrder() != null && cid.takeSaveOrder() != null);
        assertEquals(-1, host.takeFrozenLeaver(), "not before the save is done");
        host.saved(1, 9, null);
        bob.saved(1, 9, null);
        cid.saved(1, 9, null);
        playUntil("the save done at Bob", () -> bob.takeSaveDone(1) != null);
        assertTrue(host.campaign().inSlot(1).frozen(), "the next save keeps Bob frozen");
        assertFalse(host.campaign().inSlot(2).frozen());
        assertEquals(bobId, host.takeFrozenLeaver());
        assertEquals(-1, host.takeFrozenLeaver(), "once");

        bob.leave();
        playUntil("Cid sees Bob go", () -> names(cid.players()).equals(List.of("Ann", "Cid")));
        assertEquals(List.of("Ann", "Cid"), names(host.players()));
        assertFalse(host.departures().waiting(), "no hold for a player who left frozen");
        assertFalse(cid.departures().waiting());
        assertFalse(host.closed());
        assertFalse(cid.closed());
    }

    /** SOS-194: the host's Freeze them reaches every PC as Freeze, and marks the player frozen, not removed. */
    @Test
    void theHostCanFreezeAPlayerWhoLeft() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        playing(hp, new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        hp.step = 500;
        cid.leave();
        playUntil("Bob holds for Cid", () -> bob.departures().waiting());
        host.chooseGone(Departures.Choice.FREEZE);
        playUntil("Bob hears Freeze them", () -> bob.departures().choice() == Departures.Choice.FREEZE);
        assertTrue(host.campaign().inSlot(2).frozen());
        assertFalse(host.campaign().inSlot(2).removed());
        for (SetupSession s : List.of(host, bob)) {
            s.departures().continued();
            assertFalse(s.departures().waiting());
            assertEquals(List.of(), s.departures().removed(), "a frozen player isn't removed");
        }
        assertFalse(bob.closed());
    }

    /**
     * SOS-195: Cid, frozen, says hello again and is asked about as coming back, not refused as already in the game. On
     * Accept there is no snapshot: the host's rejoin files reach every PC whole, Cid's too, before the restart, which
     * thaws Cid's slot in the campaign and gives every PC's new setup Cid back in slot 2.
     */
    @Test
    void aFrozenPlayerComesBackAndEveryPcRestartsWithTheHostsWorld() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        playing(hp, new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        hp.step = 500;
        cid.leave();
        playUntil("Bob holds for Cid", () -> bob.departures().waiting());
        host.chooseGone(Departures.Choice.FREEZE);
        playUntil("Bob hears Freeze them", () -> bob.departures().choice() == Departures.Choice.FREEZE);
        for (SetupSession s : List.of(host, bob))
            s.departures().continued();
        setups.remove(cid);

        HostedLobby h = lobby;
        // Cid's game calls him otherwise now: the host asks about him by the campaign's name (SOS-196 G2)
        JoinedLobby jc = new JoinedLobby("127.0.0.1", h.port(), "Cid the Second", "Cid".hashCode(), BUILDS);
        lobbies.add(jc);
        playUntil("Cid's ask at the host", () -> {
            jc.update();
            return "Cid".equals(host.joinAsk()) && jc.running();
        });
        assertTrue(host.joinReturning());
        assertTrue(jc.returning(), "Cid hears that he comes back");
        host.answerJoin(null);
        playUntil("Cid let in", () -> {
            jc.update();
            return jc.state() == LobbyState.STARTED;
        });
        FakeWorld cidWorld = new FakeWorld();
        SetupSession cidBack = jc.handOver(cidWorld, cidWorld);
        assertTrue(cidBack.candidate());

        byte[] files = new byte[Pieces.PIECE_BYTES * 3 + 11];
        for (int i = 0; i < files.length; i++)
            files[i] = (byte) (i * 5);
        int cidId = jc.localPlayerId();
        assertThrows(IllegalStateException.class, () -> host.restart(5, 2, null, 0, new byte[1]), "no pick for a rejoin");
        SetupSession host2 = host.restartRejoin(5, files);
        SetupSession[] next = new SetupSession[2];
        SetupSession[] olds = {bob, cidBack};
        until("the restart at Bob and Cid", () -> {
            host2.update();
            boolean all = true;
            for (int i = 0; i < 2; i++) {
                olds[i].update();
                if (next[i] == null)
                    next[i] = olds[i].takeRestart();
                all &= next[i] != null;
            }
            return all;
        });
        setups.clear();
        setups.add(host2);
        setups.addAll(List.of(next));
        for (SetupSession s : setups) {
            assertTrue(s.restartInfo().rejoins());
            assertEquals(2, s.restartInfo().rejoinSlot());
            assertEquals(cidId, s.restartInfo().newcomerId());
            assertEquals(5, s.restartInfo().number());
            assertFalse(s.restartInfo().campaign().inSlot(2).frozen(), "Cid is back in the campaign");
            assertArrayEquals(files, s.rejoinFiles(), "the host's rejoin files, whole, on every PC");
        }
        until("the slot maps", () -> {
            for (SetupSession s : setups)
                if (s.factions() == null || !s.factions().initialized())
                    return false;
            return next[0].players().size() == 3;
        });
        for (SetupSession s : setups)
            assertEquals(2, s.factions().slotOf(cidId), "Cid's slot on every PC");
        assertFalse(host2.closed() || next[0].closed() || next[1].closed());
    }

    /**
     * Spec §11 Removing a player: Cid leaves and the host continues without him. His PC says hello again with the same
     * key: the host is asked about a new player, not a returning one. On Accept and his pick, the restart's campaign lists
     * his key twice, removed in his old slot and playing in his new one, and the next resume's lobby takes him and gives
     * him the new slot.
     */
    @Test
    void aRemovedPlayerJoinsTheRunningGameAgainAsANewPlayer() throws Exception {
        EngineLinkTest.FakePort hp = new EngineLinkTest.FakePort();
        playing(hp, new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        hp.step = 500;
        cid.leave();
        playUntil("Bob holds for Cid", () -> bob.departures().waiting());
        host.chooseGone(Departures.Choice.CONTINUE);
        playUntil("Bob hears Continue", () -> bob.departures().choice() == Departures.Choice.CONTINUE);
        for (SetupSession s : List.of(host, bob))
            s.departures().continued();
        setups.remove(cid);
        assertTrue(host.campaign().inSlot(2).refused(), "Cid is removed");

        int cidId = newPlayerJoins("Cid", 37, 4).localPlayerId();
        long cidKey = "Cid".hashCode();
        for (SetupSession s : setups) {
            Campaign c = s.restartInfo().campaign();
            assertEquals(List.of(new Campaign.Player(cidKey, "Cid", 2, true), new Campaign.Player(cidKey, "Cid", 37)),
                    c.players().stream().filter(p -> p.key() == cidKey).toList(), "the old entry stays, with its slot");
            assertEquals(new Campaign.Player(cidKey, "Cid", 37), c.player(cidKey), "the new entry");
        }
        for (SetupSession s : setups)
            assertEquals(37, s.factions().slotOf(cidId), "Cid's new slot on every PC");
        for (SetupSession s : setups)
            assertFalse(s.closed());

        // the next resume: Ann hosts it, Bob and Cid join, and Cid gets his new slot
        Campaign c = host.restartInfo().campaign();
        HostedLobby h = new HostedLobby(LobbySettings.resuming(new LobbySettings.Resume(c, 4)), "Ann", "Ann".hashCode(), BUILDS, 0);
        lobbies.add(h);
        JoinedLobby jb = join(h, "Bob");
        JoinedLobby jc = join(h, "Cid");
        until("Bob and Cid in the resume's lobby", () -> {
            for (LobbySession l : List.of(h, jb, jc))
                l.update();
            return h.players().size() == 3 && jb.players().size() == 3 && jc.players().size() == 3;
        });
        h.start();
        until("the resume started", () -> {
            for (LobbySession l : List.of(h, jb, jc))
                l.update();
            return jb.state() == LobbyState.STARTED && jc.state() == LobbyState.STARTED;
        });
        SetupSession annR = h.handOver(hostWorld, hostWorld);
        SetupSession bobR = jb.handOver(bobWorld, bobWorld);
        SetupSession cidR = jc.handOver(cidWorld, cidWorld);
        setups.addAll(List.of(annR, bobR, cidR));
        until("the slots on Cid's PC", () -> cidR.factions() != null && cidR.factions().initialized());
        assertEquals(37, annR.factions().slotOf(jc.localPlayerId()), "the host gives Cid his new slot");
        assertEquals(37, cidR.factions().slotOf(cidR.localPlayerId()));
    }

    /**
     * Hot-join as far as the restart's slot maps: {@code name} says hello to the running game, the host accepts him as a
     * new player and takes his pick, and every PC restarts from campaign save {@code number} with him in {@code slot}.
     * {@link #host} and {@link #setups} are the restarted ones; returns the newcomer's.
     */
    private SetupSession newPlayerJoins(String name, int slot, int number) throws Exception {
        JoinedLobby j = join(lobby, name);
        playUntil(name + "'s ask at the host", () -> {
            j.update();
            return name.equals(host.joinAsk()) && j.running();
        });
        assertFalse(host.joinReturning(), "a new player, not one coming back");
        assertFalse(j.returning());
        host.answerJoin(null);
        playUntil(name + " let in", () -> {
            j.update();
            return j.state() == LobbyState.STARTED;
        });
        FakeWorld w = new FakeWorld();
        SetupSession candidate = j.handOver(w, w);
        assertTrue(candidate.candidate());
        candidate.pick(new FactionPick("HUMAN", name + " again", "", new byte[0], 70, 80));
        FactionPick[] got = new FactionPick[1];
        playUntil(name + "'s pick at the host", () -> {
            candidate.update();
            return (got[0] = host.takeJoinPick()) != null;
        });

        SetupSession host2 = host.restart(number, slot, got[0], 1500, new byte[Pieces.PIECE_BYTES + 3]);
        List<SetupSession> olds = new ArrayList<>(setups);
        olds.remove(host);
        olds.add(candidate);
        SetupSession[] next = new SetupSession[olds.size()];
        until("the restart at every joined PC", () -> {
            host2.update();
            boolean all = true;
            for (int i = 0; i < next.length; i++) {
                olds.get(i).update();
                if (next[i] == null)
                    next[i] = olds.get(i).takeRestart();
                all &= next[i] != null;
            }
            return all;
        });
        setups.clear();
        setups.add(host2);
        setups.addAll(List.of(next));
        host = host2;
        for (SetupSession s : setups)
            assertFalse(s.freezesMissing(), "a restart has nobody missing: nothing to freeze or remove");
        until("the slot maps", () -> {
            for (SetupSession s : setups)
                if (s.factions() == null || !s.factions().initialized())
                    return false;
            return true;
        });
        return next[next.length - 1];
    }

    /** After a restart: every PC loads, lands and plays again, each with a new engine. */
    private void playAgain() throws Exception {
        for (SetupSession s : setups)
            s.worldLoaded(77);
        for (SetupSession s : setups)
            s.startSpot();
        until("the restarted session started everywhere", () -> {
            for (SetupSession s : setups)
                if (!s.factions().started())
                    return false;
            return true;
        });
        for (SetupSession s : setups)
            s.play(new EngineLinkTest.FakePort());
    }

    /**
     * Batch 12 item 1: Bob is frozen; Dan joins in slot 37, is removed, and joins again in slot 38. Bob's hello is then
     * a return from a freeze, and the restart for his rejoin carries a campaign that still lists slot 37: Bob's game,
     * which froze before Dan came, adds a stand-in for every human slot the host's world has (MpWorldLoad.addMissedJoins).
     */
    @Test
    void aFrozenPlayersRejoinStillListsTheSlotOfAPlayerWhoWasRemovedAndJoinedAgain() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        bob.leave();
        playUntil("Cid holds for Bob", () -> cid.departures().waiting());
        host.chooseGone(Departures.Choice.FREEZE);
        playUntil("Cid hears Freeze them", () -> cid.departures().choice() == Departures.Choice.FREEZE);
        for (SetupSession s : List.of(host, cid))
            s.departures().continued();
        setups.remove(bob);

        SetupSession dan = newPlayerJoins("Dan", 37, 4);
        playAgain();
        dan.leave();
        setups.remove(dan);
        playUntil("every PC holds for Dan", () -> {
            for (SetupSession s : setups)
                if (!s.departures().waiting())
                    return false;
            return true;
        });
        host.chooseGone(Departures.Choice.CONTINUE);
        playUntil("every PC hears Continue", () -> {
            for (SetupSession s : setups)
                if (s.departures().choice() != Departures.Choice.CONTINUE)
                    return false;
            return true;
        });
        for (SetupSession s : setups)
            s.departures().continued();
        assertTrue(host.campaign().inSlot(37).refused(), "Dan is removed");

        newPlayerJoins("Dan", 38, 5);
        playAgain();
        JoinedLobby jb = join(lobby, "Bob");
        playUntil("Bob's ask at the host", () -> {
            jb.update();
            return "Bob".equals(host.joinAsk()) && jb.running();
        });
        assertTrue(host.joinReturning(), "Bob comes back from his freeze");
        host.answerJoin(null);
        playUntil("Bob let in", () -> {
            jb.update();
            return jb.state() == LobbyState.STARTED;
        });
        FakeWorld w = new FakeWorld();
        setups.add(jb.handOver(w, w));
        SetupSession rejoin = host.restartRejoin(6, new byte[Pieces.PIECE_BYTES + 1]);
        setups.add(rejoin);
        Campaign c = rejoin.restartInfo().campaign();
        long danKey = "Dan".hashCode();
        assertEquals(new Campaign.Player(danKey, "Dan", 37, true), c.inSlot(37), "the removed Dan's slot, for Bob's game");
        assertEquals(new Campaign.Player(danKey, "Dan", 38), c.player(danKey));
        assertEquals(List.of(0, 1, 2, 37, 38), c.players().stream().map(Campaign.Player::slot).sorted().toList(),
                "every human slot of the host's world");
    }

    /**
     * A campaign lists at most {@link LobbySettings#MAX_PLAYERS} players, the removed ones too: a save order and a resume
     * lobby carry no more. Ann and Bob resume one that lists 16, 14 of them removed; a new player's hello during play is
     * refused as full, before the host is asked.
     */
    @Test
    void aNewPlayersHelloIsRefusedWhenTheCampaignListsSixteenPlayers() throws Exception {
        List<Campaign.Player> in = new ArrayList<>();
        in.add(new Campaign.Player("Ann".hashCode(), "Ann", 0));
        in.add(new Campaign.Player("Bob".hashCode(), "Bob", 1));
        for (int slot = 2; slot < LobbySettings.MAX_PLAYERS; slot++)
            in.add(new Campaign.Player(1000 + slot, "Gone " + slot, slot, true));
        Campaign c = new Campaign(0x1234L, "Ann's campaign", 99, "normal", in);
        HostedLobby h = new HostedLobby(LobbySettings.resuming(new LobbySettings.Resume(c, 3)), "Ann", "Ann".hashCode(), BUILDS, 0);
        lobby = h;
        lobbies.add(h);
        JoinedLobby jb = join(h, "Bob");
        untilLobbies("Bob joined", () -> h.players().size() == 2 && jb.players().size() == 2);
        h.start();
        untilLobbies("Bob started", () -> jb.state() == LobbyState.STARTED);
        host = h.handOver(hostWorld, hostWorld);
        bob = jb.handOver(bobWorld, bobWorld);
        setups.addAll(List.of(host, bob));
        until("the slots on Bob's PC", () -> bob.factions().initialized());
        host.worldLoaded(42);
        bob.worldLoaded(42);
        host.startSpot();
        bob.startSpot();
        until("started on both", () -> host.factions().started() && bob.factions().started());
        host.play(new EngineLinkTest.FakePort());
        bob.play(new EngineLinkTest.FakePort());

        JoinedLobby jd = join(h, "Dan");
        playUntil("Dan refused", () -> {
            jd.update();
            return jd.closedReason() != null;
        });
        assertEquals(Refusal.GAME_FULL.text, jd.closedReason());
        assertNull(host.joinAsk(), "nobody to ask about");
    }

    /**
     * Spec §11 Resuming: Ann and Bob resume a campaign of three without Cid, Ann's Start choosing {@code freeze}. Every
     * PC's setup tells its load the host's choice; the host's campaign lists Cid frozen or removed, and Play goes on.
     * Returns the host's campaign once both play.
     */
    private Campaign resumedWithoutCid(boolean freeze) throws Exception {
        Campaign c = new Campaign(0x1234L, "Ann's campaign", 99, "normal", List.of(new Campaign.Player("Ann".hashCode(), "Ann", 0),
                new Campaign.Player("Bob".hashCode(), "Bob", 1), new Campaign.Player("Cid".hashCode(), "Cid", 2)));
        HostedLobby h = new HostedLobby(LobbySettings.resuming(new LobbySettings.Resume(c, 3)), "Ann", "Ann".hashCode(), BUILDS, 0);
        lobby = h;
        lobbies.add(h);
        JoinedLobby jb = join(h, "Bob");
        untilLobbies("Bob joined", () -> h.players().size() == 2 && jb.players().size() == 2);
        h.start(freeze);
        untilLobbies("Bob started", () -> jb.state() == LobbyState.STARTED);
        host = h.handOver(hostWorld, hostWorld);
        bob = jb.handOver(bobWorld, bobWorld);
        setups.addAll(List.of(host, bob));
        assertEquals(freeze, host.freezesMissing(), "the host's load");
        assertEquals(freeze, bob.freezesMissing(), "Bob's load, from the host's Start");
        until("the slots on Bob's PC", () -> bob.factions().initialized());
        host.worldLoaded(42);
        bob.worldLoaded(42);
        host.startSpot();
        bob.startSpot();
        until("started on both", () -> host.factions().started() && bob.factions().started());
        host.play(new EngineLinkTest.FakePort());
        bob.play(new EngineLinkTest.FakePort());
        return host.campaign();
    }

    /** A resume started with Freeze them: Cid is frozen in the campaign, and his hello in play is a return from a freeze. */
    @Test
    void aResumeStartedWithFreezeThemKeepsTheMissingPlayerFrozen() throws Exception {
        Campaign c = resumedWithoutCid(true);
        assertTrue(c.inSlot(2).frozen(), "the next save keeps Cid frozen");
        assertFalse(c.inSlot(2).removed());
        JoinedLobby jc = join(lobby, "Cid");
        playUntil("Cid's ask at the host", () -> {
            jc.update();
            return "Cid".equals(host.joinAsk()) && jc.running();
        });
        assertTrue(host.joinReturning(), "Cid comes back from his freeze");
        assertTrue(jc.returning());
    }

    /** A resume started with Remove them: as before, Cid is removed, and his hello in play is a new player's. */
    @Test
    void aResumeStartedWithRemoveThemRemovesTheMissingPlayer() throws Exception {
        Campaign c = resumedWithoutCid(false);
        assertTrue(c.inSlot(2).refused(), "Cid is removed");
        JoinedLobby jc = join(lobby, "Cid");
        playUntil("Cid's ask at the host", () -> {
            jc.update();
            return "Cid".equals(host.joinAsk()) && jc.running();
        });
        assertFalse(host.joinReturning(), "Cid joins as a new player");
    }

    /** Spec §11 Elimination: an eliminated player who left says hello to the running game, and is told why not. */
    @Test
    void anEliminatedPlayersHelloInPlayIsRefused() throws Exception {
        playing(new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort(), new EngineLinkTest.FakePort());
        host.eliminated(2);
        cid.leave();
        playUntil("Cid off the host's roster", () -> names(host.players()).equals(List.of("Ann", "Bob")));
        setups.remove(cid);
        JoinedLobby jc = join(lobby, "Cid");
        playUntil("Cid refused", () -> {
            jc.update();
            return jc.closedReason() != null;
        });
        assertEquals(Refusal.ELIMINATED.text, jc.closedReason());
        assertNull(host.joinAsk(), "nobody to ask about");
    }

    private static int idOf(SetupSession s, String name) {
        for (LobbyPlayer p : s.players())
            if (p.name().equals(name))
                return p.id();
        throw new AssertionError("no player " + name);
    }

    private static List<String> names(List<LobbyPlayer> players) {
        List<String> out = new ArrayList<>();
        for (LobbyPlayer p : players)
            out.add(p.name());
        return out;
    }

    @Test
    void aWorldThatDiffersNeverStarts() throws Exception {
        initialize();
        world(bob);
        world(cid);
        host.worldLoaded(77);
        bob.worldLoaded(77);
        cid.worldLoaded(78);
        host.startSpot();
        bob.startSpot();
        cid.startSpot();
        until("every start spot on the host", () -> host.factions().progress(1) == Progress.READY && host.factions().progress(2) == Progress.MISMATCH);
        until("Bob sees Cid's mismatch", () -> bob.factions().progress(2) == Progress.MISMATCH);
        assertFalse(host.factions().started());
        assertFalse(bob.factions().started());
    }

    @Test
    void aPlayerLeavingAfterTheBuildEndsTheSetup() throws Exception {
        initialize();
        world(bob);
        cid.leave();
        until("the setup closed everywhere", () -> host.closed() && bob.closed());
        assertEquals("Cid left after the world was built; the game can't start without them.", host.closedReason());
    }

    /** The next vote message {@code s} hears, waiting for it while every PC runs its frame. */
    private Message.RestartVote nextVote(SetupSession s) throws InterruptedException {
        Message.RestartVote[] v = new Message.RestartVote[1];
        until("a vote message", () -> (v[0] = s.restartVotes().take()) != null);
        return v[0];
    }

    /**
     * Spec §5: the host's vote for a new world, passed by a majority, takes every PC back to the map step in the host's
     * order: no factions step, the map open again, the host's new build on every PC; each PC keeps its picks without a
     * location. A joining player can't call it.
     */
    @Test
    void aPassedVoteForANewWorldTakesEveryPcBackToTheMapStepWithItsPicks() throws Exception {
        confirmMap();
        host.pick(pick("Ann", 10, 10));
        bob.pick(pick("Bob", 20, 10));
        until("Bob's pick on his PC", () -> bob.factions().ownPick() != null);
        int buildBefore = host.step().buildId();

        bob.callRestart(Message.RestartCall.NEW_WORLD);
        assertEquals(Message.RestartVote.REFUSED, nextVote(bob).state(), "only the host proposes a new world");
        assertNull(host.restartVotes().open());

        host.callRestart(Message.RestartCall.NEW_WORLD);
        Message.RestartVote open = nextVote(cid);
        assertEquals(Message.RestartVote.OPEN, open.state());
        assertEquals(Message.RestartCall.NEW_WORLD, open.battle());
        assertEquals(Message.RestartVote.OPEN, nextVote(bob).state());
        assertEquals(Message.RestartVote.OPEN, nextVote(host).state());
        bob.answerRestart(open.vote(), true);
        for (SetupSession s : List.of(host, bob, cid))
            assertEquals(Message.RestartVote.PASSED, nextVote(s).state());

        until("the map step again everywhere, with the host's new build", () -> host.factions() == null && bob.factions() == null
                && cid.factions() == null && !bob.step().confirmed() && !cid.step().confirmed()
                && bob.step().buildId() == host.step().buildId() && cid.step().buildId() == host.step().buildId()
                && host.step().buildId() > buildBefore && host.step().canGenerate());
        assertEquals("Ann", host.keptPick().name());
        assertFalse(host.keptPick().hasLocation());
        assertEquals("Bob", bob.keptPick().name());
        assertFalse(bob.keptPick().hasLocation());
        assertNull(cid.keptPick(), "Cid had picked nothing");

        host.generate(A);
        until("matching results again", host.step()::canConfirm);
        host.confirm();
        until("factions everywhere again", () -> bob.factions() != null && cid.factions() != null);
    }

    /**
     * Spec §5: a pick a joining PC sent before it heard the vote for a new world pass reaches the host after the factions
     * step is gone; the host drops the pick, not the player.
     */
    @Test
    void aPickSentAsTheVoteForANewWorldPassesKeepsThePlayer() throws Exception {
        confirmMap();
        host.callRestart(Message.RestartCall.NEW_WORLD);
        Message.RestartVote open = nextVote(cid);
        bob.answerRestart(open.vote(), true);
        long deadline = System.currentTimeMillis() + 5_000;
        while (host.factions() != null && System.currentTimeMillis() < deadline) { // the host alone: Cid hears nothing yet
            host.update();
            Thread.sleep(5);
        }
        assertNull(host.factions(), "the vote passed on the host");
        assertNotNull(cid.factions(), "Cid hasn't heard it");
        cid.pick(pick("Cid", 30, 10));
        until("the map step again everywhere", () -> cid.factions() == null && !cid.step().confirmed()
                && cid.step().buildId() == host.step().buildId());
        for (int i = 0; i < 40; i++) { // time for Cid's late pick to reach the host
            for (SetupSession s : setups)
                s.update();
            Thread.sleep(5);
        }
        assertFalse(cid.closed(), "Cid is still in the setup");
        assertEquals(3, host.players().size());
    }

    /** Spec §5: a new world needs more than half; Bob and Cid saying No keep the world and the picks as they are. */
    @Test
    void aFailedVoteForANewWorldChangesNothing() throws Exception {
        confirmMap();
        host.callRestart(Message.RestartCall.NEW_WORLD);
        Message.RestartVote open = nextVote(bob);
        bob.answerRestart(open.vote(), false);
        cid.answerRestart(open.vote(), false);
        nextVote(host); // the opening
        Message.RestartVote result = nextVote(host);
        assertEquals(Message.RestartVote.FAILED, result.state());
        assertEquals(1, result.yes());
        assertTrue(host.step().confirmed());
        assertTrue(bob.factions() != null && bob.step().confirmed());
        assertNull(host.keptPick());
    }

    @Test
    void picksBeforeTheConfirmAreRefused() throws Exception {
        startSetup();
        assertThrows(IllegalStateException.class, () -> host.pick(pick("Ann", 10, 10)));
        assertThrows(IllegalStateException.class, () -> bob.pick(pick("Bob", 10, 10)));
    }

    @Test
    void everyGenerationRunsInOrderOnEveryPc() throws Exception {
        startSetup();
        build(256);
        host.generate(A);
        host.generate(B); // a click while A waits for its window to show changes nothing (SOS-158)
        until("A generated on the host", () -> hostWorld.generated.size() == 1);
        host.generate(B); // before the joining PCs have A's results in
        until("results for the second", () -> hostWorld.generated.size() == 2 && host.step().canConfirm());
        assertEquals(List.of(A, B), hostWorld.generated);
        assertEquals(List.of(A, B), bobWorld.loaded);
        assertEquals(List.of(A, B), cidWorld.loaded);
        assertEquals(B, cid.step().options());
    }

    @Test
    void aPcWithAnotherHashBlocksConfirm() throws Exception {
        startSetup();
        cidWorld.offset = 1;
        build(256);
        host.generate(A);
        until("Cid's result", () -> host.step().state(2) == PlayerState.MISMATCH && host.step().state(1) == PlayerState.MATCH);
        assertFalse(host.step().canConfirm());
    }

    @Test
    void aJoiningPcSeesTheOtherPlayersProgress() throws Exception {
        startSetup();
        cidWorld.offset = 1;
        build(256);
        until("Bob sees Cid ready", () -> bob.step().state(2) == PlayerState.READY);
        host.generate(A);
        // Bob's own match and Cid's mismatch reach Bob in separate messages: wait for all three
        until("Bob sees Cid's mismatch, his own match and the host's map", () -> bob.step().state(2) == PlayerState.MISMATCH
                && bob.step().state(1) == PlayerState.MATCH && bob.step().state(0) == PlayerState.GENERATED);
        until("Cid sees its own mismatch", () -> cid.step().state(2) == PlayerState.MISMATCH && cid.step().state(1) == PlayerState.MATCH);

        cid.leave();
        until("Cid gone from Bob's rows", () -> bob.players().size() == 2 && bob.step().state(2) == null);
    }

    @Test
    void aPcThatCantLoadTheTerrainIsAnError() throws Exception {
        startSetup();
        bobWorld.refuse = true;
        build(256);
        host.generate(A);
        until("Bob's result", () -> host.step().state(1) == PlayerState.ERROR);
        assertEquals(MapStatus.BAD_TERRAIN, bob.step().status());
        assertFalse(host.step().canConfirm());
    }

    @Test
    void aGenerateAtANewSizeRebuildsEveryPcThenGenerates() throws Exception {
        startSetup();
        build(256);
        host.generate(A);
        until("matching results", host.step()::canConfirm);

        MapOptions big = new MapOptions(512, MapOptions.RANDOM, 30, 99);
        host.generate(big);
        assertEquals(big, host.choices(), "the host's choices outlive its rebuild");
        until("matching results at 512", () -> host.step().size() == 512 && host.step().canConfirm());
        assertEquals(2, bob.step().buildId());
        assertEquals(512, cid.step().size());
        assertEquals(List.of(A, big), hostWorld.generated);
        assertEquals(List.of(A, big), bobWorld.loaded);
        assertEquals(List.of(A, big), cidWorld.loaded);
        assertEquals(big, bob.choices());
        assertThrows(IllegalArgumentException.class, () -> host.generate(new MapOptions(512, "Continent", 50, 1)),
                "a preset at a size other than 256 is refused before any rebuild");
    }

    @Test
    void aSizeChangeRebuildsEveryPc() throws Exception {
        startSetup();
        build(256);
        host.generate(A);
        until("matching results", host.step()::canConfirm);

        build(512);
        assertEquals(2, bob.step().buildId());
        assertEquals(512, cid.step().size());
        assertFalse(host.step().canConfirm());
        MapOptions big = new MapOptions(512, MapOptions.RANDOM, 50, 11);
        host.generate(big);
        until("matching results at 512", host.step()::canConfirm);
        assertEquals(List.of(A, big), bobWorld.loaded);
    }

    @Test
    void aCursorReachesEveryOtherPcAndGoesWhenItsPlayerLeaves() throws Exception {
        confirmMap();
        bob.cursor(Cursors.WORLD, 120, 340);
        until("Bob's cursor on the host and on Cid's PC", () -> at(host, 1, 120, 340) && at(cid, 1, 120, 340));
        assertEquals(0, bob.cursors().count(), "a PC doesn't see its own");
        host.cursor(Cursors.WORLD, 5, 6);
        until("Ann's cursor on Bob's PC", () -> at(bob, 0, 5, 6));
        bob.cursor(Cursors.OFF, 0, 0);
        until("Bob's cursor off the map on Cid's PC", () -> cid.cursors().count() == 1);
        cid.cursor(Cursors.WORLD, 1, 1);
        until("Cid's cursor on the host", () -> at(host, 2, 1, 1));
        cid.leave();
        until("Cid's cursor gone with Cid", () -> host.cursors().count() == 0 && bob.players().size() == 2 && !at(bob, 2, 1, 1));
    }

    @Test
    void aMessageReachesEveryPcOnceInTheHostsOrderWithTheRealSender() throws Exception {
        confirmMap();
        cid.say("first");
        until("Cid's line on the host", () -> host.chat().size() == 1);
        host.say("second");
        bob.say("third");
        until("three lines on every PC", () -> host.chat().size() == 3 && bob.chat().size() == 3 && cid.chat().size() == 3);
        for (SetupSession s : List.of(host, bob, cid)) {
            assertEquals(List.of("first", "second"), List.of(s.chat().line(0).text(), s.chat().line(1).text()));
            assertEquals(2, s.chat().line(0).playerId());
            assertEquals(0, s.chat().line(1).playerId());
        }
    }

    @Test
    void aPauseReachesEveryPcOnceWithItsPlayerAndAnyPlayerCanEndIt() throws Exception {
        confirmMap();
        cid.pause(true);
        until("Cid's pause on every PC", () -> host.pauses().pausedBy() == 2 && bob.pauses().pausedBy() == 2
                && cid.pauses().pausedBy() == 2);
        bob.pause(false);
        until("Bob's unpause on every PC", () -> host.pauses().pausedBy() == Pauses.NOBODY
                && bob.pauses().pausedBy() == Pauses.NOBODY && cid.pauses().pausedBy() == Pauses.NOBODY);
        for (SetupSession s : List.of(host, bob, cid)) {
            assertEquals(new Message.Pause(2, true), s.pauses().take());
            assertEquals(new Message.Pause(1, false), s.pauses().take());
            assertNull(s.pauses().take());
        }
    }

    /** Whether {@code s} shows player {@code id}'s cursor at {@code x, y}. */
    private static boolean at(SetupSession s, int id, int x, int y) {
        Cursors c = s.cursors();
        for (int i = 0; i < c.count(); i++)
            if (c.playerId(i) == id)
                return c.x(i) == x && c.y(i) == y;
        return false;
    }

    @Test
    void aPlayerLeavingUnblocksConfirmAndLeavesEveryRoster() throws Exception {
        startSetup();
        cidWorld.offset = 1;
        build(256);
        host.generate(A);
        until("Cid's mismatch", () -> host.step().state(2) == PlayerState.MISMATCH);

        cid.leave();
        until("Cid gone", () -> host.players().size() == 2 && bob.players().size() == 2);
        assertTrue(host.step().canConfirm());
    }

    @Test
    void aLatePcIsRefused() throws Exception {
        startSetup();
        JoinedLobby late = join(lobby, "Late");
        until("Late refused", () -> {
            late.update();
            return late.state() == LobbyState.CLOSED;
        });
        assertEquals(Refusal.STARTED.text, late.closedReason());
        assertEquals(3, host.players().size());
    }

    @Test
    void theHostLeavingClosesTheSetupEverywhere() throws Exception {
        startSetup();
        build(256);
        host.leave();
        until("closed everywhere", () -> bob.closed() && cid.closed());
        assertEquals("The host closed the game.", bob.closedReason());
    }
}
