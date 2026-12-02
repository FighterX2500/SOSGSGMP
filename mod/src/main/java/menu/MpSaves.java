package menu;

import java.io.IOException;

import init.settings.S;
import snake2d.CORE;
import sosdet.SaveWrite;
import sosdet.View;
import sosgsgmp.campaign.AutosaveClock;
import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.CampaignRecord;
import sosgsgmp.campaign.CampaignStore;
import sosgsgmp.campaign.SaveOrder;
import sosgsgmp.game.DataFolders;
import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.WorldSetupAdapter;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.log.Recorder;
import sosgsgmp.session.Pauses;
import sosgsgmp.session.SetupSession;
import sosgsgmp.session.ViewRequests;

/**
 * SOSGSGMP: campaign saves in the running game (spec §11 Saving, SOS-64; docs/archive/campaign-saves.md). The host orders a
 * save from the panel's button or on its autosave interval; every PC, the host too, holds at the order's step, saves
 * its own game there and plays on once its state is taken (its file, the campaign record and its report follow once the
 * file is written); a save that ends the session or freezes a player, and the save before a battle, hold until every PC has
 * reported. A PC viewing a city has its own
 * city unloaded and can't save, so a save waits until nobody views one; only the save before a battle can't, since the
 * world holds there and a view needs steps to end. Once per frame from {@link MpPlay}, between steps.
 */
final class MpSaves {

	private final SetupSession setup;
	private final EnginePlay engine;
	private final WorldSetupAdapter game;
	private final MpLog log;
	/** A joining PC's saves go to the host's reports too (SOS-133). */
	private final MpReports reports;
	private final CampaignStore store = store();
	/** This PC's open order: held at its step, saved, then waiting for every PC; null otherwise. */
	private SaveOrder order;
	private boolean savedHere;
	/** Host: the save that waits for the city views to end; null otherwise. */
	private CampaignRecord.Kind waiting;
	private boolean loggedWaiting;
	/** Host: whether the panel's line says the waiting save waits for the unpause. */
	private boolean shownUnpause;
	/** Host: a save that ends the session has the views in its way closed; each view is asked once. */
	private final View[] closing = new View[LobbySettings.MAX_SLOTS];
	private boolean closingViews;
	/** The latest save's outcome for the panel; empty before the first. */
	private String status = "";
	private int changes;
	/** After a save that ends the session (SaveOrder.exit): its outcome once done here, empty when every PC saved; null before. */
	private String exited;
	/** After a save that ended the session: the player who quit with it, or SaveOrder.NO_QUITTER (SOS-79). */
	private int exitedQuitter = SaveOrder.NO_QUITTER;
	/** After this PC's Leave and freeze save (SOS-194): its outcome, empty when every PC saved; null before. */
	private String frozeHere;
	/** Host, a rejoin (SOS-195): the next save also writes the rejoin's files, which wait here until taken. */
	private boolean rejoinOutNext;
	private byte[] rejoinFiles;
	/** The Engage step of the last battle this PC saved before, held there (SOS-67); -1 before the first. */
	private long savedBeforeBattle = -1;
	/** The step of this PC's last save. */
	private long savedStep = -1;
	/**
	 * The newest autosave every PC made in this session, kept past the autosave slots, or CampaignStore.NO_SAVE: saves a
	 * PC couldn't make never push out the last one a resume can use (SOS-229).
	 */
	private int goodAuto = CampaignStore.NO_SAVE;
	/** Host: real time the world ran unpaused since the last save, as vanilla's autosave counts it (SOS-229). */
	private final AutosaveClock autoClock = new AutosaveClock();

	MpSaves(SetupSession setup, EnginePlay engine, WorldSetupAdapter game, MpLog log, MpReports reports) {
		this.setup = setup;
		this.engine = engine;
		this.game = game;
		this.log = log;
		this.reports = reports;
	}

	/** This PC's campaign records, in its data folder (an older version's read too, SOS-155). */
	static CampaignStore store() {
		return DataFolders.layout().campaignStore();
	}

