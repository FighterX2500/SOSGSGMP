package menu;

import java.util.List;

import game.faction.FACTIONS;
import init.constant.C;
import init.sprite.UI.UI;
import snake2d.MButt;
import snake2d.Renderer;
import snake2d.SPRITE_RENDERER;
import snake2d.util.color.COLOR;
import snake2d.util.datatypes.COORDINATE;
import snake2d.util.gui.GuiSection;
import snake2d.util.gui.renderable.RENDEROBJ;
import sosdet.BattleKey;
import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.MinimapAdapter;
import sosgsgmp.game.PlayerSieges;
import sosgsgmp.game.WorldSetupAdapter;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.session.Cursors;
import sosgsgmp.session.Pauses;
import sosgsgmp.session.SetupSession;
import sosgsgmp.setup.FactionStep;
import util.colors.GCOLOR;
import util.gui.misc.GBox;
import util.gui.misc.GButt;
import util.gui.misc.GHeader;
import util.gui.misc.GText;
import util.gui.panel.GPanel;
import view.interrupter.Interrupter;
import view.sett.ui.minimap.MpCityMinimap;
import view.main.VIEW;
import view.subview.GameWindow;

/**
 * SOSGSGMP: the setup's panel in the loaded game (setup-factions-step.md §5): every player's progress (loading, placing
 * the landing party, ready, a world that differs), the status line and Leave. It tells the host when this PC's landing
 * party is placed (vanilla's landing view, while the engine holds at step 0). It stays on top of every view (persistent, pinned, never hiding
 * others) and pumps the session from its render, once per frame. The game can't be saved while it shows: the setup
 * isn't a game yet. Leaving ends the engine session. The top bar's button hides and shows it (SOS-91); hidden, it draws
 * nothing and takes no mouse, but still pumps the session and draws the other players' cursors.
 */
final class MpSessionPanel extends Interrupter implements MpPanelButton.Panel {

	private static final int WIDTH = 380;
	/** The status box's height: playing, the pace, the last save and the last deal answer take up to 5 lines, and a failed save's reason one more (SOS-84). */
	private static final int STATUS_LINES = 6;

	private final SetupSession setup;
	private final WorldSetupAdapter game;
	private final EnginePlay engine;
	private final MpSaves saves;
	private int shownSaves = -1;
	/** While playing, the status is rebuilt this often: the step and speed move every frame. */
	private static final double PLAY_REFRESH_SECONDS = 0.5;
	private double sinceRefresh;
	private final GuiSection section = new GuiSection();
	private final MpCursors cursors;
	private final MinimapAdapter minimap = new MinimapAdapter();
	/** Deals with the other players (spec §6; SOS-72, SOS-76): their notices and the latest answer. */
	private final MpDeals deals;
	/** The siege of this PC's player's capital (spec §9; SOS-92): its notice, and Sally out beside Leave while it lasts. */
	private final MpSieges sieges = new MpSieges();
	private final GButt.ButtPanel sally = MpSiegeNotice.sallyButton(() -> {
	});
	/** Restart battle beside Leave, while this PC's player sees a battle (spec §8, SOS-231). */
	private final GButt.ButtPanel restart;
	private final GText[] rows = new GText[LobbySettings.MAX_PLAYERS];
	private int shownRows;
	private final GText status = new GText(UI.FONT().M, 512);
	private int shownChanges = -1;
	private boolean leaving;
	/** This PC's landing party is placed and the session told. */
	private boolean landed;
	/** The panel's content, below its title bar: a press above it, on the title bar, drags the panel (owner, 2026-10-25). */
	private final GuiSection inner = new GuiSection();
	private final MpDrag drag = new MpDrag();
	private final GPanel panel;
	/** Hidden by the top bar's button (SOS-91). */
	private boolean hidden = MpAutopilot.previewing(); // a preview's shots need the minimap under it

	/** Shows the panel in this view, and the escape menu's multiplayer column (SOS-79). */
	static void show(SetupSession setup, WorldSetupAdapter game, EnginePlay engine, MpSaves saves, MpExit exit) {
		MpSessionPanel panel = new MpSessionPanel(setup, game, engine, saves);
		panel.show(VIEW.inters().manager);
		MpPanelButton.install(panel);
		MpChat.show(setup);
		MpEscapeMenu.install(exit);
	}

