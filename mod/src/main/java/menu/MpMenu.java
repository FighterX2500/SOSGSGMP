package menu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.function.IntConsumer;

import init.paths.PATHS;
import init.paths.PATHS.ResFolder;
import init.sprite.UI.UI;
import menu.GUI.COLORS;
import snake2d.LOG;
import snake2d.SPRITE_RENDERER;
import snake2d.util.color.COLOR;
import snake2d.util.file.Json;
import snake2d.util.gui.GuiSection;
import snake2d.util.gui.clickable.CLICKABLE;
import snake2d.util.gui.renderable.RENDEROBJ;
import snake2d.util.misc.ACTION;
import snake2d.util.sprite.SPRITE;
import sosgsgmp.campaign.DataLayout;
import sosgsgmp.game.DataFolders;
import sosgsgmp.lobby.Builds;
import sosgsgmp.lobby.LobbyPrefs;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.net.SteamNode;
import sosgsgmp.session.LobbySession;
import util.info.INFO;

/**
 * SOSGSGMP: the multiplayer screens of the main menu (SOS-49). Hook M1 in ScMain adds the button
 * {@link #button(Menu)} returns; everything else lives here, in the game's package because the menu's screen
 * interface SC is package-private. One instance per Menu, made on the first click (or a Steam invite, SOS-103), so no state outlives the menu.
 */
final class MpMenu {

	final Menu menu;
	final LobbyPrefs prefs;
	final Builds builds = MpBuilds.local();
	final Modes modes;
	final MpScreenMain main;
	final MpScreenCreate create;
	final MpScreenJoin join;
	final MpScreenSteamJoin steamJoin;
	final MpScreenResume resume;
	final MpScreenLobby lobby;
	/** The main menu's watch for a friend's accepted Steam invite (SOS-103). */
	final MpInviteWatch invites;
	/** Test tooling: the autopilot, or null in play. */
	final MpAutopilot autopilot = MpAutopilot.fromEnv();
	/** Test tooling (decision D2): SOSGSGMP_DEVTOOLS as this PC's environment has it, read once. */
	private final String devToolsValue = System.getenv(LobbySettings.DEVTOOLS_VARIABLE);
	/** The lobbies this PC hosts have developer tools. */
	final boolean devTools = LobbySettings.parseDevTools(devToolsValue);
	/** Why SOSGSGMP_DEVTOOLS is ignored, shown in the lobby this PC hosts; null when it isn't. */
	final String devToolsProblem = LobbySettings.devToolsProblem(devToolsValue);
	private final Path prefsFile;

