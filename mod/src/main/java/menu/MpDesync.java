package menu;

import snake2d.LOG;
import sosdet.DesyncHold;
import sosgsgmp.game.EnginePlay;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.session.SetupSession;
import sosgsgmp.session.WorldResync;
import util.gui.misc.GButt;
import view.main.VIEW;

/**
 * SOSGSGMP: the desync window (spec §11 World desyncs, SOS-59). When the engine holds every PC at a world desync, every
 * player sees which player's world differs; the host chooses Resync (its world goes to every PC, each keeping its own
 * city, and play continues) or Save and exit (the same resync, then a campaign save on every PC, and the session ends;
 * SOS-68); the others wait. Once per frame from {@link MpPlay}, between steps. The window is vanilla's full-screen
 * prompt, shown again if clicked away while the hold lasts. The save that ends the session, and its end, are
 * {@link MpExit}'s (SOS-79). The same hold, with no window and no choice, takes a gone player's carved city-state off
 * the map (SOS-188): the host un-carves it at the hold step and sends the world resync. In co-op (spec §5 Co-op) the
 * resync is the whole game, the city every PC runs too ({@link EnginePlay#worldResyncSave}).
 */
final class MpDesync {

	private final SetupSession setup;
	private final EnginePlay engine;
	private final MpSaves saves;
	/** The hold the window shows; null when there is none. */
	private DesyncHold shown;
	/** Host: Resync chosen for {@link #shown}, and whether its resync went out. */
	private boolean resyncChosen, resyncSent;
	/** Host: Save and exit chosen; the save is ordered once the resync has loaded. */
	private boolean exitChosen;
	/** The host's resync, until this PC reaches its step and loads it. */
	private WorldResync pending;
	/** The step of the last resync this PC loaded; -1 before the first. */
	private long resyncedStep = -1;
	private CharSequence message = "";

	MpDesync(SetupSession setup, EnginePlay engine, MpSaves saves) {
		this.setup = setup;
		this.engine = engine;
		this.saves = saves;
	}

	/** Once per frame while playing. */
	void frame() {
		if (saves.exited() != null || setup.closed())
			return;
		WorldResync r = setup.takeResync();
		if (r != null)
			pending = r;
		if (setup.isHost() && shown == null && pending == null && engine.battle() == null && engine.holdForUncarve())
			LOG.ln("SOSGSGMP: a gone player's city-state comes off the map: every PC holds for it");
		DesyncHold h = engine.desyncHold();
		if (h != null && h != shown) {
			shown = h;
			resyncChosen = false;
			resyncSent = false;
			exitChosen = false;
			if (h.edit()) { // a gone player's city-state comes off the map (SOS-188): no window, no choice
				message = null;
				resyncChosen = setup.isHost();
				setup.chat().notice("A city-state whose player is gone is removed from the map.");
			} else if (engine.battle() != null) { // a battle recovers by itself (spec §8 Desyncs): no window, no choice
				message = null;
				resyncChosen = setup.isHost();
				LOG.ln("SOSGSGMP: the battle desynced at step " + h.desyncStep + ": every PC reloads the host's battle");
			} else if (setup.isHost() && setup.coop() && setup.dropIfDesyncing(h.pc)) {
				// co-op (spec §5 Co-op): a PC that keeps desyncing is dropped, and every PC left reloads the host's game
				message = null;
				resyncChosen = true;
				LOG.ln("SOSGSGMP: PC " + h.pc + " desynced again at step " + h.desyncStep + ": dropped; every other PC resyncs");
			} else {
			String part = setup.coop() ? engine.desyncCityPart() : null; // co-op: the shared city's part, as this PC saw it
			String title = part == null ? "The world desynced" : "The shared city desynced (" + part + ")";
			String whose = part == null ? "'s world" : "'s city";
			String what = engine.desyncWhat();
			message = (setup.isHost()
					? title + " at step " + h.desyncStep + ": " + differs(h.pc) + whose + " differs from yours.\n"
							+ (setup.coop() ? "Resync: every player's game reloads your whole game, the shared city too.\n"
									: "Resync: every player's game reloads your world, each keeping their own city.\n")
							+ "Save and exit: the same resync, then every player saves the campaign and the session ends. Load "
							+ "Saved Lobby resumes it."
					: title + " at step " + h.desyncStep + ": " + differs(h.pc) + whose + " differs from the host's.\n"
							+ "Waiting for the host to resync, or to save and exit.")
					+ (what == null ? "" : "\nWhat differs: " + what + " (the log has the details).");
			show();
			}
		}
		if (setup.isHost() && resyncChosen && !resyncSent && shown != null && engine.step() == shown.holdStep) {
			if (shown.edit())
				LOG.ln("SOSGSGMP: un-carved region " + engine.uncarveGone() + " at step " + shown.holdStep);
			setup.resync(engine.worldResyncSave());
			resyncSent = true;
		}
		load();
		if (exitChosen && shown == null && saves.canSaveToExit()) {
			saves.saveAndExit();
			exitChosen = false;
		}
		if (shown != null && message != null && !VIEW.inters().fullScreen.isActivated())
			show();
	}

	/** The pending resync at its step: loaded, and the window closes once the engine's hold ends. */
	private void load() {
		if (pending == null)
			return;
		if (engine.step() > pending.step()) {
			LOG.ln("SOSGSGMP: a world resync for step " + pending.step() + " came at step " + engine.step() + "; dropped");
			pending = null;
			return;
		}
		if (engine.step() < pending.step())
			return; // this PC hasn't reached the hold yet
		long t = System.nanoTime();
		engine.worldResyncLoad(pending);
		resyncedStep = pending.step();
		LOG.ln("SOSGSGMP: world resync loaded at step " + resyncedStep + " in " + (System.nanoTime() - t) / 1_000_000 + " ms");
		pending = null;
		if (engine.desyncHold() == null && shown != null) { // a co-op join's resync comes with no hold or window of its own
			shown = null;
			if (message != null)
				VIEW.inters().fullScreen.deactivate();
		}
	}

	private void show() {
		if (!setup.isHost() || resyncChosen) {
			MpPrompt.show(resyncChosen || pending != null ? "Resyncing the world from the host..." : message);
			return;
		}
		MpPrompt.show(message, new GButt.ButtPanel("Resync") {
			@Override
			protected void clickA() {
				choose(true);
			}
		}, new GButt.ButtPanel("Save and exit") {
			@Override
			protected void clickA() {
				choose(false);
			}
		});
	}

	/** Host: the choice for the window's desync, from its buttons or the test autopilot. */
	void choose(boolean resync) {
		if (!setup.isHost() || shown == null || resyncChosen)
			return;
		resyncChosen = true;
		exitChosen = !resync;
		show();
	}

	private String differs(int pc) {
		for (LobbyPlayer p : setup.players())
			if (setup.factions().slotOf(p.id()) == pc)
				return p.name();
		return "PC " + pc;
	}

	/** The hold the window shows, or null. */
	DesyncHold shown() {
		return shown;
	}

	/** The step of the last resync this PC loaded, or -1. */
	long resyncedStep() {
		return resyncedStep;
	}
}
