package view.world.generator;

import java.util.List;
import java.util.function.BooleanSupplier;

import game.faction.FACTIONS;
import init.constant.C;
import init.race.RACES;
import init.race.Race;
import init.sprite.UI.UI;
import menu.MpAutopilot;
import menu.MpCursors;
import menu.MpSetupLeave;
import menu.MpSettle;
import menu.MpWorldLoad;
import menu.MpWorldVote;
import snake2d.CORE;
import snake2d.CORE_STATE;
import snake2d.SPRITE_RENDERER;
import snake2d.util.color.COLOR;
import snake2d.util.color.OPACITY;
import snake2d.util.gui.GuiSection;
import snake2d.util.gui.renderable.RENDEROBJ;
import sosgsgmp.game.MinimapAdapter;
import sosgsgmp.game.WorldSetupAdapter;
import sosgsgmp.lobby.LobbyPlayer;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.session.SetupSession;
import sosgsgmp.setup.FactionPick;
import sosgsgmp.setup.FactionStep;
import sosgsgmp.setup.TitlesMode;
import util.colors.GCOLOR;
import util.gui.misc.GButt;
import util.gui.misc.GHeader;
import util.gui.misc.GText;

/**
 * SOSGSGMP: the factions step on the world generator (setup-factions-step.md §2): race, Customize Faction and the
 * world location, at each player's own pace. This owns what the three screens share: the session pump, this PC's
 * picks sent whenever the game's change, every player's row, the status line and Leave. The screens themselves are
 * {@link MpFactionStage} and {@link MpLocationStage}; they switch from clicks, as vanilla's stages do.
 *
 * <p>Each PC changes only its own {@code FACTIONS.player()}, with vanilla's own buttons and Customize Faction section;
 * the pump reads it back twice a second and sends it when it changed (the section edits the faction directly and
 * says nothing). Texts are rebuilt only when the session reports a change.
 *
 * <p>The host's Initialize World builds the world here; once a PC has the host's save, the pump leaves the generator
 * for the load ({@link MpWorldLoad}), as the map step leaves it for a rebuild.
 */
final class MpFactions implements MpFactionScreens {

	private static final double PICK_CHECK_SECONDS = 0.5;
	static final int SIDE_WIDTH = 420;
	private static final int ROW_GAP = 2;
	private static final String PICK_STATUS = "Pick your race, customize your faction and place your capital. Then press Ready; pressing it again lets you change them.";
	private static final String READY_STATUS = "Press Ready when your city is where you want it.";
	private static final CharSequence READY_INFO = "While you are ready your picks can't change. The host can initialize the world once every player is ready.";
	private static final String INITIALIZE_STATUS = "Every player is ready. Initialize World builds the world and starts every player's game; the picks can't change after it.";
	/** A living world's players (SOS-187), the host too (SOS-214): no location on the terrain. */
	private static final String SETTLE_LATER_STATUS = "Pick your race and customize your faction, then press Ready. Once the world is built, you pick where your city-state goes on its real map, with its kingdoms, borders and roads.";
	private static final String BUILD_STATUS = "Every player is ready. Build World builds the world; then every player, you too, picks their spot on it.";
	/** A co-op joiner (spec §5 Co-op): the host picks for the one city every player plays. */
	private static final String COOP_STATUS = "Co-op: the host picks the faction, its race and where the city goes, and places the landing party. You play that city together. Waiting for the host to initialize the world.";

	final WorldViewGenerator g;
	final SetupSession setup;
	private final WorldSetupAdapter game = new WorldSetupAdapter();
	private final MpCursors cursors;
	/** The location screen shows: the map is the players' shared view, with their cursors. */
	boolean onLocation;

	private int shownChanges = -1;
	private double sincePickCheck;
	private boolean leaving;
	private final GText[] rows = new GText[LobbySettings.MAX_PLAYERS];
	private int shownRows;
	private final GText status = new GText(UI.FONT().M, 256);
	/** Whether the faction had a name at the last check: the status line follows it. */
	private boolean named;
	/** Host: every player is ready and the world isn't built yet. */
	private boolean canInitialize;
	/** This PC's player can press Ready: the host holds their location and the world isn't built yet. */
	private boolean canReady;
	/** This PC's location as last placed, or NONE: kept here so a frame never rebuilds the table to read it. */
	private int ownX = FactionPick.NONE;
	private int ownY = FactionPick.NONE;

