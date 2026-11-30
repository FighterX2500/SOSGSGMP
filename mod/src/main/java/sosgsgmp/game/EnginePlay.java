package sosgsgmp.game;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

import game.GAME;
import game.faction.FACTIONS;
import snake2d.LOG;
import sosdet.Assault;
import sosdet.DesyncHold;
import sosdet.Engine;
import sosdet.BattleOutcome;
import sosdet.LocalBattle;
import sosdet.OwnBattle;
import sosdet.Stats;
import sosdet.View;
import sosdet.hash.Desync;
import sosdet.report.ReportMismatch;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.net.StreamKind;
import sosgsgmp.session.BattleSaves;
import sosgsgmp.session.EnginePort;
import sosgsgmp.session.WorldResync;

/**
 * SOSGSGMP: the running game's engine calls (game-over-network.md): the start at {@code Go}, the four streams the
 * session carries, and what the panel shows. Game thread only, outside the step.
 */
public final class EnginePlay implements EnginePort {

    /** The host runs at most this many steps past the slowest PC (about 17 s at 1x; SOS-86, was 60). */
    private static final long PACE_LEAD = 1000;
    /** The speed every PC starts at: the engine's agreed speed at step 0, 1x by default. */
    private static final double AGREED_START = 1;
    private static final byte[] NONE = new byte[0];
    /** A co-op resync outside a battle opens no view of its own: the save's view comes with the load. */
    private static final Runnable NO_VIEW = () -> { };

    /**
     * Who holds the engine at a step: a campaign save (SOS-64), a player gone (SOS-65), or in co-op a player who joins
     * the running game, until every PC loads the host's game at that step (spec §5 Co-op).
     */
    public enum Hold {
        SAVE, GONE, JOIN
    }

    /** Each hold's step: the engine runs to the earliest, and freely once there is none. */
    private final Map<Hold, Long> holds = new EnumMap<>(Hold.class);
    /** Host: the last view begun, from the step it was logged to a step past where it applies; -1 before the first. */
    private long viewBegunAt = -1;
    private long viewBegunUntil = -1;

    /** Battle saves from the BATTLE stream and this PC's own, until its engine loads them (plan 0006). */
    private final BattleSaves battles = new BattleSaves();
    /** The size of the last battle save this PC sent or loaded, for the playtest log. */
    private int battleBytes;
    /** A battle resync's file, until its load has read it. */
    private Path battleResyncFile;
    /** Whole-game loads in the session, for the shared pause to settle after each (SOS-229). */
    private int loads;
    /**
     * Co-op (spec §5 Co-op): every PC runs the same city, so there is no own-city mode, no city reports and no hold
     * before a battle, and a resync reloads the whole game.
     */
    private final boolean coop;
    /** A co-op resync's file, until its load has read it. */
    private Path coopResyncFile;
    /** The game started on this PC ({@link #start}): before it, a load keeps the engine at step 0. */
    private boolean started;

    /** The engine calls of a game in own-city mode, or in co-op ({@code coop}). */
    public EnginePlay(boolean coop) {
        this.coop = coop;
    }

    /**
     * Every PC at {@code Go}: the game unpauses at the agreed speed (spec §5.5, the automatic unpause), the game speed
     * follows the agreed one from then on, the host paces by the slowest of {@code peerPcs}, and the session runs. A
     * PC's own game speed sets its pace, so a PC still paused here would never step, and the host's later speed would
     * never reach it: it arrives through the log at a step ahead (two-PC test T5). A peer can't run ahead of the host's
     * AI log.
     */
    public void start(boolean host, int[] peerPcs) {
        GAME.SPEED.speedSet(AGREED_START);
        Engine.followAgreedSpeed();
        pace(host, peerPcs);
        if (!coop)
            Engine.battleHold(true); // the campaign is saved before every battle (spec §11, SOS-67)
        started = true;
        Engine.runFreely();
    }

    /** Host: paces by the slowest of {@code peerPcs}, again whenever they change (a co-op player left, spec §5 Co-op). */
    public void pace(boolean host, int[] peerPcs) {
        if (host) // with nobody left, pacing goes off (lead 0): the last PC's step would cap the host for good
            Engine.pace(peerPcs, peerPcs.length > 0 ? PACE_LEAD : 0);
    }

