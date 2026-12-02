package menu;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import game.GAME;
import game.save.GameLoader;
import snake2d.CORE_STATE;
import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.CampaignRecord;
import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.WorldSetupAdapter;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.net.Message;
import sosgsgmp.session.SetupSession;
import sosgsgmp.setup.FactionPick;
import sosgsgmp.setup.FactionStep;

/**
 * SOSGSGMP: loads the world the host built, on every PC, the host too (setup-factions-step.md §3, step 5). Vanilla's
 * GameLoader runs inside an engine session started as SOSDET's rig starts an own-city run, so every PC loads the same
 * world; the session holds at step 0. Then every PC's human is set (PC number = slot), a joining PC makes its own city
 * at its capital (the save holds the host's), and this PC reports its world hash. The session reaches the loaded game
 * through this object, the panel it shows and the per-frame {@link MpPlay}, never through a static.
 *
 * <p>At a rejoin's restart (SOS-195) every PC loads its own save, the returning PC its latest, where its city froze;
 * then every PC loads the host's world into its game and the frozen slot thaws, before the world hash goes to the host.
 */
public final class MpWorldLoad implements CORE_STATE.Constructor {

	private final SetupSession setup;
	/** A new game's world, from the host; null when a campaign resumes. */
	private final byte[] save;
	/** The campaign save this PC resumes from (SOS-64); null for a new game. */
	private final CampaignRecord resumed;
	private final WorldSetupAdapter game = new WorldSetupAdapter();

	public MpWorldLoad(SetupSession setup, byte[] save) {
		this.setup = setup;
		this.save = save.clone();
		this.resumed = null;
	}

	/** A resumed campaign: this PC loads its own save of {@code record}, its city in it; the host compares the worlds. */
	MpWorldLoad(SetupSession setup, CampaignRecord record) {
		this.setup = setup;
		this.save = null;
		this.resumed = record;
	}

	/**
	 * A hot-join restart's newcomer (SOS-190): it has no copy of the founding save {@code record}, so it loads the host's,
	 * {@code hostsSave}, as every PC loads its own; its own city is then made at its capital.
	 */
	MpWorldLoad(SetupSession setup, CampaignRecord record, byte[] hostsSave) {
		this.setup = setup;
		this.save = hostsSave.clone();
		this.resumed = record;
	}

	@Override
	public CORE_STATE getState() {
		EnginePlay engine = new EnginePlay(setup.coop());
		MpLog log = MpLog.open(setup, engine);
		try {
			return load(engine, log);
		} catch (RuntimeException | Error e) {
			// the world load's boundary: the playtest log keeps what broke, and the game reports it as before
			log.error("loading the host's world failed", e);
			MpAutopilot autopilot = MpAutopilot.fromEnv();
			if (autopilot != null)
				autopilot.fatal(e); // a test game never leaves the game's error window on the screen
			throw e;
		}
	}