	void frame() {
		if (!setup.playing() || !engine.active())
			return;
		if (setup.closed()) {
			// the host ends the session once a save that ends it is done, so its done and its close can come in one
			// update: the done is still taken (SOS-79); a PC that saved but missed the done ends too
			if (order != null && order.exit() && savedHere) {
				writtenBeforeTheEnd();
				String outcome = setup.takeSaveDone(order.number());
				finish(outcome != null ? outcome : "the session closed before the host confirmed every player's save");
			}
			return;
		}
		SaveOrder o = setup.takeSaveOrder();
		if (o != null)
			begin(o);
		ViewRequests views = setup.views();
		if (views != null)
			// a waiting autosave lets new views open and waits on for them too; a player's save holds them (owner, 2026-11-19)
			views.holdBegins(waiting == CampaignRecord.Kind.SAVE || closingViews || order != null);
		// every PC holds before a battle's Engage until it has saved the campaign there (spec §11, SOS-67)
		long ahead = engine.battleAhead();
		if (order == null) {
			// a joining PC can save at the hold's step before it hears of the battle: that save is the one
			if (ahead >= 0 && (savedBeforeBattle == ahead || savedStep == ahead - 1)) {
				log.line("the battle at step " + ahead + " begins");
				engine.battleGo();
			} else if (ahead >= 0 && saveRefusal() == null) {
				log.line("a battle at step " + ahead + ": the campaign is saved before it");
				order(CampaignRecord.Kind.AUTO, false, engine.step());
			} else if (ahead < 0 && setup.isHost()) {
				startWaiting();
				autosave();
			}
			return;
		}
		// a battle's load restarts the steps, so a save that a battle overtook is reported at once, not at its step;
		// held before a battle, every PC at the same step, an open save is taken there, and counts as the battle's
		if (!savedHere && (engine.step() >= order.step() || engine.battle() != null || ahead >= 0))
			save();
		if (writing != null && writing.done())
			written();
		if (savedHere) {
			String outcome = setup.takeSaveDone(order.number());
			if (outcome != null)
				finish(outcome);
		}
	}

	/** Host: whether a save can start now: none open, no battle, no desync hold, nobody viewing a city. */
	boolean canSave() {
		return saveRefusal() == null && !engine.viewOpen();
	}

	/** Host: as {@link #canSave()} for a save that ends the session: it doesn't wait for a viewer, it closes the views in its way. */
	boolean canSaveToExit() {
		if (saveRefusal() != null)
			return false;
		if (!engine.viewOpen())
			return true;
		closingViews = true;
		ViewRequests views = setup.views();
		for (int slot = 0; slot < closing.length; slot++) {
			View v = engine.view(slot);
			if (EnginePlay.viewLive(v) && v != closing[slot] && v.thaw() < 0) {
				closing[slot] = v;
				log.line("a save that ends the session closes the view of slot " + slot);
				views.end(slot);
			}
		}
		return false;
	}

	/** Why this PC can't start a save now, for the escape menu (SOS-79); null when it can: the host, playing, nothing in the way. */
	String saveRefusal() {
		if (!setup.isHost())
			return "Only the host can save the campaign.";
		if (setup.closed())
			return "The session has ended.";
		if (!setup.playing() || !engine.active() || setup.campaign() == null)
			return "The game hasn't started yet.";
		if (order != null)
			return "A campaign save is under way.";
		if (engine.anyBattle())
			return "No saves during a battle.";
		if (engine.assault() != null)
			return "No saves during an assault.";
		if (engine.assaultTaken() != null)
			return "No saves while an attacker chooses what to take.";
		if (engine.desyncHold() != null)
			return engine.desyncHold().edit() ? "No saves while a city-state comes off the map."
					: "No saves while the worlds differ.";
		return null;
	}

	/** Host: orders save of {@code kind} on every PC, once nobody views a city. Check {@link #saveRefusal()} first. */
	void saveNow(CampaignRecord.Kind kind) {
		if (waiting != kind && waiting != CampaignRecord.Kind.SAVE) { // a player's save outranks an autosave
			waiting = kind;
			changes++;
		}
		startWaiting();
		if (waiting != null && !loggedWaiting) {
			loggedWaiting = true;
			log.line("a campaign save (" + waiting + ") waits for " + (waitsForUnpause() ? "the unpause" : "the city views to end"));
		}
	}

	/** Host: the waiting save starts once nothing stands in its way; an autosave waits for the session's unpause too (SOS-229). */
	private void startWaiting() {
		if (waitsForUnpause() != shownUnpause) { // the panel's line names what the save waits for
			shownUnpause = !shownUnpause;
			changes++;
		}
		if (waiting == null || !canSave() || waiting == CampaignRecord.Kind.AUTO && paused())
			return;
		CampaignRecord.Kind kind = waiting;
		waiting = null;
		loggedWaiting = false;
		order(kind, false, engine.stepPastPeers());
	}