	private MpSessionPanel(SetupSession setup, WorldSetupAdapter game, EnginePlay engine, MpSaves saves) {
		super(true, true, false);
		this.setup = setup;
		this.game = game;
		this.engine = engine;
		this.saves = saves;
		this.cursors = new MpCursors(setup);
		this.deals = new MpDeals(setup);
		this.restart = MpRestartVote.button(setup, engine);
		for (int i = 0; i < rows.length; i++)
			rows[i] = new GText(UI.FONT().M, 96);
		int rowH = UI.FONT().M.height() + 2;
		inner.add(new GHeader("players"), 0, 0);
		inner.addDown(4, new RENDEROBJ.RenderImp(WIDTH, rowH * setup.players().size()) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				for (int i = 0; i < shownRows; i++)
					rows[i].render(r, body.x1(), body.y1() + i * rowH);
			}
		});
		inner.addDown(8, new RENDEROBJ.RenderImp(WIDTH, UI.FONT().M.height() * STATUS_LINES) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				COLOR.WHITE100.bind();
				UI.FONT().M.render(r, status, body.x1(), body.y1(), body.width(), 1.0);
				COLOR.unbind();
			}
		});
		inner.addDown(8, MpSetupLeave.button(setup, () -> {
			leaving = true;
			game.endSession();
		}));
		inner.addRightC(8, sally);
		sally.visableSet(false);
		inner.addRightC(8, restart);
		restart.visableSet(false);
		panel = new GPanel(inner.body().width(), inner.body().height());
		panel.setTitle("Multiplayer setup");
		panel.setCloseAction(this::toggle); // the X in the corner, as vanilla's windows have (SOS-201)
		panel.inner().set(inner);
		section.add(panel);
		section.add(inner);
		section.body().moveX2(C.WIDTH() - 16).moveY1(96);
		MpDrag.frame(panel, inner);
	}

	@Override
	public boolean shown() {
		return !hidden;
	}

	@Override
	public void toggle() {
		hidden = !hidden;
		drag.drop();
	}

	@Override
	protected boolean hover(COORDINATE mCoo, boolean mouseHasMoved) {
		if (hidden)
			return false;
		// the whole panel, its title bar too, takes the mouse: a press there drags it
		return section.hover(mCoo) || section.body().holdsPoint(mCoo.x(), mCoo.y());
	}

	@Override
	protected void mouseClick(MButt button) {
		if (button != MButt.LEFT || panel.hoveredIs()) // the X closes it in its own hover
			return;
		if (!drag.grab(section, inner, VIEW.mouse().x(), VIEW.mouse().y()))
			section.click();
	}

	@Override
	protected void hoverTimer(GBox text) {
		section.hoverInfoGet(text);
	}

	@Override
	protected boolean render(Renderer r, float ds) {
		pump(ds);
		if (!leaving && cursorPlace() != Cursors.OFF) {
			cursors.render(r, cursorWindow(), cursorPlace());
			minimapCursors(r);
		}
		if (hidden)
			return true;
		if (drag.follow(section, VIEW.mouse().x(), VIEW.mouse().y()))
			MpDrag.frame(panel, inner);
		section.render(r, ds);
		return true;
	}

	@Override
	protected boolean update(float ds) {
		return true;
	}

	@Override
	public boolean canSave() {
		return false;
	}

	/**
	 * Where this PC's player looks (SOS-58): the world map, a city (the owner's or, while viewing, the viewed one:
	 * {@code FACTIONS.player()} between steps is that city's player), a battle (SOS-152: a battle against NPCs is its
	 * fighter's, whom {@code FACTIONS.player()} is on a watcher's PC too; the one every PC runs is shared), or neither.
	 */
	private int cursorPlace() {
		if (VIEW.world().isActive())
			return Cursors.WORLD;
		if (VIEW.s().isActive())
			return Cursors.city(FACTIONS.player().index());
		if (VIEW.b().isActive())
			return engine.battle() != null ? Cursors.BATTLE : Cursors.battle(FACTIONS.player().index());
		return Cursors.OFF;
	}

	private static GameWindow cursorWindow() {
		if (VIEW.world().isActive())
			return VIEW.world().window;
		return VIEW.b().isActive() ? VIEW.b().getWindow() : VIEW.s().getWindow();
	}

	private void minimapCursors(Renderer r) {
		if (VIEW.s().isActive())
			cursors.renderCityMinimap(r, MpCityMinimap.map(VIEW.s().mini), cursorWindow(), cursorPlace());
		else if (minimap.playingMapOpen())
			cursors.renderWorldMinimap(r, minimap.playingMap());
	}

	private void pump(float ds) {
		if (leaving)
			return;
		cursors.send(cursorWindow(), cursorPlace());
		if (!landed && !setup.closed() && game.landed() && !setup.coop()) { // co-op: MpCoopStart tells it, once the host's game is loaded
			landed = true;
			setup.startSpot();
		}
		sinceRefresh += ds;
		if (setup.changes() != shownChanges || saves.changes() != shownSaves || setup.playing() && sinceRefresh >= PLAY_REFRESH_SECONDS)
			refresh();
	}

	private void refresh() {
		shownChanges = setup.changes();
		shownSaves = saves.changes();
		sinceRefresh = 0;
		FactionStep f = setup.factions();
		List<LobbyPlayer> players = setup.players();
		shownRows = Math.min(players.size(), rows.length);
		int loading = 0;
		boolean mismatch = false;
		for (int i = 0; i < shownRows; i++) {
			LobbyPlayer p = players.get(i);
			GText row = rows[i].clear();
			row.color(GCOLOR.T().NORMAL);
			row.add(p.name());
			if (p.id() == setup.localPlayerId())
				row.add(" (you)");
			FactionStep.Progress progress = f.progress(p.id());
			if (progress == null || progress == FactionStep.Progress.LOADING) {
				row.add(": loading the world");
				loading++;
				continue;
			}
			switch (progress) {
				case MISMATCH -> {
					row.add(": world differs from the host's");
					row.color(GCOLOR.T().IBAD);
					mismatch = true;
				}
				case LANDING -> row.add(": placing the landing party");
				case READY -> {
					if (setup.playing() && p.id() != setup.localPlayerId()) {
						long at = engine.peerStep(f.slotOf(p.id()));
						row.add(": at step ").add(at < 0 ? 0 : at);
					} else {
						row.add(": ready");
					}
					row.color(GCOLOR.T().IGOOD);
				}
				default -> throw new IllegalStateException("SOSGSGMP: progress " + progress);
			}
		}

		status.clear();
		if (setup.closed())
			status.add(setup.closedReason());
		else if (mismatch)
			status.add("A player's world differs from the host's, so the game can't start. Leave, and start a new setup.");
		else if (setup.playing() && engine.desyncStep() >= 0)
			status.add("The worlds differ from step ").add(engine.desyncStep()).add(" on: a desync. The host chooses Resync or Save and exit.");
		else if (setup.playing()) {
			status.add("Playing: step ").add(engine.step()).add(", speed ").add(engine.agreedSpeed(), 1).add("x. The slowest PC sets the pace.");
			if (!saves.status().isEmpty())
				status.add(" ").add(saves.status());
			if (setup.pauses().pausedBy() != Pauses.NOBODY)
				status.add(" Paused by ").add(MpPause.name(setup, setup.pauses().pausedBy())).add(".");
			if (engine.active()) {
				// co-op (spec §5 Co-op): one city, so no deals between players, no sally of a player's own and no restart vote
				if (!setup.coop())
					deals.refresh(!engine.viewingHere() && engine.battleHere() == BattleKey.NONE);
				sieges.refresh();
				sally.visableSet(!setup.coop() && sieges.besieged() && PlayerSieges.beforeAssault());
				restart.visableSet(!setup.coop() && engine.battleHere() != BattleKey.NONE);
				if (!deals.lastAnswer().isEmpty())
					status.add(" ").add(deals.lastAnswer());
				int days = PlayerSieges.assaultInDays();
				if (days >= 0 && PlayerSieges.beforeAssault())
					status.add(" Your capital is besieged: the assault can start in ").add(days).add(days == 1 ? " day." : " days.");
			}
		}
		else if (f.started())
			status.add("Every player has placed their landing party: the game starts.");
		else if (loading > 0)
			status.add("Waiting for ").add(loading).add(loading == 1 ? " player" : " players").add(" to load the world.");
		else if (setup.coop() && setup.isHost() && !game.landed())
			status.add("Every player has the same world. Place the landing party for the shared city; the game starts once every PC has loaded it.");
		else if (setup.coop() && !game.landed())
			status.add("Co-op: waiting for the host to place the landing party. Your game then loads the shared city.");
		else if (setup.coop())
			status.add("Waiting for every PC to load the shared city.");
		else if (!landed)
			status.add("Every player has the same world. Open your city and place your landing party; the game starts when every player has.");
		else
			status.add("Waiting for every player's landing party.");
	}
}