    @Override
    public byte[] out(StreamKind kind) {
        return switch (kind) {
            case AI_LOG -> Engine.aiLogOut();
            case ORDERS -> Engine.ordersOut();
            case REPORTS -> coop ? NONE : Engine.reportsOut(); // co-op: every PC takes the same reports itself
            case HASHES -> Engine.hashOut();
            case BATTLE -> battleOut();
        };
    }

    /** On the battle PC, once per battle: the battle it generated, which this PC loads too. */
    private byte[] battleOut() {
        byte[] save = Engine.battleOut();
        if (save == null)
            return NONE;
        long step = Engine.battle().step;
        battles.own(step, save);
        battleBytes = save.length;
        return BattleSaves.frame(step, save);
    }

    /**
     * Every frame, outside the step: while a battle waits for its save, the save loads as soon as it is here (every PC
     * holds at the Engage step until then).
     */
    public void battleFrame() {
        OwnBattle b = Engine.battle();
        if (b == null || !b.awaiting())
            return;
        byte[] save = battles.take(b.step);
        if (save == null)
            return;
        battleBytes = save.length;
        Engine.battleIn(save);
    }

    /** True while any player fights a battle against NPCs on their own PC (spec §8, SOS-93). */
    public boolean localBattle() {
        return Engine.localBattleRunning();
    }

    /** True while the player in {@code slot} fights a battle against NPCs. */
    public boolean localBattle(int slot) {
        return Engine.localBattle(slot) != null;
    }

    /** True on this PC while its player fights in a battle against NPCs, theirs or as an ally (SOS-165). */
    public boolean localCommander() {
        return sosdet.Hooks.localCommander();
    }

    /** The battle against NPCs of the player in {@code slot}, the same on every PC, or null (SOS-158 reads its freeze). */
    public LocalBattle localBattleOf(int slot) {
        return Engine.localBattle(slot);
    }

    /**
     * True while this PC's game is a battle against NPCs, whose pause is that battle's own (spec §8): the player in
     * {@code slot}, this PC's, fights one, or this PC watches one or joined it as an ally (SOS-93, SOS-109, SOS-119).
     */
    public boolean localBattleHere(int slot) {
        View v = Engine.viewing();
        return Engine.localBattle(slot) != null || v != null && v.battle();
    }

    /** How many whole-game loads this PC has had in the session ({@link #resumeAfterLoad}): each sets the game speed. */
    public int loads() {
        return loads;
    }

    /** True during any battle: one on every PC, or one on its player's PC alone. */
    public boolean anyBattle() {
        return Engine.battle() != null || localBattle();
    }

    /** The battle on the battle map, or null (SOSDET plan 0006). */
    public OwnBattle battle() {
        return Engine.battle();
    }

    /** This PC's player was eliminated and watches (SOS-111). */
    public boolean spectating() {
        return Engine.spectating();
    }

    /** Whether the player in {@code slot} watches as a spectator. */
    public boolean spectator(int slot) {
        return Engine.spectator(slot);
    }

    /** Host: the PC of the spectator in {@code slot} left. */
    public void spectatorLeft(int slot) {
        Engine.spectatorLeft(slot);
    }

    /** The one player still playing once others left or fell, or -1. */
    public int lastHuman() {
        return Engine.lastHuman();
    }

    /** The assault on a human's capital running, or null (SOS-92 B). */
    public Assault assault() {
        return Engine.assault();
    }

    /** A taken throne whose attacker hasn't chosen what to take yet, or null (SOS-92 D). */
    public Assault assaultTaken() {
        return Engine.assaultTaken();
    }

    /** Once, as the world applies the attacker's terms: that assault, with what was taken; else null (SOS-92 D). */
    public Assault assaultTermsTake() {
        return Engine.assaultTermsTake();
    }

    /** Once, as the world takes an assault's outcome: that assault; else null (SOS-92 C). */
    public Assault assaultOutcomeTake() {
        return Engine.assaultOutcomeTake();
    }

