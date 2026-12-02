package menu;

import java.util.Locale;

import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.WorldSetupAdapter;
import sosgsgmp.session.SetupSession;
import sosgsgmp.session.WorldResync;

/**
 * SOSGSGMP: a co-op game's start (spec §5 Co-op). Only the host places the landing party, with vanilla's landing view,
 * while the engine holds at step 0. Once it is placed and the landing view has closed, the host saves its whole game
 * as a resync (SOSDET {@code Engine.resyncSave}) and sends it to every PC; every PC, the host too, loads it
 * ({@code Engine.resyncLoad}), so every PC starts from the same freshly loaded game. Each PC tells the host it is
 * ready once its load is done, and the host starts the game when every PC is ({@code Go}). The joining PCs never open
 * the landing view. Once per frame from {@link MpPlay}, before the game starts; it outlives the load, as MpPlay does.
 *
 * <p>Co-op from a save: every PC loaded the host's save, where the city stands, so nobody lands; the host's game goes to
 * every PC as the same resync once its load's landing view has closed. A plain load of one save leaves the PCs' engine
 * clocks apart (the simulation stream's draws, the city report), which the resync's load sets alike on every PC.
 */
final class MpCoopStart {

	private final SetupSession setup;
	private final EnginePlay engine;
	private final WorldSetupAdapter game;
	private final MpLog log;
	/** Test tooling: the autopilot, or null in play. */
	private final MpAutopilot autopilot;
	/** Host: the landing went out to every PC. */
	private boolean sent;
	/** This PC's whole-game loads when it began to load the host's landing; -1 before. */
	private int loadsBefore = -1;
	/** The host heard that this PC loaded it. */
	private boolean told;
	private long loadStarted;

	MpCoopStart(SetupSession setup, EnginePlay engine, WorldSetupAdapter game, MpLog log, MpAutopilot autopilot) {
		this.setup = setup;
		this.engine = engine;
		this.game = game;
		this.log = log;
		this.autopilot = autopilot;
	}

	void frame() {
		if (!setup.coop() || told || setup.closed() || setup.factions() == null || setup.factions().started())
			return;
		if (setup.isHost() && !sent && game.landed() && !game.landingOpen()) {
			long t = System.nanoTime();
			WorldResync r = engine.worldResyncSave();
			setup.resync(r);
			sent = true;
			log.line(String.format(Locale.ROOT, "co-op: %s; the host's game at step %d (%d bytes) goes to every PC, saved in %.1f s",
					setup.fromSave() ? "the host's save is loaded" : "the landing party is placed", r.step(), r.save().length,
					(System.nanoTime() - t) / 1e9));
			if (autopilot != null)
				autopilot.event("coopsent", "\"step\":" + r.step() + ",\"bytes\":" + r.save().length);
		}
		if (loadsBefore < 0) {
			WorldResync r = setup.takeResync();
			if (r == null)
				return;
			// a PC joining the running game takes the host's game at the join's step, from its engine's step 0
			if (r.step() != engine.step() && setup.coopEnter() == null)
				throw new IllegalStateException("SOSGSGMP: the host's co-op start is at step " + r.step() + ", this PC at "
						+ engine.step());
			loadsBefore = engine.loads();
			loadStarted = System.nanoTime();
			engine.worldResyncLoad(r);
			log.line("co-op: loading the host's game at step " + r.step() + (setup.coopEnter() != null ? ", joining the running game" : ""));
			return;
		}
		// the load is done, and the landing view it opens again has closed (vanilla's, as for every save of a landed city)
		if (engine.loads() > loadsBefore && game.landed() && !game.landingOpen())
			ready((System.nanoTime() - loadStarted) / 1e9);
	}

	/** This PC holds the shared city, loaded {@code seconds} after the host's game came: the host hears it is ready. */
	private void ready(double seconds) {
		told = true;
		log.line(String.format(Locale.ROOT, "co-op: the host's game loaded in %.1f s; this PC is ready", seconds));
		if (autopilot != null)
			autopilot.event("coopready", String.format(Locale.ROOT, "\"step\":%d,\"loadSeconds\":%.1f,\"pop\":%d,\"fromSave\":%b,\"late\":%b",
					engine.step(), seconds, game.population(), setup.fromSave(), setup.coopEnter() != null));
		setup.startSpot();
	}
}
