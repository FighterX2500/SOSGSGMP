package menu;

import java.util.Locale;

import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.WorldSetupAdapter;
import sosgsgmp.session.SetupSession;
import sosgsgmp.session.WorldResync;

/**
 * SOSGSGMP: co-op's join while the game runs (spec §5 Co-op), a returning player's or a new one's, once per frame from
 * {@link MpPlay}. On the host, a PC that asks is answered in a popup. On Accept, once nothing else holds the game (a
 * campaign save, a battle, an assault, a desync), the host picks a step no PC can have passed and every PC holds there;
 * at that step the host's whole game goes to every PC as the co-op resync, the newcomer's too, and every PC loads it
 * ({@link MpDesync}, as at a desync's resync): every PC then runs the same freshly loaded game. The newcomer, which
 * loads the same save into a new engine session first ({@link MpWorldLoad}, {@link MpCoopStart}), plays from that step,
 * and the host's pace waits for it from there. A joined PC holds at the step the host says.
 */
final class MpCoopJoin implements MpJoinAsk.Answer {

	private enum Phase {
		IDLE, ASKED, WAITING, HOLDING, LOADING
	}

	private final SetupSession setup;
	private final EnginePlay engine;
	private final WorldSetupAdapter game;
	private final MpSaves saves;
	private final MpLog log;
	/** Test tooling: the autopilot, or null in play. */
	private final MpAutopilot autopilot;
	private Phase phase = Phase.IDLE;
	private MpJoinAsk popup;
	/** Host: the join's step, where every PC holds and loads the host's game; -1 before. */
	private long hold = -1;
	/** Host: when the newcomer got the host's game, in ns, for the log. */
	private long sentAt;
	/** A joined PC: the join hold it holds at; -1 before the first. */
	private long heldAt = -1;

	MpCoopJoin(SetupSession setup, EnginePlay engine, WorldSetupAdapter game, MpSaves saves, MpLog log, MpAutopilot autopilot) {
		this.setup = setup;
		this.engine = engine;
		this.game = game;
		this.saves = saves;
		this.log = log;
		this.autopilot = autopilot;
	}

	void frame() {
		if (setup.isHost())
			host();
		else
			joined();
	}

	/** A joined PC: it holds at each join's step, which the host's game, loaded there, ends ({@link EnginePlay#worldResyncLoad}). */
	private void joined() {
		long h = setup.coopJoinHold();
		if (h < 0 || h == heldAt)
			return;
		heldAt = h;
		engine.hold(EnginePlay.Hold.JOIN, h);
		log.line("co-op: a player joins; this PC holds at step " + h + " for the host's game");
	}

	private void host() {
		String asking = setup.joinAsk();
		if (phase == Phase.IDLE && asking != null) {
			phase = Phase.ASKED;
			log.line("co-op: " + asking + " asks to join the running game");
			popup = new MpJoinAsk(this, asking, false, true);
			popup.open();
			if (autopilot != null)
				autopilot.event("joinask", "\"name\":\"" + asking + "\"");
		}
		if (phase == Phase.ASKED && asking == null) {
			reset("the asking PC left");
			return;
		}
		if (phase == Phase.ASKED && autopilot != null && autopilot.acceptJoin(setup::say))
			answer(autopilot.joinAccepted());
		switch (phase) {
		case WAITING -> begin();
		case HOLDING -> send();
		case LOADING -> loaded();
		default -> {
		}
		}
	}

	/** The host's answer in the popup. */
	@Override
	public void answer(boolean accept) {
		if (phase != Phase.ASKED)
			return;
		closePopup();
		String name = setup.joinAsk();
		setup.answerJoin(accept ? null : sosgsgmp.lobby.Refusal.DECLINED);
		log.line("co-op: " + name + (accept ? " may join" : " turned away"));
		if (!accept) {
			phase = Phase.IDLE;
			return;
		}
		setup.say(name + " joins the game. Every game reloads the city for a moment as they come in.");
		phase = Phase.WAITING;
	}

	/** Once nothing else holds the game: the join's step, where every PC holds, and the newcomer's PC number. */
	private void begin() {
		if (setup.joining() == null) {
			reset("the joining PC left");
			return;
		}
		String busy = busy();
		if (busy != null)
			return;
		hold = engine.stepPastPeers();
		engine.hold(EnginePlay.Hold.JOIN, hold);
		int pc = setup.coopJoinAt(hold, game.sessionStartId(), game.sessionSeed());
		log.line("co-op: " + setup.joining() + " joins as PC " + pc + "; every PC holds at step " + hold);
		if (autopilot != null)
			autopilot.event("coopjoinat", "\"name\":\"" + setup.joining() + "\",\"pc\":" + pc + ",\"hold\":" + hold
					+ ",\"step\":" + engine.step());
		phase = Phase.HOLDING;
	}

	/** What the join waits for, or null: a join is one load for every PC, which none of these may be under way for. */
	private String busy() {
		if (saves.saving())
			return "a campaign save";
		if (engine.anyBattle())
			return "a battle";
		if (engine.assault() != null || engine.assaultTaken() != null)
			return "an assault";
		if (engine.desyncHold() != null)
			return "a desync";
		return null;
	}

	/**
	 * At the join's step: the host's whole game to every PC, the newcomer's too. A resync that came first (a desync's,
	 * at an earlier step) took the newcomer with it and ended the hold: nothing more to send.
	 */
	private void send() {
		if (!engine.holds(EnginePlay.Hold.JOIN)) {
			log.line("co-op: a resync before the join's step took the newcomer in");
			sentAt = System.nanoTime();
			phase = Phase.LOADING;
			return;
		}
		if (engine.step() < hold)
			return;
		long t = System.nanoTime();
		WorldResync r = engine.worldResyncSave();
		setup.resync(r);
		sentAt = System.nanoTime();
		log.line(String.format(Locale.ROOT, "co-op: the host's game at step %d (%d bytes, saved in %.1f s) goes to every PC for %s",
				r.step(), r.save().length, (sentAt - t) / 1e9, setup.joining()));
		if (autopilot != null)
			autopilot.event("coopjoinsent", "\"step\":" + r.step() + ",\"bytes\":" + r.save().length);
		phase = Phase.LOADING;
	}

	/** The join is over once the newcomer plays, or left. */
	private void loaded() {
		if (setup.joining() != null)
			return;
		log.line(String.format(Locale.ROOT, "co-op: the join is over %.1f s after the host's game went out; the pace waits for PCs %s",
				(System.nanoTime() - sentAt) / 1e9, java.util.Arrays.toString(MpPlay.otherPcs(setup))));
		if (autopilot != null)
			autopilot.event("coopjoined", "\"step\":" + engine.step() + ",\"players\":" + setup.players().size());
		phase = Phase.IDLE;
		hold = -1;
	}

	private void reset(String why) {
		log.line("co-op join: " + why);
		closePopup();
		phase = Phase.IDLE;
	}

	private void closePopup() {
		if (popup != null) {
			popup.close();
			popup = null;
		}
	}
}