    /**
     * The next NPC invasion of a player's capital, as {step, slot, invading faction or -1}, or null (SOS-92 F): the
     * same on every PC, each handed out once.
     */
    public long[] invasionNoticeTake() {
        return Engine.invasionNoticeTake();
    }

    /** The next event of the step, the same on every PC in the same order, or null (SOS-110). Each is handed out once. */
    public sosdet.Notice noticeTake() {
        return Engine.noticeTake();
    }

    /** The realm name of the faction at {@code index}; "Rebels" for -1 and "Raiders" for a raider (SOS-143). */
    public String factionName(int index) {
        if (index == Engine.RAIDERS)
            return "Raiders";
        return index < 0 ? "Rebels" : FACTIONS.getByIndex(index).name.toString();
    }

    /** True while the capital of the player in {@code slot} is invaded, as the world reads it (SOS-143). */
    public boolean invading(int slot) {
        return Engine.reportedInvading(slot);
    }

    /** Once, as a battle between two players ends: who won and lost, and each side's losses; else null (SOS-83). */
    public BattleOutcome battleOutcomeTake() {
        return Engine.battleOutcomeTake();
    }

    /** The size of the last battle save this PC sent or loaded; 0 before the first. */
    public int battleBytes() {
        return battleBytes;
    }

    /**
     * Every load of a whole game in the session (a battle's start and end) builds a new game without what the mod put
     * in the old one: {@code again} puts it in again.
     */
    public void afterEachLoad(Runnable again) {
        Engine.afterEachLoad(again);
    }

    @Override
    public void in(StreamKind kind, int pc, byte[] bytes) {
        switch (kind) {
            case AI_LOG -> Engine.aiLogIn(bytes);
            case ORDERS -> Engine.ordersIn(pc, bytes);
            case REPORTS -> Engine.reportsIn(pc, bytes);
            case HASHES -> Engine.hashIn(pc, bytes);
            case BATTLE -> battles.in(pc, bytes);
        }
    }

    @Override
    public long step() {
        return Engine.step();
    }

    /** Host: a step no PC can have passed when word of it arrives, at any speed. */
    @Override
    public long stepPastPeers() {
        return Engine.stepPastPeers();
    }

    /** Holds every step past {@code step} for {@code who}, until {@link #release}; another hold may stop it sooner. */
    public void hold(Hold who, long step) {
        holds.put(who, step);
        applyHolds();
    }

    /** Whether {@code who} holds the engine. */
    public boolean holds(Hold who) {
        return holds.containsKey(who);
    }

    /** {@code who}'s hold ends; the steps run on unless another holds them. */
    public void release(Hold who) {
        holds.remove(who);
        applyHolds();
    }

    private void applyHolds() {
        long until = Long.MAX_VALUE;
        for (long step : holds.values())
            until = Math.min(until, step);
        if (until == Long.MAX_VALUE)
            Engine.runFreely();
        else // a hold this PC has passed stops it where it is: a hold changes nothing but when steps run (SOS-180)
            Engine.runUntil(Math.max(until, Engine.step()));
    }

    /**
     * Host, between steps: removes the human in {@code slot}, whose player left (spec §11 Removing a player). The engine
     * logs it for a step ahead, so every PC removes it at that step. Check {@link #removeRefusal} first.
     */
    public void removeHuman(int slot) {
        Engine.removeHuman(slot);
    }

    /** Why {@link #removeHuman} would refuse {@code slot} now, as a sentence for the player; null when it wouldn't. */
    public String removeRefusal(int slot) {
        return Engine.removeRefusal(slot, false);
    }

    /** Whether the human in {@code slot} is removed: it owns nothing now, and nothing runs for it. */
    public boolean retired(int slot) {
        return Engine.retired(slot);
    }

    /**
     * Host, between steps: freezes the human in {@code slot}, whose player left and may come back (spec §11 Freezing a
     * player, SOS-194). As {@link #removeHuman}, every PC freezes it at a step ahead; it keeps its capital. Check
     * {@link #freezeRefusal} first.
     */
    public void freezeHuman(int slot) {
        Engine.freezeHuman(slot);
    }

