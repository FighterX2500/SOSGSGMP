package menu;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

import game.GAME;
import game.VERSION;
import game.faction.FACTIONS;
import snake2d.LOG;
import sosdet.Assault;
import sosdet.DesyncHold;
import sosdet.OwnBattle;
import sosdet.Stats;
import sosgsgmp.game.DataFolders;
import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.WindowWatch;
import sosgsgmp.game.WorldWatch;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.GameFiles;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.log.IncidentCopies;
import sosgsgmp.log.PlayLog;
import sosgsgmp.log.Recorder;
import sosgsgmp.log.SessionCopy;
import sosgsgmp.log.SessionLog;
import sosgsgmp.log.SameLine;
import sosgsgmp.net.Protocol;
import sosgsgmp.session.Chat;
import sosgsgmp.session.EngineLink;
import sosgsgmp.session.Loading;
import sosgsgmp.session.Pauses;
import sosgsgmp.session.SetupSession;

/**
 * SOSGSGMP: the playtest log's game side (SOS-63). From the world's load to the session's end it writes, to
 * {@code %APPDATA%/songsofsyx/sosgsgmp/logs} (SOS-155): the session, the network's notes, the players, every 600 steps the step,
 * the state hash, the engine's counters and this player's treasury, the battles, the desyncs with the engine's report,
 * the resyncs, the deals, treaties, tariffs and realms between players ({@link MpDiplomacyLog}), and every
 * exception {@link MpPlay} and {@link MpWorldLoad} see. Each frame only compares a few values; it builds text only when it
 * writes. The log never stops the game: a failure of its own is logged, and the log stops.
 */
final class MpLog {

	/** A status line every this many steps, at the same steps on every PC: their hashes compare across the logs. */
	private static final long EVERY = 600;
	/** The diplomacy lines look again this often, in frames: about twice a second. */
	private static final int DIPLOMACY_FRAMES = 30;

	private final PlayLog log;
	private final SetupSession setup;
	private final EnginePlay engine;
	private int changes = -1;
	private String players = "";
	private boolean go, closed, ended, failureReported, inCampaign;
	private long statusAt;
	private long frames, statusFrames;
	/** The streams' compressed bytes at the last status line: the rate since (SOS-96). */
	private long statusWireOut, statusWireIn;
	private long statusNanos = System.nanoTime();
	private OwnBattle battle;
	private boolean localBattle;
	/** Each slot's battle against NPCs whose result step is logged already (SOS-162: a test checks it applied once, at one step). */
	private final sosdet.LocalBattle[] resultLogged = new sosdet.LocalBattle[sosgsgmp.lobby.LobbySettings.MAX_SLOTS];
	/** The assault last seen, and whether its invasion had started then (SOS-92 B). */
	private Assault assault;
	private boolean assaultStarted;
	private boolean battleAwaiting;
	private DesyncHold hold;
	private long desyncStep = -1;
	/** The engine's last speed line logged (SOS-94): each change of the agreed speed's reason is logged once. */
	private String speedNotice;
	private long resyncedStep = -1;
	private final MpDiplomacyLog diplomacy;
	private final MpTransferLog transfers;
	/** A frame or a hold this long is a freeze worth a line (SOS-158). */
	private static final long FREEZE_NANOS = 1_000_000_000L;
	private long lastFrameNanos;
	/** The step last seen to move, and since when: a step that stands still while the game runs is a hold. */
	private long heldStep = -1;
	private long heldSinceNanos;
	/** The hold at {@link #heldStep} has its line already (SOS-247). */
	private boolean holdSaid;
	/** The world's events, news and this city's day (SOS-247). */
	private final WorldWatch world;
	private final WorldWatch.Out worldLines = new WorldWatch.Out() {
		@Override
		public void same(long step, int day, boolean confirmed, String text) {
			char mark = confirmed ? SameLine.CONFIRMED : SameLine.CANDIDATE;
			line(step >= 0 ? SameLine.atStep(mark, step, "world: " + text) : SameLine.onDay(mark, day, "world: " + text));
		}

		@Override
		public void local(String text) {
			line(text);
		}
	};
	/** The engine's applied entries and army decisions (SOS-249). */
	private final MpEngineRings rings;
	/** The engine's draws outside the simulation at the last look: a draw there may be a desync's start (SOS-247). */
	private long foreignDraws;