	/**
	 * Host: player {@code leaver}'s Leave and freeze (SOS-194): every PC saves the campaign; then that player's PC leaves
	 * and the others play on. Check {@link #canSaveToExit()} first.
	 */
	void saveAndFreeze(int leaver) {
		waiting = null;
		closingViews = false;
		order(CampaignRecord.Kind.SAVE, false, leaver, engine.stepPastPeers());
	}

	/** Host: a desync's Save and exit, after the resync: every PC saves the campaign, then the session ends. Check {@link #canSaveToExit()} first. */
	void saveAndExit() {
		saveAndExit(SaveOrder.NO_QUITTER);
	}

	/** Host: as {@link #saveAndExit()}, for player {@code quitter}'s Quit to menu or Exit (SOS-79). Check {@link #canSaveToExit()} first. */
	void saveAndExit(int quitter) {
		waiting = null;
		closingViews = false;
		order(CampaignRecord.Kind.SAVE, true, quitter, engine.stepPastPeers());
	}

	private void order(CampaignRecord.Kind kind, boolean exit, long step) {
		order(kind, exit, SaveOrder.NO_QUITTER, step);
	}

	private void order(CampaignRecord.Kind kind, boolean exit, int quitter, long step) {
		if (saveRefusal() != null)
			throw new IllegalStateException("SOSGSGMP: a campaign save can't start now");
		Campaign c = setup.campaign();
		int keep = kind == CampaignRecord.Kind.AUTO ? Math.max(1, S.get().autoSaveFiles.get()) : 0;
		setup.orderSave(new SaveOrder(store.nextNumber(c.id()), step, kind, keep, c, exit, quitter));
		autoClock.restart();
	}

	/**
	 * Host: vanilla's autosave interval (Settings, Auto-Saving), counted in real time while the world runs and the
	 * session isn't paused (SOS-229), starts an autosave; one due while the world is still at the last save's step is
	 * skipped.
	 */
	private void autosave() {
		autoClock.frame(engine.step(), S.get().autoSaveInterval.get() == 0 || paused(), CORE.getUpdateInfo().getNowMillis());
		long due = (1 + 2L * (S.get().autoSaveInterval.max() - S.get().autoSaveInterval.get())) * 60_000;
		if (!autoClock.elapsed(due) || saveRefusal() != null)
			return;
		if (!autoClock.movedSince(savedStep)) {
			autoClock.restart();
			log.line("an autosave skipped: the world is still at step " + savedStep + " of the last campaign save");
			return;
		}
		saveNow(CampaignRecord.Kind.AUTO);
	}

	/** Host: the waiting save is an autosave that waits only for the session's unpause. */
	private boolean waitsForUnpause() {
		return waiting == CampaignRecord.Kind.AUTO && paused() && !engine.viewOpen();
	}

	/** The pause every PC shares is on (spec §4): this PC's own game speed doesn't say, the agreed pause does. */
	private boolean paused() {
		return setup.pauses().pausedBy() != Pauses.NOBODY;
	}

	private void begin(SaveOrder o) {
		order = o;
		savedHere = false;
		changes++;
		log.line("save " + o.number() + " (" + o.kind() + ") ordered for step " + o.step() + " at step " + engine.step());
		if (engine.step() <= o.step())
			engine.hold(EnginePlay.Hold.SAVE, o.step());
	}