    /** Host: why {@link #freezeHuman} would refuse {@code slot} now, as a sentence for the player; null when it wouldn't. */
    public String freezeRefusal(int slot) {
        return Engine.freezeRefusal(slot);
    }

    /** Whether the human in {@code slot} is frozen: its player left, and its city waits for them. */
    public boolean frozen(int slot) {
        return Engine.frozen(slot);
    }

    /** Whether the engine's session runs: it ends at Save and exit. */
    public boolean active() {
        return Engine.active();
    }

    /**
     * After a whole-game load outside a battle (a city view's, SOS-82): the load leaves the game paused, and this PC's
     * game speed sets its pace, so it unpauses at the agreed speed, as at {@link #start}. A battle's load unpauses at 1×,
     * as vanilla's battle opens: nothing moves until Start, but only a step can apply Start. A resync in a battle keeps
     * its speed.
     */
    public void resumeAfterLoad() {
        loads++;
        if (battleResyncFile != null) {
            delete(battleResyncFile);
            battleResyncFile = null;
            applyHolds(); // the load held the engine at its step
        }
        if (coopResyncFile != null) {
            delete(coopResyncFile);
            coopResyncFile = null;
            if (started)
                applyHolds(); // the load held the engine at its step; before the start it stays at step 0
        }
        if (Engine.battle() == null)
            GAME.SPEED.speedSet(agreedSpeed());
        else if (GAME.SPEED.speed() == 0)
            GAME.SPEED.speedSet(1);
    }

    /**
     * Each frame, on a PC that isn't the host: the world speed this PC's player pressed since the last call, which only
     * the host can set, or 0 (spec §4). The engine has put the buttons back on the agreed speed. No allocation.
     */
    public double takeSpeedAsked() {
        return Engine.takeSpeedAsked();
    }

    /**
     * The battle this PC's player sees, which a vote can restart (spec §8, SOS-231): SOSDET's {@code BattleKey} as a long,
     * or {@code BattleKey.NONE}. No allocation.
     */
    public long battleHere() {
        return Engine.battleHere();
    }

    /** True once after this PC's player pressed the battle's own Restart: in a session that calls a vote (SOS-231). */
    public boolean takeRestartAsked() {
        return Engine.takeRestartAsked();
    }

    /**
     * Asks this PC's player "Ask the players to restart the battle? Majority decides" with Ok and Cancel, as the battle's
     * own Restart does; Ok runs {@code yes} (owner, 2026-11-19).
     */
    public void askRestart(Runnable yes) {
        sosdet.Hooks.restartPrompt(yes::run);
    }

    /** Why the battle {@code key} can't restart now, as the engine sees it on this PC; null when it can (SOS-231). */
    public String restartRefusal(long key) {
        return Engine.restartRefusal(key);
    }

    /** Host: the players voted to restart the battle {@code key}; every PC that runs it restarts it at one step (SOS-231). */
    public void restartBattle(long key) {
        Engine.restartBattle(key);
    }

    /** The speed every PC runs at now. Builds the engine's stats: for the panel's refresh, not every frame. */
    public double agreedSpeed() {
        return Engine.stats().agreedSpeed;
    }

    /** The engine's counters now. Builds them: for a status every few seconds, not every frame. */
    public Stats stats() {
        return Engine.stats();
    }

    /** The last step PC {@code pc}'s hashes reached, -1 before its first. */
    @Override
    public long peerStep(int pc) {
        return Engine.peerStep(pc);
    }

    /** This PC's state hash at {@code step}: a multiple of the hash interval among the last 64 hashed. */
    public long hash(long step) {
        return Engine.hash(step);
    }

    /**
     * The step a battle's Engage applies at while every PC holds before it, or -1 (SOSDET SOS-70): this PC's last step
     * run is the one before it.
     */
    public long battleAhead() {
        return Engine.battleAhead();
    }

    /**
     * In a battle every PC runs, the step its victory or defeat panel's Close applies at, where every PC loads its world
     * back; -1 until the Close is in this PC's log (SOSDET SOS-169).
     */
    public long battleEndAhead() {
        return Engine.battleEndAhead();
    }