	/** The session's files: the playtest log and the recorder (SOS-248). */
	private final SessionLog both;
	/** The recorder, or null when its file couldn't be made. */
	private final Recorder recorder;
	private boolean recorderFailureReported;
	/**
	 * Incident copies of the recorder made this session: a desync's, at most {@link #MAX_DESYNC_INCIDENTS}, and a long
	 * freeze's or an error's, at most {@link #MAX_OTHER_INCIDENTS}, so freezes never use up the desyncs' (session N7,
	 * 2026-11-29: five freeze copies left the later desyncs none); and those the reports take.
	 */
	private int desyncIncidents, otherIncidents;
	/** The last incident copied, by its reason and step: one long freeze is a frame and a hold, one copy. */
	private String lastIncident;
	private final ArrayDeque<Path> incidentCopies = new ArrayDeque<>();
	/** A copy is 4 MB ({@link Recorder#size()}): 30 a session at most, within the logs' disk budget ({@link IncidentCopies#KEEP_BYTES}). */
	private static final int MAX_DESYNC_INCIDENTS = 20, MAX_OTHER_INCIDENTS = 10;
	/** No incident copy is made while the logs' disk has less free than this. */
	private static final long MIN_FREE_BYTES = 2L * 1024 * 1024 * 1024;
	/** The whole-game loads at the last frame, and at the start of the hold now: a freeze over a load is no incident. */
	private int framedLoads = -1, heldLoads = -1;
	/** The hold now went with a save, a join, a desync hold or a loading window: no incident when it ends. */
	private boolean holdExpected;
	/** The game window's state (session N3): its changes are logged. */
	private final WindowWatch window = new WindowWatch();
	private volatile int windowState = -1;
	/** A line in the log when the process ends with this session open (session N3): a hard kill writes none. */
	private Thread exitLine;
	/** A freeze this long gets an incident copy of the recorder. */
	private static final long INCIDENT_FREEZE_NANOS = 5_000_000_000L;
	/** A frame this long gets an entry in the recorder. */
	private static final long SLOW_FRAME_NANOS = 50_000_000L;
	/** The speed and pause last recorded. */
	private float recordedSpeed = -1;
	private boolean recordedPause;
	private long recordedCompared = -1, recordedMissed = -1;

	private MpLog(SessionLog both, SetupSession setup, EnginePlay engine) {
		this.both = both;
		this.log = both.text();
		this.recorder = both.recorder();
		this.setup = setup;
		this.engine = engine;
		this.diplomacy = new MpDiplomacyLog(setup);
		this.transfers = new MpTransferLog(setup);
		LongSupplier step = () -> engine.active() ? engine.step() : -1; // inside the step too: no allocation
		this.world = new WorldWatch(step);
		if (recorder != null)
			recorder.stepFrom(step);
		this.rings = new MpEngineRings(engine, recorder);
	}

	/**
	 * The game's log for this PC's session, with the session's facts first: in the file the lobby opened (SOS-246), or
	 * a new one, with the system line, when the session carries none.
	 */
	static MpLog open(SetupSession setup, EnginePlay engine) {
		SessionLog file = setup.log();
		boolean fresh = file == null;
		if (fresh) {
			file = new SessionLog(PlayLog.open(DataFolders.layout().logs(), (setup.isHost() ? "host-" : "join-") + localName(setup),
					Clock.systemDefaultZone()), null);
			setup.keepLog(file);
		}
		MpLog l = new MpLog(file, setup, engine);
		if (fresh && l.log.failure() == null)
			LOG.ln("SOSGSGMP: playtest log " + l.log.file());
		l.reportFailure();
		if (fresh)
			l.line(system(setup.builds()));
		l.line("SOSGSGMP session, " + (setup.isHost() ? "host" : "joining PC") + ", player " + localName(setup) + " (id "
				+ setup.localPlayerId() + ")\nnetwork: " + setup.network() + "\nmod " + jar(MpLog.class) + ", engine "
				+ jar(OwnBattle.class) + ", protocol " + Protocol.VERSION);
		l.files(setup.builds().files());
		l.promiseCopy();
		l.watchExit();
		if (l.window.missing() != null)
			l.line("window: only its focus is watched: " + l.window.missing());
		return l;
	}