	/**
	 * The Multiplayer button of the main menu (hook M1). It is rendered every frame the main menu shows, so it also
	 * keeps the Steam invite watch going there (SOS-103); the test autopilot drives the menu from it instead.
	 */
	static CLICKABLE button(Menu menu) {
		moveOldData();
		CLICKABLE b = GUI.getNavButt("multiplayer");
		MpInviteWatch invites = new MpInviteWatch();
		MpMenu[] mp = new MpMenu[1];
		b.clickActionSet(new ACTION() {

			@Override
			public void exe() {
				if (mp[0] == null)
					mp[0] = new MpMenu(menu, invites);
				menu.switchScreen(mp[0].main);
			}
		});
		MpAutopilot autopilot = MpAutopilot.fromEnv();
		return new GuiSection(b) {

			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				super.render(r, ds);
				if (mp[0] == null && autopilot != null)
					mp[0] = new MpMenu(menu, invites);
				if (autopilot != null) {
					// Test tooling (MpAutopilot): the button opens the lobby by itself, and the autopilot runs its own Steam
					mp[0].autopilot.menu(mp[0]); // the menu's own autopilot, which the lobby screen also drives
					return;
				}
				long lobby = invites.frame();
				if (lobby == 0)
					return;
				if (mp[0] == null)
					mp[0] = new MpMenu(menu, invites);
				mp[0].joinInvite(lobby);
			}
		};
	}

	/**
	 * Moves an older version's files into {@code songsofsyx\sosgsgmp}, once (SOS-155); a later start retries what
	 * couldn't move, which every lookup still finds where it was.
	 */
	private static void moveOldData() {
		DataLayout.Migration m;
		try {
			m = DataFolders.layout().migrate();
		} catch (UncheckedIOException e) {
			// a folder that can't be listed: the main menu still opens, and the lookups read both places
			LOG.err("SOSGSGMP: moving an older version's files stopped: " + e.getMessage() + ": " + e.getCause());
			return;
		}
		if (m.moved() > 0 || m.done())
			LOG.ln("SOSGSGMP: moved " + m.moved() + " of an older version's files and folders into sosgsgmp" + (m.done() ? ", all done" : ""));
		for (String left : m.left())
			LOG.err("SOSGSGMP: stays in the old place for now: " + left);
		for (String note : m.notes())
			LOG.ln("SOSGSGMP: " + note);
	}

	private MpMenu(Menu menu, MpInviteWatch invites) {
		this.menu = menu;
		this.invites = invites;
		if (devToolsProblem != null)
			LOG.ln("SOSGSGMP: " + devToolsProblem);
		DataLayout layout = DataFolders.layout();
		prefsFile = layout.lobbyPrefs();
		prefs = loadPrefs(layout.lobbyPrefsToRead()); // an older version's file until it moves; saved to the new one (SOS-155)
		if (prefs.keyIsNew)
			savePrefs(); // a joining PC may never press a button that saves: its key must outlive this game (SOS-64)
		modes = new Modes(menu);
		main = new MpScreenMain(this);
		create = new MpScreenCreate(this);
		join = new MpScreenJoin(this);
		steamJoin = new MpScreenSteamJoin(this);
		resume = new MpScreenResume(this);
		lobby = new MpScreenLobby(this);
		// SOS-238: these screens hear invites too; Join through Steam hears them itself, and a lobby has its own Steam
		for (GuiSection screen : new GuiSection[] { main, create, join, resume })
			screen.add(inviteEar(), screen.body().x1(), screen.body().y1());
	}

	/**
	 * Draws nothing: while its screen draws, the main menu's Steam invite watch goes on (SOS-238), and an invite or Join
	 * Game accepted in Steam joins that lobby, as on the main menu (SOS-103).
	 */
	private RENDEROBJ inviteEar() {
		return new RENDEROBJ.RenderImp(0, 0) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				long lobby = invites.frame();
				if (lobby != 0)
					joinInvite(lobby);
			}
		};
	}

	/** An invite accepted in Steam: Join through Steam joins its lobby with the watch's node and opens the lobby screen. */
	private void joinInvite(long lobby) {
		if (refused())
			return;
		steamJoin.joinInvite(invites.take(), lobby);
	}

	/**
	 * True when a mod known not to work in multiplayer is enabled (spec §5, item 6): the Multiplayer screen opens instead,
	 * where its buttons are greyed and the reasons show.
	 */
	private boolean refused() {
		if (builds.files().refused().isEmpty())
			return false;
		LOG.ln("SOSGSGMP: refused, a mod known not to work in multiplayer: " + builds.files().refused());
		menu.switchScreen(main);
		return true;
	}

	private static LobbyPrefs loadPrefs(Path file) {
		try {
			LobbyPrefs p = LobbyPrefs.load(file);
			if (!p.damaged.isEmpty())
				LOG.err("SOSGSGMP: " + file + " has settings that can't be read, now at their defaults: " + p.damaged
						+ "; the file as it was: " + keepDamaged(file));
			return p;
		} catch (IOException e) {
			LOG.err("SOSGSGMP: can't read " + file + ", using defaults: " + e);
			LobbyPrefs p = LobbyPrefs.defaults();
			p.keyIsNew = false; // not saved at once: the file may only be locked now, and it holds who this player is
			return p;
		}
	}

	void savePrefs() {
		savePrefs(prefs, prefsFile);
	}

	/** Remembers the host's map size. Holds only the prefs and their file, not the menu, so it can outlive the menu. */
	IntConsumer mapSizeMemory() {
		LobbyPrefs p = prefs;
		Path file = prefsFile;
		return size -> {
			p.mapSize = size;
			savePrefs(p, file);
		};
	}

	/** The damaged file's copy for the log; without one, the settings that could be read still stand. */
	private static String keepDamaged(Path file) {
		try {
			return LobbyPrefs.keepDamaged(file).toString();
		} catch (IOException e) {
			return "not kept (" + e + ")";
		}
	}

	private static void savePrefs(LobbyPrefs prefs, Path file) {
		try {
			prefs.save(file);
			prefs.keyIsNew = false;
		} catch (IOException e) {
			LOG.err("SOSGSGMP: can't save " + file + ": " + e.getMessage());
		}
	}

	/** Opens the lobby screen; {@code steam} is the host's Steam lobby (for invites), or null. */
	void openLobby(LobbySession session, SteamNode steam) {
		if (refused()) {
			session.leave();
			return;
		}
		lobby.open(session, steam, MpLobbyLog.open(session, prefs.name, builds));
		menu.switchScreen(lobby);
	}

	/** Load Saved Lobby: this PC's campaign saves, listed afresh (SOS-64). */
	void openResume() {
		resume.open();
		menu.switchScreen(resume);
	}

	void openSteamJoin() {
		steamJoin.open(invites.take());
		menu.switchScreen(steamJoin);
	}

	/** A label of fixed width followed by a field, for the forms. */
	static GuiSection row(CharSequence label, RENDEROBJ field) {
		GuiSection row = new GuiSection();
		SPRITE text = UI.FONT().H2.getText(label);
		row.add(new RENDEROBJ.RenderImp(220, field.body().height()) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				COLORS.label.bind();
				text.renderCY(r, body.x1(), body.cY());
				COLOR.unbind();
			}
		});
		row.addRightC(8, field);
		return row;
	}

	/** A line of small label-coloured text. */
	static RENDEROBJ note(CharSequence text) {
		RENDEROBJ.Sprite n = new RENDEROBJ.Sprite(GUI.getSmallText(text));
		n.setColor(COLORS.label);
		return n;
	}

	/** The game's difficulty modes (the player/mode folder), as the random game screen lists them. */
	static final class Modes {

		final String[] keys;
		final CharSequence[] names;
		/** Each mode's description, as the random game screen shows it on hover. */
		final CharSequence[] descs;
		final SPRITE[] icons;

		private Modes(Menu menu) {
			ResFolder path = PATHS.PLAYER().folder("mode");
			keys = path.init.getFiles();
			names = new CharSequence[keys.length];
			descs = new CharSequence[keys.length];
			icons = new SPRITE[keys.length];
			for (int i = 0; i < keys.length; i++) {
				INFO info = new INFO(new Json(path.text.gets(keys[i])));
				names[i] = info.name;
				descs[i] = info.desc;
				icons[i] = menu.res.s().modeIcons[new Json(path.init.gets(keys[i])).i("ICON_I")];
			}
		}

		/** Index of a mode key, or 0 (the first mode) if this game has no such mode. */
		int index(String key) {
			for (int i = 0; i < keys.length; i++)
				if (keys[i].equals(key))
					return i;
			return 0;
		}

		/** A mode's name, or its key if this game has no such mode (a host with other mods). */
		CharSequence name(String key) {
			for (int i = 0; i < keys.length; i++)
				if (keys[i].equals(key))
					return names[i];
			return key;
		}
	}
}