    /** Every PC, held before an Engage: the battle begins. */
    public void battleGo() {
        Engine.battleGo();
    }

    /**
     * Host, between steps, asked every frame: when a carved city-state's human is gone (removed, or eliminated and the
     * city given to a neutral NPC) and nothing holds the world, every PC holds at a step ahead, so the host can take it
     * off the map there (SOS-188, spec §11 Removing a player). True when the hold was asked for now. Nothing to do in a
     * classic world, which has no carved city-state.
     */
    public boolean holdForUncarve() {
        return Engine.desyncHold() == null && Engine.uncarveDue() >= 0 && Engine.worldEditHold();
    }

    /** Host, at an edit hold's step, before the world resync: the gone human's city-state off the map; its region, or -1. */
    public int uncarveGone() {
        int region = Engine.uncarveDue();
        if (region >= 0)
            Engine.uncarve(region);
        return region;
    }

    /** The world desync every PC holds for (SOS-53), or null. */
    public DesyncHold desyncHold() {
        return Engine.desyncHold();
    }

    /** The first report from a PC whose game data isn't this one's, or null (SOS-159): the session can't go on. */
    public ReportMismatch reportMismatch() {
        return Engine.reportMismatch();
    }

    /**
     * Host, held at a desync's hold step, Resync chosen: the world's sections saved and the engine's world state at
     * this step, as every PC loads them ({@link #worldResyncLoad}). Between steps only.
     */
    public WorldResync worldResyncSave() {
        Path file = tempFile();
        try {
            // co-op: the whole game, the city every PC runs too (SOSDET resyncSave; worldResyncSave needs own cities)
            byte[] state = coop ? Engine.resyncSave(file) : Engine.battle() != null ? Engine.battleResyncSave(file) : Engine.worldResyncSave(file);
            return new WorldResync(Engine.step(), state, Files.readAllBytes(file));
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: reading the world resync save " + file, e);
        } finally {
            delete(file);
        }
    }

    /**
     * Every PC at the resync's step: loads the host's world, keeping this PC's city, and runs on (the load holds the
     * engine at the step; spec §11 World desyncs: play continues). Between steps only.
     */
    public void worldResyncLoad(WorldResync r) {
        Path file = tempFile();
        try {
            Files.write(file, r.save());
            if (coop) {
                coopResyncFile = file; // the load reads it later, with the next frames: the file goes after it
                // a join's hold ends with this load: the engine holds at the step until the load is done, and
                // resumeAfterLoad lets it on; letting it go here would run it past the step before the load
                holds.remove(Hold.JOIN);
                Engine.resyncLoad(file, r.state(), NO_VIEW); // a whole game's load
                return; // the load holds the engine at its step; resumeAfterLoad lets it on
            }
            if (Engine.battle() != null) {
                Engine.battleResyncLoad(file, r.state());
                battleResyncFile = file; // that load comes with the next frame: the file goes after it
            } else {
                Engine.worldResyncLoad(file, r.state());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: writing the world resync save " + file, e);
        } finally {
            if (battleResyncFile != file && coopResyncFile != file)
                delete(file);
        }
        applyHolds(); // the load held the engine at its step: back to what the mod's holds say
    }

    private static Path tempFile() {
        try {
            return Files.createTempFile("sosgsgmp-resync", ".save");
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: no temporary file for a world resync", e);
        }
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // A leftover temporary file costs nothing; the resync itself went through.
            LOG.ln("SOSGSGMP: couldn't delete " + file + ": " + e);
        }
    }

    /** The engine's report of its first desync: the parts that differ and the AI's last orders; null if it found none. */
    public String desyncReport() {
        return Engine.desync() == null ? null : Engine.desyncReport();
    }

    /**
     * Co-op: the part of the shared city where this PC's engine first saw another PC's city differ (SOSDET's city
     * section: a tile layer, the rooms, a room type, the stats, the player, a block of people); null when this PC found
     * no desync or the city was the same.
     */
    public String desyncCityPart() {
        return Engine.desync() == null ? null : Engine.desyncCityPart();
    }