	/** The other players' locations and names as last shown, for the location screen's markers. */
	final int[] otherX = new int[LobbySettings.MAX_PLAYERS];
	final int[] otherY = new int[LobbySettings.MAX_PLAYERS];
	final GText[] otherNames = new GText[LobbySettings.MAX_PLAYERS];
	int others;
	/** Every player's capital on the map (owner, 2026-11-26). */
	private final MpSpotMarks marks = new MpSpotMarks();
	/** The host's vote for a new world, and every PC's answer (spec §5). */
	private final MpWorldVote worldVote;
	/** The map step's rebuild, where a passed vote for a new world goes. */
	private final CORE_STATE.Constructor rebuild;

	private MpFactions(WorldViewGenerator g, SetupSession setup, CORE_STATE.Constructor rebuild) {
		this.g = g;
		this.setup = setup;
		this.rebuild = rebuild;
		this.worldVote = new MpWorldVote(setup);
		this.cursors = new MpCursors(setup);
		MpMinimapCursors.show(cursors, new MinimapAdapter().setupMap(g.minimap), () -> onLocation && !leaving);
		for (int i = 0; i < rows.length; i++) {
			rows[i] = new GText(UI.FONT().M, 128).setMaxWidth(SIDE_WIDTH);
			rows[i].setMultipleLines(true);
			otherNames[i] = new GText(UI.FONT().S, FactionPick.MAX_NAME);
		}
	}

	/**
	 * From the map step's Next, once the map is confirmed: the race screen first, as vanilla. After a vote for a new world
	 * this PC's player takes on the picks it kept.
	 */
	static MpFactions open(WorldViewGenerator g, SetupSession setup, CORE_STATE.Constructor rebuild) {
		if (setup.factions() == null)
			throw new IllegalStateException("SOSGSGMP: the factions step before the map is confirmed");
		if (setup.keptPick() != null)
			new WorldSetupAdapter().wear(setup.keptPick());
		MpFactions f = new MpFactions(g, setup, rebuild);
		f.refresh();
		if (f.coopJoiner()) { // co-op: nothing to pick here, only the host's progress and Leave (spec §5 Co-op)
			f.showCentred(f.side(null, null), "Co-op");
			return f;
		}
		f.syncPick();
		MpFactionStage.race(f);
		return f;
	}

	/**
	 * Once per frame after the game's update: the session goes on, and the world goes to the load, even when no screen
	 * of this step is drawn. With the test autopilot (not null): names the faction, places the capital, initializes.
	 */
	void afterUpdate(MpAutopilot autopilot) {
		pump(0);
		if (leaving || autopilot == null || setup.factions() == null || coopJoiner())
			return; // a co-op joiner picks nothing
		autopilot.factions(setup, ownX != FactionPick.NONE || settlesLater(), (x, y) -> {
			placeAt(x, y);
			return ownX;
		}, () -> {
			if (settlesLater())
				MpFactionStage.customize(this); // a living world's player has no location here: Ready is on Customize
			else
				MpLocationStage.place(this);
		});
	}