	/** At the order's step: this PC's game and record, then the report to the host. A PC past the step reports why. */
	private void save() {
		savedHere = true;
		savedStep = engine.step();
		long hash = 0;
		String problem = null;
		if (engine.anyBattle()) {
			problem = "a battle started before the save step";
		} else if (engine.step() != order.step() && engine.battleAhead() < 0) {
			problem = "this PC was at step " + engine.step() + ", past the save step " + order.step();
		} else if (engine.viewingHere()) {
			// its own city isn't loaded: it runs the viewed one (spec §10, SOS-82)
			problem = "this PC was viewing another player's city";
		} else {
			try {
				long start = System.nanoTime();
				// the state now; its file is compressed and written on the engine's writer thread (N5)
				writing = game.saveGameInBackground(label(order));
				savedFile = writing.file().getFileName().toString();
				long hashStart = System.nanoTime();
				hash = game.worldHash();
				writingHash = hash;
				writingStep = engine.step();
				log.line(String.format(java.util.Locale.ROOT, "save %d taken at step %d: state %.0f ms, world hash %.0f ms;"
						+ " its file is written in the background", order.number(), engine.step(), writing.stateMillis(),
						(System.nanoTime() - hashStart) / 1e6));
				if (rejoinOutNext) { // the host's rejoin files at the founding save's own step, as every PC's save (SOS-195)
					rejoinOutNext = false;
					rejoinFiles = game.rejoinOut();
					log.line("save " + order.number() + ": the rejoin's files, " + rejoinFiles.length + " bytes");
				}
				if (!order.exit() && !order.freezes() && engine.battleAhead() < 0)
					// this PC's save is taken: it plays on while its file is written and the others save, never
					// waiting for the slowest PC; a save that ends the session, a freeze's and a battle's still hold
					engine.release(EnginePlay.Hold.SAVE);
				takenNanos = System.nanoTime() - start;
				return; // the report goes to the host once the file is written (written())
			} catch (RuntimeException e) {
				// the save's own boundary: every PC reports, so the host releases the hold and names this PC's problem
				log.error("save " + order.number() + " failed", e);
				problem = e.toString();
				writing = null;
			}
		}
		if (problem != null)
			log.line("save " + order.number() + " not made here: " + problem);
		setup.saved(order.number(), hash, problem);
	}

	/**
	 * This PC's save file is written, or its write failed: the campaign record beside it, the old autosaves rotated
	 * out, the recorder's copy and a joining PC's report, then the report to the host (N5).
	 */
	private void written() {
		SaveWrite w = writing;
		writing = null;
		String problem = w.failure();
		if (problem == null) {
			try {
				long start = System.nanoTime();
				String file = savedFile;
				int slot = setup.factions().slotOf(setup.localPlayerId());
				// this engine's saves hold every playing human's last report: a resume can freeze a missing player (SOSDET 0021)
				store.write(new CampaignRecord(order.campaign(), order.number(), order.kind(), System.currentTimeMillis(), slot,
						file, writingHash, true));
				if (order.keep() > 0)
					for (CampaignRecord gone : store.rotate(order.campaign().id(), order.keep(), goodAuto))
						game.deleteSave(gone.file());
				long recorderStart = System.nanoTime();
				recorderCopy(order);
				long recorderNanos = System.nanoTime() - recorderStart;
				reports.saved(game.savePath(file), store.recordFile(order.campaign().id(), order.number()));
				log.line(String.format(java.util.Locale.ROOT, "save %d written at step %d: %s, world hash %016x (this PC's"
						+ " frame %.0f ms; in the background %.0f ms, %.1f MB; record and reports %.0f ms, recorder copy %.0f ms)",
						order.number(), writingStep, file, writingHash, takenNanos / 1e6, w.writeMillis(), w.bytes() / 1e6,
						(System.nanoTime() - start - recorderNanos) / 1e6, recorderNanos / 1e6));
			} catch (RuntimeException e) {
				// the save's own boundary, as in save()
				log.error("save " + order.number() + " failed", e);
				problem = e.toString();
			}
		}
		if (problem != null)
			log.line("save " + order.number() + " not made here: " + problem);
		setup.saved(order.number(), problem == null ? writingHash : 0, problem);
	}

	/** A session's end with this PC's save file still being written: it is finished first, so no save is left half made. */
	private void writtenBeforeTheEnd() {
		if (writing == null)
			return;
		try {
			if (!writing.await(WRITE_WAIT_MS))
				log.line("save " + order.number() + ": its file still isn't written after " + WRITE_WAIT_MS + " ms");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			log.line("save " + order.number() + ": interrupted while its file is written");
		}
		if (writing.done())
			written();
	}

	/**
	 * The recorder as it is at save {@code o} beside its record (SOS-248), the newest saves' copies kept
	 * ({@link CampaignStore#KEEP_RECORDER_COPIES}). A copy that can't be made is logged; the save stands.
	 */
	private void recorderCopy(SaveOrder o) {
		Recorder rec = log.recorder();
		if (rec == null || rec.failure() != null || rec.closed())
			return;
		try {
			rec.copy(store.recorderFile(o.campaign().id(), o.number()));
			store.pruneRecorderCopies(o.campaign().id(), CampaignStore.KEEP_RECORDER_COPIES);
		} catch (IOException | RuntimeException e) {
			// the copy's own boundary: the save is made, and the log says why it has no copy
			log.line("save " + o.number() + ": no recorder copy: " + e);
		}
	}