    /** Host: the seconds the slowest PC held it in so far, and the longest hold (SOS-42). */
    public double heldSeconds() {
        return Engine.heldSeconds();
    }

    public double longestHoldSeconds() {
        return Engine.longestHoldSeconds();
    }

    /** The steps a second this PC could run, or -1 before the first measure (SOS-94). */
    public int capacity() {
        return Engine.capacity();
    }

    /** Another PC's capacity from its last hash, or -1 before the first (SOS-94). */
    public int capacity(int pc) {
        return Engine.capacity(pc);
    }

    /** True while a battle's prompt asks this PC's player to join or stay out (SOS-118). */
    public boolean allyAsked() {
        return sosdet.Hooks.worldPromptAsksAlly();
    }

    /** The player whose battle asks this PC's player to join (SOS-161). */
    public int allyFighter() {
        return sosdet.Hooks.worldPromptHuman();
    }

    /** This PC's player's answer: every PC applies it at its step. */
    public void allyAnswer(boolean join) {
        sosdet.game.cmd.WorldBattles.allyAnswer(join);
    }

    /** The top bar's speed line while a PC or the link holds the speed down, or null. */
    public String speedNotice() {
        return Engine.speedNotice();
    }

    // ---------------------------------------------------------------- city views (spec §10, SOS-82)

    /** Host: why a view of {@code owner}'s city by the player in {@code viewer} would be cancelled now; null if it can begin. */
    public String viewRefusal(int viewer, int owner) {
        return Engine.viewRefusal(viewer, owner);
    }

    /** Host, between steps: the view begins on every PC at a step ahead (the owner allowed it). */
    public void viewBegin(int viewer, int owner) {
        Engine.viewBegin(viewer, owner);
        viewBegunAt = Engine.step();
        viewBegunUntil = Engine.stepPastPeers();
    }

    /** Whether a view is on: it hasn't ended, and wasn't cancelled. */
    public static boolean viewLive(View v) {
        return v != null && v.state() != View.ENDED && v.state() != View.CANCELLED;
    }

    /**
     * Host: whether a player is viewing a city, or will be: a view just begun isn't in the engine until its log entry
     * applies. A spectator's view doesn't count: a resume goes on without them (spec §11), and they may watch for hours.
     */
    public boolean viewOpen() {
        long step = Engine.step();
        if (step >= viewBegunAt && step <= viewBegunUntil)
            return true; // a battle's load restarts the steps, so an old begin can lie ahead of them
        for (int slot = 0; slot < LobbySettings.MAX_SLOTS; slot++)
            if (viewLive(Engine.view(slot)) && !spectator(slot))
                return true;
        return false;
    }

    /** Host, between steps: the view of the player in {@code viewer} ends, for {@code why} ({@code View.CLOSED} to {@code View.DESYNC}). */
    public void viewEnd(int viewer, int why) {
        Engine.viewEnd(viewer, why);
    }

    /** The view of the player in slot {@code viewer}, the same on every PC, or null. */
    public View view(int viewer) {
        return Engine.view(viewer);
    }

    /** The owner's PC, at a view's freeze step: its city for the viewer, once; this PC then reloads it. Else null. */
    public byte[] viewOut() {
        return Engine.viewOut();
    }

    /** The viewer's PC, at its view's freeze step: loads the owner's city. */
    public void viewIn(byte[] city) {
        Engine.viewIn(city);
    }

    /** The viewer's PC: whether its view holds for the owner's city saved as another player joined (SOS-151). */
    public boolean viewRejoinDue() {
        return Engine.viewRejoinDue();
    }

    /** The viewer's PC, at its view's rejoin step: loads the owner's city again, keeping its own. */
    public void viewRejoin(byte[] city) {
        Engine.viewRejoin(city);
    }

    /** Whether a view load runs on this PC. */
    public boolean viewLoading() {
        return Engine.viewLoading();
    }

    /** The owner's PC: its view hashes for the viewer in {@code viewer} since the last call. */
    public byte[] viewHashOut(int viewer) {
        return Engine.viewHashOut(viewer);
    }