	private static final long MB = 1 << 20;

	/**
	 * The system line (SOS-246): the OS, Java, the heap's limit, the CPU's cores, the game's build and the mods enabled,
	 * in load order. Nothing that names the player or the PC.
	 */
	static String system(Builds builds) {
		List<String> mods = new ArrayList<>();
		for (GameFiles.Mod m : builds.files().mods())
			mods.add(m.name() + " " + m.version());
		return "system: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " (" + System.getProperty("os.arch")
				+ "), Java " + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + "), heap max "
				+ Runtime.getRuntime().maxMemory() / MB + " MB, " + Runtime.getRuntime().availableProcessors() + " cores, game "
				+ VERSION.VERSION_STRING + ", mods: " + (mods.isEmpty() ? "none" : String.join(", ", mods));
	}

	/** The game files every PC shares (SOS-159): their code, the mods in load order, and the unsupported ones. */
	private void files(GameFiles f) {
		List<String> mods = new ArrayList<>();
		for (GameFiles.Mod m : f.mods())
			mods.add(m.name() + " " + m.version());
		StringBuilder b = new StringBuilder("game files ").append(f.code()).append(", mods: ").append(String.join(", ", mods));
		List<String> unsupported = f.unsupported();
		if (!unsupported.isEmpty())
			b.append("\nunsupported mods: ").append(String.join(", ", unsupported));
		line(b.toString());
	}

	private static String localName(SetupSession setup) {
		for (LobbyPlayer p : setup.players())
			if (p.id() == setup.localPlayerId())
				return p.name();
		return "player" + setup.localPlayerId();
	}

	/** The jar a class came from, with its time: which build ran. */
	private static String jar(Class<?> c) {
		try {
			Path p = Paths.get(c.getProtectionDomain().getCodeSource().getLocation().toURI());
			return p.getFileName() + " of " + Files.getLastModifiedTime(p);
		} catch (URISyntaxException | IOException | RuntimeException e) {
			return "(jar unknown: " + e + ")";
		}
	}

	void line(String text) {
		log.line(text);
		if (recorder != null)
			recorder.text(text.startsWith("= ") || text.startsWith("~ ") ? Recorder.LINE_SAME : Recorder.LINE_LOCAL, -1, text);
		reportFailure();
	}

	/** An exception at a boundary: logged with its stack, for the caller to rethrow. */
	void error(String context, Throwable t) {
		log.error(context, t);
		if (recorder != null)
			recorder.text(Recorder.LINE_LOCAL, -1, "ERROR " + context + ": " + t);
		reportFailure();
		incident("error");
	}

	/**
	 * A desync, a long freeze or an error (SOS-248): the recorder as it is now is copied beside it, named after this
	 * log, the step and {@code why}, at most {@link #MAX_DESYNC_INCIDENTS} desyncs' and {@link #MAX_OTHER_INCIDENTS}
	 * others' a session, and none while the disk is nearly full; the log names the copy, and a joining PC's reports send
	 * it to the host.
	 */
	private void incident(String why) {
		if (recorder == null || recorder.failure() != null || recorder.closed())
			return;
		boolean desync = why.equals("desync");
		if (desync ? desyncIncidents >= MAX_DESYNC_INCIDENTS : otherIncidents >= MAX_OTHER_INCIDENTS)
			return;
		String incident = (engine.active() ? engine.step() : -1) + "-" + why;
		if (incident.equals(lastIncident))
			return; // the same incident, seen again: its copy is made
		lastIncident = incident;
		if (desync)
			desyncIncidents++;
		else
			otherIncidents++;
		Path to = log.file().resolveSibling(logName() + "-" + incident + ".rec");
		try {
			long free = Files.getFileStore(log.file().getParent()).getUsableSpace();
			if (free < MIN_FREE_BYTES) {
				line("recorder: no incident copy for " + why + ": the disk has " + (free >> 20) + " MB free");
				return;
			}
			recorder.copy(to);
			incidentCopies.add(to);
			line("recorder: incident copy " + to);
		} catch (IOException | RuntimeException e) {
			// a copy that can't be made: the log says why, and the game goes on
			line("recorder: no incident copy for " + why + ": " + e);
		}
	}

	/** The session's recorder, or null (SOS-248). */
	Recorder recorder() {
		return recorder;
	}

	/** The next incident copy for the host's reports, or null. */
	Path takeIncident() {
		return incidentCopies.poll();
	}

	private void reportFailure() {
		if (log.failure() != null && !failureReported) {
			failureReported = true;
			LOG.err("SOSGSGMP: the playtest log " + log.file() + " stopped: " + log.failure());
		}
		if (recorder != null && recorder.failure() != null && !recorderFailureReported) {
			recorderFailureReported = true;
			line("recorder: stopped for this session: " + recorder.failure());
		}
	}

	/**
	 * A line in the log, written by the JVM's shutdown hook when the process ends while this session is open: Exit,
	 * a closed window or {@code System.exit} write it; a crash of the JVM or a killed process don't, which tells them
	 * apart (session N3). The hook only appends one line to the log's file; it goes at the session's end.
	 */
	private void watchExit() {
		if (log.failure() != null)
			return;
		exitLine = new Thread(() -> {
			try {
				Files.writeString(log.file(), java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS"))
						+ " the game's process is ending (its shutdown hook), window " + (windowState < 0 ? "not looked at yet" : WindowWatch.describe(windowState)) + "\n",
						java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
			} catch (IOException e) {
				// the process is ending: nothing is left to tell
				System.err.println("SOSGSGMP: the playtest log's last line can't be written: " + e);
			}
		}, "SOSGSGMP log at exit");
		try {
			Runtime.getRuntime().addShutdownHook(exitLine);
		} catch (IllegalStateException e) {
			exitLine = null; // the process is ending already
		}
	}

	/** The session's end: the exit line is no longer due. */
	private void unwatchExit() {
		if (exitLine == null)
			return;
		try {
			Runtime.getRuntime().removeShutdownHook(exitLine);
		} catch (IllegalStateException e) {
			// the process is ending already: its hook writes the line
		}
		exitLine = null;
	}

	/** The game window's focus, minimising and close asked, as they change (session N3). */
	private void window() {
		int now = window.state();
		if (now == windowState)
			return;
		windowState = now;
		String text = "window: " + WindowWatch.describe(now) + (setup.playing() && engine.active() ? " at step " + engine.step() : "");
		line(text);
	}

	/** Once per frame from {@link MpPlay}, after the session's update. */
	void frame(MpDesync desync, MpExit exit) {
		if (ended)
			return;
		try {
			watch(desync, exit);
		} catch (RuntimeException e) {
			// the log's own boundary: a bug in it must not end the game
			error("in the playtest log itself; it stops here", e);
			end();
		}
	}

	private void watch(MpDesync desync, MpExit exit) {
		String note;
		while ((note = setup.takeNote()) != null)
			line("network: " + note);
		if (setup.changes() != changes) {
			changes = setup.changes();
			players();
		}
		if (exit.outcome() != null) {
			line("a save that ends the session (last resync at step " + desync.resyncedStep() + "): "
					+ (exit.outcome().isEmpty() ? "the campaign is saved" : exit.outcome()) + "; the session ended");
			end();
			return; // the engine has ended
		}
		if (setup.closed() && !closed) {
			closed = true;
			line("session closed: " + setup.closedReason());
		}
		loading();
		campaignFolder();
		if (!setup.playing())
			return;
		if (!engine.active()) {
			line("the engine's session ended");
			end();
			return; // Return to the last save: nothing left to read
		}
		frames++;
		if (!go) {
			go = true;
			statusNanos = System.nanoTime(); // the first status's fps counts from Go, not from the load
			statusFrames = frames;
			line("Go: the game runs from step " + engine.step() + String.format(Locale.ROOT, ", game speed %.2f", GAME.SPEED.speed()));
			if (recorder != null)
				recorder.text(Recorder.SESSION, -1, "Go");
		}
		speed();
		world.install();
		world.drain(worldLines);
		freezes();
		battle();
		assault();
		desync(desync);
		if (frames % DIPLOMACY_FRAMES == 1) {
			window();
			rings.look(this); // reading allocates: a few times a second, which the rings hold seconds of
			diplomacy.look(this);
			transfers.look(this);
			speedNotice();
			world.poll(worldLines);
			world.cityDay(worldLines);
			Stats s = engine.stats();
			foreignDraws(s);
			hashes(s);
		}
		long at = engine.step() / EVERY * EVERY;
		if (at > statusAt) {
			statusAt = at;
			status(at);
		}
	}

	/**
	 * The loading windows (SOS-158): each opening, and each closing with how long it was open and this PC's longest frame
	 * meanwhile, its own freeze. The setup's windows, before this log opened, come at its start.
	 */
	private void loading() {
		Loading.Window w;
		while ((w = setup.loading().takeOpened()) != null) {
			if (recorder != null)
				recorder.record(Recorder.LOADING, -1, 0, w.key(), 1);
			line("loading opened: " + w.kind() + " " + w.key() + (setup.playing() ? " at step " + engine.step() : "") + ": " + w.text());
		}
		Loading.Closed c;
		while ((c = setup.loading().takeClosed()) != null) {
			if (recorder != null)
				recorder.record(Recorder.LOADING, -1, 0, c.key(), 0);
			line(String.format(Locale.ROOT, "loading closed %s: %s %d, open %.1f s, this PC's longest frame meanwhile %d ms", c.how(),
					c.kind(), c.key(), c.openMs() / 1000.0, c.longestFrameMs()));
		}
	}

	/**
	 * Freezes as this PC lives them (SOS-158): a frame over a second, this PC's own; and a step that stood still over a
	 * second while the game ran, waiting for another PC.
	 */
	private void freezes() {
		long now = System.nanoTime();
		int loads = engine.loads();
		boolean expected = expectedFreeze();
		if (lastFrameNanos != 0 && now - lastFrameNanos >= SLOW_FRAME_NANOS && recorder != null)
			recorder.record(Recorder.FRAME, -1, 0, (now - lastFrameNanos) / 1_000_000, 0);
		if (lastFrameNanos != 0 && now - lastFrameNanos > FREEZE_NANOS) {
			line(String.format(Locale.ROOT, "freeze: a frame of %d ms at step %d%s", (now - lastFrameNanos) / 1_000_000, engine.step(),
					during()));
			if (now - lastFrameNanos > INCIDENT_FREEZE_NANOS && !expected && loads == framedLoads)
				incident("freeze");
		}
		lastFrameNanos = now;
		framedLoads = loads;
		long step = engine.step();
		boolean paused = GAME.SPEED.speed() == 0 || setup.pauses().pausedBy() != Pauses.NOBODY;
		if (step == heldStep)
			holdExpected |= expected;
		if (step == heldStep && !paused) {
			if (!holdSaid && heldStep >= 0 && now - heldSinceNanos > FREEZE_NANOS) {
				holdSaid = true; // what holds it, while it holds
				if (recorder != null)
					recorder.record(Recorder.HOLD_START, -1, 0, heldStep, 0);
				line(String.format(Locale.ROOT, "hold over a second at %s; behind the host %d steps, step past the peers %d", // the reason starts with its step
						engine.holdWhy(), engine.behindHost(), engine.stepPastPeers()));
			}
			return;
		}
		holdSaid = false;
		if (!paused && heldStep >= 0 && now - heldSinceNanos > FREEZE_NANOS) {
			if (recorder != null)
				recorder.record(Recorder.HOLD_END, -1, 0, heldStep, (int) ((now - heldSinceNanos) / 1_000_000));
			line(String.format(Locale.ROOT, "freeze: held %.1f s at step %d%s", (now - heldSinceNanos) / 1e9, heldStep, during()));
			if (now - heldSinceNanos > INCIDENT_FREEZE_NANOS && !holdExpected && loads == heldLoads)
				incident("freeze");
		}
		heldStep = step;
		heldSinceNanos = now;
		heldLoads = loads;
		holdExpected = expected;
	}

	/**
	 * Whether a freeze now has a known cause the logs already explain, and so no incident copy (session N7): a campaign
	 * save or a co-op join holding every PC, a desync hold (its resync's load follows), or a loading window. A load of
	 * the whole game in it is another (the callers compare {@link EnginePlay#loads()}).
	 */
	private boolean expectedFreeze() {
		return engine.holds(EnginePlay.Hold.SAVE) || engine.holds(EnginePlay.Hold.JOIN) || engine.desyncHold() != null
				|| setup.loading().shown() != null;
	}

	/** A draw outside the simulation, which every PC doesn't make alike, gets a line of its own (SOS-247). */
	private void foreignDraws(Stats s) {
		long n = s.foreignDraws;
		if (n > foreignDraws)
			line("foreign draws: " + (n - foreignDraws) + " more, " + n + " in all, at step " + engine.step());
		foreignDraws = n;
	}

	/** The hashes compared and missed, into the recorder as they move (SOS-248). */
	private void hashes(Stats s) {
		if (recorder == null || s.hashesCompared == recordedCompared && s.hashesMissed == recordedMissed)
			return;
		recordedCompared = s.hashesCompared;
		recordedMissed = s.hashesMissed;
		recorder.record(Recorder.HASHES, -1, 0, s.hashesCompared, (int) s.hashesMissed);
	}

	/** The game's speed and pause as this PC has them, into the recorder as they change (SOS-248). */
	private void speed() {
		float speed = (float) GAME.SPEED.speed();
		boolean paused = GAME.SPEED.isPaused();
		if (recorder == null || speed == recordedSpeed && paused == recordedPause)
			return;
		recordedSpeed = speed;
		recordedPause = paused;
		recorder.record(Recorder.SPEED, -1, 0, Math.round(speed * 100), paused ? 1 : 0);
	}

	private String during() {
		Loading.Window w = setup.loading().shown();
		return w == null ? "" : ", during " + w.kind() + " " + w.key();
	}

	private int chatLines;

	/** Why the agreed speed is below the host player's, each time the reason changes (SOS-94). */
	private void speedNotice() {
		String n = engine.speedNotice();
		if (n != null && !n.equals(speedNotice))
			line("speed: " + n.replace("SOSDET: ", "") + " (step " + engine.step() + ")");
		speedNotice = n;
	}

	/** How many chat lines arrived since the last status line, and every notification, never what players say (spec §12): a log travels to other people. */
	private void chatCount() {
		int added = setup.chat().added();
		if (added != chatLines)
			line("chat: " + (added - chatLines) + " new lines");
		Chat chat = setup.chat();
		for (int i = Math.max(0, chat.size() - (added - chatLines)); i < chat.size(); i++)
			if (chat.line(i).playerId() == Chat.NOTICE)
				line("notification: " + chat.line(i).text());
		chatLines = added;
	}

	private void players() {
		StringBuilder b = new StringBuilder();
		for (LobbyPlayer p : setup.players())
			b.append(b.length() == 0 ? "" : ", ").append(p.name()).append(" (id ").append(p.id()).append(setup.factions() == null ? ""
					: ", slot " + setup.factions().slotOf(p.id())).append(')');
		String now = b.toString();
		if (!now.equals(players)) {
			players = now;
			line("players: " + now);
		}
	}

	private void battle() {
		if (engine.localBattle() != localBattle) {
			localBattle = !localBattle;
			line((localBattle ? "a player's battle against NPCs starts at step " : "the last battle against NPCs is over at step ")
					+ engine.step());
		}
		for (int slot = 0; slot < resultLogged.length; slot++) {
			sosdet.LocalBattle l = engine.localBattleOf(slot);
			if (l != null && l != resultLogged[slot] && l.resultStep() >= 0) {
				resultLogged[slot] = l;
				line("local battle result: slot " + slot + "'s battle engaged at step " + l.engage + " applies at step " + l.resultStep());
			}
		}
		OwnBattle b = engine.battle();
		if (b != battle) {
			if (battle != null)
				line("battle over: back in this PC's own city at step " + engine.step());
			battle = b;
			battleAwaiting = b != null && b.awaiting();
			if (b != null)
				line("Engage: " + b + (b.pc == setup.factions().slotOf(setup.localPlayerId()) ? "; this PC sends it" : ""));
		}
		if (b != null && battleAwaiting && !b.awaiting()) {
			battleAwaiting = false;
			line("battle loaded at step " + engine.step() + ": its save was " + engine.battleBytes() + " bytes");
		}
	}

	/** The assault on a player's capital: Storm, the invasion's start, its end and the outcome (SOS-92 B). */
	private void assault() {
		Assault a = engine.assault();
		if (a != assault) {
			if (assault != null)
				line("assault over at step " + engine.step() + ": " + assault);
			assault = a;
			assaultStarted = false;
			if (a != null)
				line("Storm: " + a);
		}
		if (a != null && !assaultStarted && a.started()) {
			assaultStarted = true;
			line("assault: the invasion starts at step " + engine.step());
		}
	}

	private void desync(MpDesync desync) {
		DesyncHold h = engine.desyncHold();
		if (h != null && h != hold)
			line("desync hold: " + h);
		hold = h;
		long d = engine.desyncStep();
		if (d >= 0 && d != desyncStep) {
			String report = engine.desyncReport();
			if (recorder != null)
				recorder.record(Recorder.DESYNC, -1, 0, d, 0);
			incident("desync");
			line("this PC's engine found a desync at step " + d + (report == null ? "" : ":\n" + report));
		}
		desyncStep = d;
		if (desync.resyncedStep() > resyncedStep) {
			resyncedStep = desync.resyncedStep();
			line("world resync loaded at step " + resyncedStep);
		}
	}

	/** The status at step {@code at}: the hash compares across the PCs' logs; the rest is since the last status. */
	private void status(long at) {
		chatCount();
		long now = System.nanoTime();
		double seconds = (now - statusNanos) / 1e9;
		Stats s = engine.stats();
		Runtime rt = Runtime.getRuntime();
		StringBuilder peers = new StringBuilder();
		for (LobbyPlayer p : setup.players()) {
			int pc = setup.factions().slotOf(p.id());
			if (p.id() != setup.localPlayerId())
				peers.append(peers.length() == 0 ? "" : ", ").append(p.name()).append(' ').append(engine.peerStep(pc))
						.append(" (capacity ").append(engine.capacity(pc))
						.append(setup.rttMs(p.id()) < 0 ? "" : ", round trip " + setup.rttMs(p.id()) + " ms").append(')');
		}
		EngineLink.Traffic n = setup.traffic();
		line(String.format(Locale.ROOT,
				"step %d hash %s | speed agreed %.2f, game %.2f, paused %b | %.1f fps, step ms mean %.2f p99 %.2f max %.1f,"
						+ " over 100 ms %d, capacity %d steps/s | peers at %s | held %.1f s, longest %.2f s | hashes compared %d, missed %d | orders %d,"
						+ " commands %d, txns %d, reports %d, AI %d | treasury %d | network out %.1f KB/s (%d KB, raw %d KB), in %.1f KB/s (%d KB, raw %d KB)"
						+ " | heap used %d MB, committed %d MB, max %d MB | draws simulation %d, foreign %d",
				at, hash(at), s.agreedSpeed, GAME.SPEED.speed(), GAME.SPEED.isPaused(), (frames - statusFrames) / seconds,
				s.meanMs, s.p99Ms, s.maxMs, s.stepsOver100Ms, engine.capacity(), peers, engine.heldSeconds(), engine.longestHoldSeconds(),
				s.hashesCompared, s.hashesMissed, s.ordersApplied, s.commandsApplied, s.txnsApplied, s.reportsReceived,
				s.aiApplied, (long) FACTIONS.player().credits().credits(), (n.wireOut() - statusWireOut) / 1024.0 / seconds,
				n.wireOut() >> 10, n.rawOut() >> 10, (n.wireIn() - statusWireIn) / 1024.0 / seconds, n.wireIn() >> 10, n.rawIn() >> 10,
				(rt.totalMemory() - rt.freeMemory()) / MB, rt.totalMemory() / MB, rt.maxMemory() / MB, s.simulationDraws, s.foreignDraws));
		if (setup.testNetwork() != null) // test runs only (SOS-175)
			line("test network: " + setup.testNetwork().conditions().describe() + " | " + setup.testNetwork().stats());
		statusWireOut = n.wireOut();
		statusWireIn = n.wireIn();
		statusNanos = now;
		statusFrames = frames;
	}

	/** This PC's hash at {@code at}, or why there is none (the hashes kept start again after a load). */
	private String hash(long at) {
		try {
			return String.format(Locale.ROOT, "%016x", engine.hash(at));
		} catch (IllegalArgumentException e) {
			return "none (" + e.getMessage() + ")";
		}
	}

	/** The log's file, for the host's reports (SOS-133). */
	Path file() {
		return log.file();
	}

	/**
	 * A hot-join's restart (SOS-190) ends this session: this log stops, and the restart's session, which carries the
	 * same file (SOS-246), goes on writing in it.
	 */
	void restarting() {
		line("the log goes on with the restart's session");
		unwatchExit(); // the restart's session watches it again
		rings.restart();
		if (recorder != null)
			recorder.text(Recorder.SESSION, -1, "restart");
		ended = true;
	}

	/** The session's end on this PC: nothing more to log, and the recorder's copy beside the log, named after it. */
	private void end() {
		ended = true;
		unwatchExit();
		if (recorder != null)
			recorder.text(Recorder.SESSION, -1, "end");
		if (recorder != null && recorder.failure() == null && !recorder.closed()) {
			Path to = log.file().resolveSibling(logName() + ".rec");
			try {
				recorder.copy(to);
				SessionCopy.drop(recorder.file());
				line("recorder: session copy " + to);
			} catch (IOException | RuntimeException e) {
				// a copy that can't be made: the log says why, and the session ends as it would
				line("recorder: no session copy: " + e);
			}
		}
		both.close();
	}

	/**
	 * The recorder's session copy goes beside the log, made at {@link #end} or, when the process ends without it (Exit to
	 * desktop, a closed window, a crash), at the next Host or Join ({@link SessionCopy}).
	 */
	private void promiseCopy() {
		if (recorder == null || recorder.failure() != null)
			return;
		try {
			SessionCopy.promise(recorder.file(), log.file().resolveSibling(logName() + ".rec"));
		} catch (IOException e) {
			line("recorder: no session copy if the game ends without its session's end: " + e);
		}
	}

	/** The recorder's copy of this PC's last session, which ended without its end, or null (session N3). */
	Path lastSession() {
		return both.lastSession();
	}

	/** The log's file name without {@code .log}: the recorder's copies and its stream are named after it. */
	String logName() {
		return log.file().getFileName().toString().replaceFirst("[.]log$", "");
	}

	/**
	 * Once the session knows its campaign (SOS-64; a joining PC of a new game at the host's first save order): the log
	 * moves into the campaign's folder in the logs, where the recorder's copies then go too. A hot-join's restart finds
	 * it there already.
	 */
	private void campaignFolder() {
		if (inCampaign || setup.campaign() == null)
			return;
		inCampaign = true;
		Path dir = DataFolders.layout().logs(setup.campaign().id());
		if (dir.equals(log.file().getParent()) || log.failure() != null)
			return;
		try {
			log.moveTo(dir);
			line("log: moved into the campaign's folder " + dir);
			promiseCopy();
		} catch (IOException e) {
			line("log: stays in " + log.file().getParent() + ", it can't move into " + dir + ": " + e);
		}
	}
}