	private CORE_STATE load(EnginePlay engine, MpLog log) {
		long t = System.nanoTime();
		MpAutopilot autopilot = MpAutopilot.fromEnv();
		if (autopilot != null)
			autopilot.loading();
		FactionStep f = setup.factions();
		// co-op from a save (spec §5 Co-op) has no map: its seed is the save's, the same on every PC; a PC joining the
		// running co-op game takes the host's session's seed and start, and the save is the host's game at the join
		Message.CoopEnter late = setup.coopEnter();
		int seed = late != null ? late.seed() : resumed != null ? resumed.campaign().seed()
				: setup.fromSave() ? Campaign.seedOf(save) : setup.choices().seed();
		Message.Restart restart = setup.restartInfo();
		// every PC names the same start: the host's world, or the campaign's save (a restart's, which a rejoining PC lacks)
		long startId = late != null ? late.startId() : resumed == null ? WorldSetupAdapter.startId(save)
				: resumed.campaign().id() ^ (restart != null ? restart.number() : resumed.number());
		Path file = save != null ? game.saveFile(save) : game.savePath(resumed.file());
		game.beginSession(setup.isHost(), f.slotOf(setup.localPlayerId()), startId, seed, setup.coop());
		CORE_STATE view;
		try {
			view = new GameLoader(file).getState();
		} finally {
			if (save != null)
				game.deleteSaveFile(file);
		}
		boolean rejoin = restart != null && restart.rejoins();
		boolean newcomer = restart != null && !rejoin && restart.newcomerId() == setup.localPlayerId();
		if (restart != null && !rejoin)
			view = addNewcomer(restart, log);
		if (rejoin && restart.rejoinSlot() == f.slotOf(setup.localPlayerId()))
			view = addMissedJoins(restart, view, log);
		game.humans(slots(), seed, setup.coop());
		if (resumed != null) // a restart's campaign is the host's now: a rejoining PC's own record is older
			for (int slot : Campaign.missingSlots(restart != null ? restart.campaign() : resumed.campaign(), slotList())) {
				// a player missing at a resume (spec §11 Resuming), frozen or removed as the host's Start said
				if (setup.freezesMissing()) {
					game.freezeAtStart(slot);
					log.line("the missing player in slot " + slot + " is frozen at the start");
				} else {
					game.removeAtStart(slot);
					log.line("the missing player in slot " + slot + " is removed at the start");
				}
			}
		if (setup.coop()) {
			// co-op (spec §5 Co-op): one city, the host's; only the host lands, and its game reaches every PC (MpCoopStart).
			// From a save the city stands: nobody lands
			if (setup.isHost() && !setup.fromSave())
				game.openLanding();
		} else if (resumed == null && !setup.isHost() && f.living()) {
			int[] capital = game.capitalOf(f.slotOf(setup.localPlayerId())); // a carve may have moved it from the spot (SOS-187)
			game.ownCity(capital[0], capital[1]);
		} else if (resumed == null && !setup.isHost()) {
			FactionPick own = ownPick(f);
			game.ownCity(own.x(), own.y());
		}
		if (resumed == null && !setup.coop())
			game.openLanding();
		if (resumed == null && f.living())
			for (int slot : slots()) { // a living world: where each human's city-state was carved (SOS-187)
				int[] c = game.capitalOf(slot);
				log.line("living world: slot " + slot + "'s capital at " + c[0] + "," + c[1]);
			}
		if (rejoin) {
			byte[] files = setup.rejoinFiles();
			if (files == null)
				throw new IllegalStateException("SOSGSGMP: a rejoin's restart without the host's rejoin files");
			long r = System.nanoTime();
			game.rejoin(files, restart.rejoinSlot());
			log.line(String.format(Locale.ROOT, "rejoin: the host's world (%d bytes) loaded and slot %d thawed in %.1f s",
					files.length, restart.rejoinSlot(), (System.nanoTime() - r) / 1e9));
			setup.chat().notice(restart.campaign().inSlot(restart.rejoinSlot()).name() + " is back.");
			if (autopilot != null)
				autopilot.event("rejoined", "\"slot\":" + restart.rejoinSlot());
		}
		log.line("own city: " + game.activeEntries() + " entry points active"); // none: no roads (SOS-75)
		setup.worldLoaded(game.worldHash());
		if (newcomer) { // a hot-join's newcomer lands as a setup's joiner does: its city at the capital carved for it
			int[] capital = game.capitalOf(f.slotOf(setup.localPlayerId()));
			game.ownCity(capital[0], capital[1]);
			game.openLanding();
			log.line("hot-join: this PC's city-state at " + capital[0] + "," + capital[1]);
		}
		if (resumed != null && !newcomer) // a resumed city stands already: no landing party to place, so the rows say ready (SOS-163)
			setup.startSpot();
		log.line(String.format(Locale.ROOT, "world loaded in %.1f s%s: map seed %d, this PC's slot %d, world hash %016x",
				(System.nanoTime() - t) / 1e9, resumed == null ? "" : " from campaign save " + resumed.number() + " (" + resumed.file() + ")",
				seed, f.slotOf(setup.localPlayerId()), game.worldHash()));
		if (autopilot != null) {
			autopilot.loaded(game.worldHash());
			autopilot.roads(game.activeEntries());
		}
		MpReports reports = new MpReports(setup, log);
		MpSaves saves = new MpSaves(setup, engine, game, log, reports);
		MpExit exit = new MpExit(setup, engine, game, saves, log, reports);
		MpPlay play = new MpPlay(setup, engine, game, log, saves, exit, reports);
		GAME.addAfterUpdate(play);
		MpSessionPanel.show(setup, game, engine, saves, exit);
		engine.afterEachLoad(() -> { // a battle's loads build a new game and view (SOSDET plan 0006)
			GAME.addAfterUpdate(play);
			engine.resumeAfterLoad();
			MpSessionPanel.show(setup, game, engine, saves, exit);
			log.line("whole game loaded at step " + engine.step() + "; the mod is back in it");
		});
		return view;
	}

	/**
	 * A hot-join restart (SOS-190), after this PC's load and before step 0: the newcomer is added to the world as on
	 * every other PC, then the game is saved and loaded again, since objects may still hold the slot's old NPC.
	 */
	private CORE_STATE addNewcomer(Message.Restart restart, MpLog log) {
		log.line("hot-join: " + game.addHuman(restart.pick(), restart.credits()));
		Path again = game.saveTemp();
		try {
			return new GameLoader(again).getState();
		} finally {
			game.deleteTemp(again);
		}
	}

	/**
	 * A rejoin's restart, on the returning PC after its freeze save's load (SOS-204): players who joined since it froze
	 * have human slots in the host's world but not in this game. They become stand-ins, which the host's world replaces,
	 * then the game is saved and loaded again, as after a newcomer's carve; the view is the reloaded one.
	 */
	private CORE_STATE addMissedJoins(Message.Restart restart, CORE_STATE view, MpLog log) {
		List<Campaign.Player> players = restart.campaign().players();
		int[] hostSlots = new int[players.size()];
		for (int i = 0; i < hostSlots.length; i++)
			hostSlots[i] = players.get(i).slot();
		String added = game.addMissingHumans(hostSlots);
		if (added.isEmpty())
			return view;
		log.line("rejoin: " + added);
		Path again = game.saveTemp();
		try {
			return new GameLoader(again).getState();
		} finally {
			game.deleteTemp(again);
		}
	}

	private List<Integer> slotList() {
		List<Integer> out = new ArrayList<>();
		for (int slot : slots())
			out.add(slot);
		return out;
	}

	private int[] slots() {
		List<LobbyPlayer> players = setup.players();
		int[] slots = new int[players.size()];
		for (int i = 0; i < slots.length; i++) {
			slots[i] = setup.factions().slotOf(players.get(i).id());
			if (slots[i] < 0)
				throw new IllegalStateException("SOSGSGMP: " + players.get(i).name() + " has no slot in the world");
		}
		return slots;
	}

	/** This PC's picks as the host locked them: its table, sent before the slots. */
	private FactionPick ownPick(FactionStep f) {
		for (FactionStep.PlayerPick p : f.table())
			if (p.playerId() == setup.localPlayerId() && p.pick().hasLocation())
				return p.pick();
		throw new IllegalStateException("SOSGSGMP: the host's table has no location for this PC");
	}
}