    /** The battle's PC: its tape for the watcher in {@code viewer} since the last call (SOS-109). */
    public byte[] viewTapeOut(int viewer) {
        return Engine.viewTapeOut(viewer);
    }

    /** The watcher's PC: more of the battle's tape, whole pieces in order. */
    public void viewTapeIn(byte[] bytes) {
        Engine.viewTapeIn(bytes);
    }

    /** The viewer's PC: more of the owner's view hashes. */
    public void viewHashIn(byte[] bytes) {
        Engine.viewHashIn(bytes);
    }

    /** The viewer's PC: whether its copy of the city lost step with the owner's. */
    public boolean viewDesync() {
        return Engine.viewDesync() != null;
    }

    /** The viewer's PC, after {@link #viewDesync}: the first step that differs, its sections and divisions, for the log. */
    public String viewDesyncParts() {
        sosdet.hash.Desync d = Engine.viewDesync();
        return d == null ? "none" : d.toString();
    }

    /** The viewer's PC, after {@link #viewDesync}: the engine's whole report of it, divisions included; null with none. */
    public String viewDesyncReport() {
        return Engine.viewDesyncReport();
    }

    /** The divisions this PC hashed at {@code step}, one a line: a view's owner and viewer log them alike (SOS-222). */
    public String hashedDivisions(long step) {
        return Engine.hashedDivisions(step);
    }

    /** The steps between two state hashes, and between two view hashes. */
    public int hashInterval() {
        return Engine.hashInterval();
    }

    /** The viewer's PC: the limit it hit ({@code View.NOT_CAUGHT_UP}, {@code View.FELL_BEHIND}), or {@code View.OPEN}. */
    public int viewLimit() {
        return Engine.viewLimit();
    }

    /** The viewer's PC: seconds from its view load to catching up, or -1 before. */
    public double viewCaughtUpSeconds() {
        return Engine.viewCaughtUpSeconds();
    }

    /** Whether this PC runs another player's city now: it views it, so its own isn't loaded. */
    public boolean viewingHere() {
        return Engine.viewing() != null;
    }

    /** How long this PC's last view load took, in ms. */
    public double lastViewLoadMs() {
        return Engine.lastViewLoadMs();
    }

    /** How many steps this PC is behind the host's confirmed step: a viewer catching up. */
    public long behindHost() {
        return Engine.behindHost();
    }

    /** The AI log entries applied or skipped after {@code afterSeq}, into {@code out}; how many were lost (SOS-249). */
    public long applied(long afterSeq, java.util.List<sosdet.Applied> out) {
        return Engine.applied(afterSeq, out);
    }

    public long lastApplied() {
        return Engine.lastApplied();
    }

    public String commandName(int id) {
        return Engine.commandName(id);
    }

    /** The world armies' orders and creations after {@code afterSeq}, into {@code out}; how many were lost (SOS-249). */
    public long armyOrders(long afterSeq, java.util.List<sosdet.ArmyOrder> out) {
        return Engine.armyOrders(afterSeq, out);
    }

    public long lastArmyOrder() {
        return Engine.lastArmyOrder();
    }

    /** What may hold the next step now, for the playtest log's line about a long hold (SOS-247). */
    public String holdWhy() {
        return Engine.holdWhy();
    }

    /** The first step whose hashes differed between two PCs, or -1 while they all match. */
    public long desyncStep() {
        Desync d = Engine.desync();
        return d == null ? -1 : d.step;
    }

    /**
     * The engine's first desync in a few words, for the desync window: the sections that differ, and for the city
     * report its parts (such as "trade settings"); null with none.
     */
    public String desyncWhat() {
        Desync d = Engine.desync();
        if (d == null)
            return null;
        java.util.List<String> parts = d.reportParts();
        return String.join(", ", d.sections()) + (parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")");
    }

    /**
     * A desync of the city report, value by value: each value that differs with both PCs' values, once the other PC's
     * have come with its hashes (a round trip after the desync); null until then or with no such desync.
     */
    public String desyncDetail() {
        return Engine.desyncDetail();
    }
}