	/** Hot-join (SOS-190): the last save done on every PC, its outcome ("" when every PC saved) and this PC's file. */
	record Done(int number, String outcome, String file) {
	}

	/** The last save done on every PC since this play began, or null. */
	Done lastDone() {
		return lastDone;
	}

	private void finish(String outcome) {
		lastDone = new Done(order.number(), outcome, savedFile);
		savedFile = null;
		boolean leaving = order.freezes() && order.quitter() == setup.localPlayerId();
		if (leaving)
			frozeHere = outcome; // held at the save's step, as its city saved, this PC leaves from there (SOS-194)
		else
			engine.release(EnginePlay.Hold.SAVE);
		if (engine.battleAhead() >= 0)
			savedBeforeBattle = engine.battleAhead(); // a failed save too: the battle still begins, its outcome shown
		if (outcome.isEmpty() && order.kind() == CampaignRecord.Kind.AUTO)
			goodAuto = order.number();
		status = outcome.isEmpty() ? "Campaign saved (save " + order.number() + ")." : "Save " + order.number() + ": " + outcome;
		log.line("save " + order.number() + " done on every PC" + (outcome.isEmpty() ? "" : ": " + outcome));
		if (order.exit()) {
			exited = outcome;
			exitedQuitter = order.quitter();
		}
		order = null;
		savedHere = false;
		changes++;
	}

	/** The save's name in vanilla's list, before its time stamp: letters, digits and spaces of the campaign's name. */
	/** This PC's file of the open save, once written; null otherwise. */
	private String savedFile;
	/** This PC's save while its file is written (N5), its world hash and step, and how long taking it took; null otherwise. */
	private SaveWrite writing;
	private long writingHash;
	private long writingStep;
	private long takenNanos;
	/** At a session's end, the longest wait for this PC's save file to be written. */
	private static final long WRITE_WAIT_MS = 15_000;
	private Done lastDone;

	private static String label(SaveOrder o) {
		String name = o.campaign().name().replaceAll("[^A-Za-z0-9 ]", "");
		return "MP " + name + (o.kind() == CampaignRecord.Kind.AUTO ? " Auto" : "");
	}

	/** Whether a save is under way: ordered, not yet done. */
	boolean saving() {
		return order != null;
	}

	/** Host, a rejoin (SOS-195): the next save this PC makes also writes the rejoin's files, at the save's own step. */
	void rejoinOutAtNextSave() {
		rejoinOutNext = true;
		rejoinFiles = null;
	}

	/** Host: the rejoin's files of the last save, once; null when it wrote none. */
	byte[] takeRejoinFiles() {
		byte[] f = rejoinFiles;
		rejoinFiles = null;
		return f;
	}

	/** Whether this PC's Leave and freeze save is under way: ordered, not yet done (SOS-194). */
	boolean freezing() {
		return order != null && order.freezes() && order.quitter() == setup.localPlayerId();
	}

	/** After this PC's Leave and freeze save: its outcome, empty when every PC saved; null before (SOS-194). */
	String frozeHere() {
		return frozeHere;
	}

	/** Whether a save that ends the session is under way: ordered, not yet done. */
	boolean exiting() {
		return order != null && order.exit();
	}

	/** After a save that ended the session: its outcome, empty when every PC saved the same world; null before. */
	String exited() {
		return exited;
	}

	/** After a save that ended the session: the player who quit with it, or SaveOrder.NO_QUITTER for a desync's Save and exit. */
	int exitedQuitter() {
		return exitedQuitter;
	}

	/** What the panel shows: a save under way, or the latest outcome. */
	String status() {
		if (order != null)
			return "Saving the campaign (save " + order.number() + ")...";
		if (waiting == null)
			return status;
		return waitsForUnpause() ? "The campaign saves once the game is unpaused." : "The campaign saves once no player is viewing a city.";
	}

	/** Counts changes to {@link #status()}, so the panel redraws only when it moves. */
	int changes() {
		return changes;
	}
}