	/**
	 * The side every screen shows: the players' rows, the status line, the screen's own buttons, and Leave. It pumps the
	 * session from its render, once per frame (the screens show exactly one of these at a time).
	 */
	@Override
	public GuiSection side(GButt.ButtPanel back, GButt.ButtPanel next) {
		GuiSection s = new GuiSection() {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				pump(ds);
				if (setup.factions() == null)
					return; // a vote for a new world passed: nothing to show until the map step
				if (onLocation && !leaving)
					marks.render(r, g.window, ownX, ownY);
				super.render(r, ds);
				if (onLocation && !leaving)
					cursors.render(r, g.window, sosgsgmp.session.Cursors.WORLD);
			}
		};
		s.add(new GHeader("players"), 0, 0);
		s.addDown(4, new RENDEROBJ.RenderImp(SIDE_WIDTH, listHeight()) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				int y = body.y1();
				for (int i = 0; i < shownRows && y + rows[i].height() <= body.y2(); i++) {
					rows[i].render(r, body.x1(), y);
					y += rows[i].height() + ROW_GAP;
				}
			}
		});
		s.addDown(12, new RENDEROBJ.RenderImp(SIDE_WIDTH, statusHeight()) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				COLOR.WHITE100.bind();
				UI.FONT().M.render(r, status, body.x1(), body.y1(), body.width(), 1.0);
				COLOR.unbind();
			}
		});
		if (coopJoiner()) {
			GuiSection none = new GuiSection();
			s.addDown(12, none);
			MpSetupLeave.addBottomRight(s, none, MpSetupLeave.button(setup, () -> leaving = true));
			return s;
		}
		GuiSection buttons = new GuiSection();
		if (back != null)
			buttons.addRightC(0, back);
		if (next != null)
			buttons.addRightC(16, next);
		if (next == null && setup.isHost() && !settlesLater()) // Place Capital: the host's vote for a new world (spec §5)
			s.addDown(12, locking(wrap(worldVote.button()), this::initialized));
		GuiSection row = new GuiSection();
		row.add(locking(buttons, this::locked));
		if (next == null)
			row.addRightC(16, locking(lastButtons(), this::initialized)); // they stay while this PC is ready
		s.addDown(12, row);
		// Leave stays: a transfer that never ends must not trap a player
		MpSetupLeave.addBottomRight(s, row, MpSetupLeave.button(setup, () -> leaving = true));
		return s;
	}

	/** Only on the last screen, once race, faction and location are picked: Ready, and the host's Initialize World. */
	private GuiSection lastButtons() {
		GuiSection s = new GuiSection();
		s.addRightC(0, new GButt.ButtPanel("ready") {
			@Override
			protected void clickA() {
				if (!setup.closed() && canReady)
					setup.ready(!setup.factions().ready());
			}

			@Override
			protected void renAction() {
				activeSet(canReady);
				selectedSet(!setup.closed() && setup.factions().ready());
			}
		}.hoverInfoSet(READY_INFO));
		if (setup.isHost()) {
			s.addRightC(16, new GButt.ButtPanel(setup.factions().living() ? "build world" : "initialize world") {
				@Override
				protected void clickA() {
					setup.initialize();
				}

				@Override
				protected void renAction() {
					activeSet(canInitialize);
				}
			});
		}
		return s;
	}

	/** The players' rows as wrapped now, with a line to spare for each as picks lengthen them, up to half the screen. */
	private int listHeight() {
		int h = 0;
		for (int i = 0; i < shownRows; i++)
			h += rows[i].height() + UI.FONT().M.height() + ROW_GAP;
		return Math.min(Math.max(h, UI.FONT().M.height()), C.HEIGHT() / 2);
	}

	/** Tall enough for the longest status line, with a line to spare for a reason sent by the host. */
	private static int statusHeight() {
		int h = Math.max(UI.FONT().M.getHeight(PICK_STATUS, SIDE_WIDTH), UI.FONT().M.getHeight(INITIALIZE_STATUS, SIDE_WIDTH));
		h = Math.max(h, UI.FONT().M.getHeight(SETTLE_LATER_STATUS, SIDE_WIDTH));
		h = Math.max(h, UI.FONT().M.getHeight(COOP_STATUS, SIDE_WIDTH));
		return h + UI.FONT().M.height();
	}

	/** A joining PC of a co-op lobby (spec §5 Co-op): it plays the host's city, so it picks nothing. */
	boolean coopJoiner() {
		return setup.coop() && !setup.isHost();
	}

	/** A living world's player, the host too (SOS-187, SOS-214): they settle on the built world, so this step places nothing. */
	boolean settlesLater() {
		return setup.factions().living();
	}

	/**
	 * From Ready, or from Initialize World until this PC leaves for the load, the picks can't change: every button but
	 * Leave is locked, and Ready and Initialize World until the world is built.
	 */
	boolean locked() {
		FactionStep f = setup.factions();
		return !setup.closed() && (f == null || f.initialized() || f.ready() || f.settling());
	}

	/** The world is built, or being built, or gone after a vote for a new world: nothing can change now. */
	boolean initialized() {
		FactionStep f = setup.factions();
		return !setup.closed() && (f == null || f.initialized());
	}

	/** {@code content}, greyed and taking no clicks while {@link #locked()}. */
	@Override
	public GuiSection locking(GuiSection content) {
		return locking(content, this::locked);
	}

	@Override
	public void showCentred(GuiSection content, CharSequence title) {
		g.reset();
		onLocation = false;
		g.dummy.add(content, title);
	}

	@Override
	public TitlesMode titles() {
		return setup.titlesToPick();
	}

	@Override
	public GButt.ButtPanel afterCustomize() {
		if (settlesLater())
			return null;
		return new GButt.ButtPanel("Pick Location") {
			@Override
			protected void clickA() {
				MpLocationStage.place(MpFactions.this);
			}
		};
	}

	/** {@code content}, greyed and taking no clicks while {@code lock} says so; for the hot-join's screens too. */
	private static GuiSection wrap(RENDEROBJ r) {
		GuiSection s = new GuiSection();
		s.add(r);
		return s;
	}

	static GuiSection locking(GuiSection content, BooleanSupplier lock) {
		GuiSection s = new GuiSection() {
			private boolean wasLocked;

			@Override
			public boolean click() {
				return !lock.getAsBoolean() && super.click();
			}

			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				boolean l = lock.getAsBoolean();
				if (l)
					activeSet(false); // vanilla's buttons grey themselves; the shade covers the rest (names, banner)
				else if (wasLocked)
					activeSet(true); // pressing Ready again gives them back
				wasLocked = l;
				super.render(r, ds);
				if (l) {
					OPACITY.O50.bind();
					COLOR.BLACK.render(r, body().x1(), body().x2(), body().y1(), body().y2());
					OPACITY.unbind();
				}
			}
		};
		s.add(content);
		return s;
	}

	/** Places this PC's location at world tile {@code x, y} (the capital's centre), with its current race and faction. */
	void placeAt(int x, int y) {
		if (setup.closed() || locked())
			return;
		FactionPick now = game.pick(x, y);
		if (now == null)
			return; // the status line asks for a name
		ownX = x;
		ownY = y;
		setup.pick(now);
	}

	/** This PC's location as last placed, or {@link FactionPick#NONE}. */
	int ownX() {
		return ownX;
	}

	int ownY() {
		return ownY;
	}

	private void pump(double ds) {
		if (leaving)
			return;
		setup.update();
		worldVote.frame(); // first: its result, and on the host the vote's end, may take the factions step away
		if (setup.factions() == null) { // a vote for a new world passed: the map step, once the host's build is here
			if (!setup.closed() && setup.step().pendingBuild() > 0) {
				leaving = true;
				CORE.setCurrentState(rebuild);
			}
			return;
		}
		byte[] world = setup.takeWorld();
		if (world != null) {
			leaving = true;
			CORE.setCurrentState(new MpWorldLoad(setup, world));
			return;
		}
		byte[] settle = setup.takeSettleWorld();
		if (settle != null) { // a living world (SOS-187): every PC loads the host's world and settles on it
			leaving = true;
			CORE.setCurrentState(new MpSettle(setup, settle, rebuild));
			return;
		}
		cursors.send(g.window, onLocation ? sosgsgmp.session.Cursors.WORLD : sosgsgmp.session.Cursors.OFF);
		sincePickCheck += ds;
		if (sincePickCheck >= PICK_CHECK_SECONDS) {
			sincePickCheck = 0;
			syncPick();
		}
		if (setup.changes() != shownChanges)
			refresh();
	}

	/** Sends this PC's picks when the game's differ from the last sent (the location as last placed). */
	private void syncPick() {
		if (setup.closed() || locked() || coopJoiner())
			return;
		FactionPick now = game.pick(ownX, ownY);
		if ((now != null) != named)
			refresh();
		if (now != null && !now.equals(setup.factions().ownPick()))
			setup.pick(now);
	}

	private void refresh() {
		shownChanges = setup.changes();
		canInitialize = !setup.closed() && setup.isHost() && (setup.factions().canInitialize() || setup.factions().canBuildForSettling());
		canReady = !setup.closed() && setup.factions().canReady();
		named = game.pick(FactionPick.NONE, FactionPick.NONE) != null;
		FactionStep f = setup.factions();
		List<FactionStep.PlayerPick> table = f.table();
		FactionStep.PlayerPick mine = find(table, setup.localPlayerId());
		FactionPick own = f.ownPick();
		// The host cleared this PC's location as sent: its table holds the same picks without it, and says why.
		boolean refused = own != null && mine != null && mine.refused() != null && mine.pick().equals(own.at(FactionPick.NONE, FactionPick.NONE));
		ownX = own == null || refused ? FactionPick.NONE : own.x();
		ownY = own == null || refused ? FactionPick.NONE : own.y();
		List<LobbyPlayer> players = setup.players();
		shownRows = Math.min(players.size(), rows.length);
		others = 0;
		marks.clear();
		marks.own(FACTIONS.player().name, FACTIONS.player().banner());
		for (int i = 0; i < shownRows; i++) {
			LobbyPlayer p = players.get(i);
			GText row = rows[i].clear();
			row.color(GCOLOR.T().NORMAL);
			row.add(p.name());
			if (p.host())
				row.add(" (host)");
			if (p.id() == setup.localPlayerId())
				row.add(" (you)");
			FactionStep.PlayerPick pick = find(table, p.id());
			if (pick == null) {
				row.add(f.coop() ? ": plays the host's city" : ": picking");
				continue;
			}
			FactionPick fp = pick.pick();
			row.add(": ").add(fp.name()).add(", ").add(raceName(fp.race()));
			if (fp.hasLocation()) {
				row.add(", at ").add(fp.x()).add(',').add(fp.y());
				if (pick.ready())
					row.add(", ready");
				row.color(GCOLOR.T().IGOOD);
				if (p.id() != setup.localPlayerId()) {
					otherX[others] = fp.x();
					otherY[others] = fp.y();
					otherNames[others].clear().add(fp.name());
					others++;
					marks.add(fp);
				}
			} else if (pick.refused() != null) {
				row.add(", location refused");
				row.color(GCOLOR.T().IBAD);
			} else if (f.living()) {
				row.add(", settles on the built world");
				if (pick.ready()) {
					row.add(", ready");
					row.color(GCOLOR.T().IGOOD);
				}
			} else {
				row.add(", no location");
			}
		}
		for (int i = 0; i < shownRows; i++)
			rows[i].adjustWidth(); // wraps the row at SIDE_WIDTH

		status.clear();
		if (setup.closed())
			status.add(setup.closedReason());
		else if (f.initialized())
			status.add(setup.isHost() ? "Sending the world to every player." : "The host built the world; getting it.");
		else if (f.settling())
			status.add(setup.isHost() ? "Sending the world to every player." : "The host built the world; getting it to settle on.");
		else if (coopJoiner())
			status.add(COOP_STATUS);
		else if (!named)
			status.add("Your faction needs a name.");
		else if (mine != null && mine.refused() != null)
			status.add("Your location was refused: ").add(mine.refused()).add(". Pick another.");
		else if (settlesLater() && !f.ready())
			status.add(SETTLE_LATER_STATUS);
		else if (!settlesLater() && (mine == null || !mine.pick().hasLocation()))
			status.add(PICK_STATUS);
		else if (!f.ready())
			status.add(READY_STATUS);
		else if (setup.isHost() && f.canInitialize())
			status.add(INITIALIZE_STATUS);
		else if (setup.isHost() && f.canBuildForSettling())
			status.add(BUILD_STATUS);
		else if (!setup.isHost() && allReady(table, players))
			status.add(f.living() ? "Every player is ready. Waiting for the host to build the world." : "Every player is ready. Waiting for the host to initialize the world.");
		else
			status.add("Waiting for every player to be ready.");
	}

	private static boolean allReady(List<FactionStep.PlayerPick> table, List<LobbyPlayer> players) {
		for (LobbyPlayer p : players) {
			FactionStep.PlayerPick pick = find(table, p.id());
			if (pick == null || !pick.ready())
				return false;
		}
		return true;
	}

	private static FactionStep.PlayerPick find(List<FactionStep.PlayerPick> table, int playerId) {
		for (FactionStep.PlayerPick p : table)
			if (p.playerId() == playerId)
				return p;
		return null;
	}

	/** The race's name in this game, or its key when this game doesn't have it. */
	private static CharSequence raceName(String key) {
		for (Race r : RACES.all())
			if (r.key.equals(key))
				return r.info.name;
		return key;
	}
}
