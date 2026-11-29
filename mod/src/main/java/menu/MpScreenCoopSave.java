package menu;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import game.VERSION;
import game.save.SaveFile;
import init.sprite.UI.UI;
import menu.GUI.COLORS;
import snake2d.SPRITE_RENDERER;
import snake2d.util.color.COLOR;
import snake2d.util.gui.GuiSection;
import snake2d.util.gui.clickable.CLICKABLE;
import snake2d.util.gui.clickable.Scrollable;
import snake2d.util.gui.renderable.RENDEROBJ;
import util.gui.misc.GText;
import util.gui.table.GScrollable;
import view.menu.MenuScreen;

/**
 * SOSGSGMP: Create Lobby's co-op from a save (spec §5 Co-op): the game's own saves, newest first, in a list that scrolls
 * as Load Saved Lobby's does. The host picks one and opens a co-op lobby over IP or Steam with Create Lobby's name,
 * port, player limit and difficulty; anyone can join, and at the start every PC loads the picked save, its city
 * standing as it was saved.
 */
final class MpScreenCoopSave extends GUI.Shadower implements SC {

	private static final int ROWS = 12;
	private static final int ROW_WIDTH = 900;

	private final MpMenu mp;
	private final List<SaveFile> saves = new ArrayList<>();
	private final List<GText> lines = new ArrayList<>();
	private final GScrollable list;
	private int selected = -1;
	private final GText note = new GText(UI.FONT().M, 256);
	private final GText error = new GText(UI.FONT().M, 512);

	MpScreenCoopSave(MpMenu mp) {
		this.mp = mp;
		MenuScreen screen = new MenuScreen("co-op from a save", GUI.labelColor) {
			@Override
			protected void back() {
				mp.menu.switchScreen(mp.create);
			}
		};
		screen.addButt(new MenuScreen.ScreenButton("host (IP)") {
			@Override
			protected void clickA() {
				host(false);
			}

			@Override
			protected void renAction() {
				activeSet(selected >= 0);
			}
		});
		screen.addButt(new MenuScreen.ScreenButton("host Steam lobby") {
			@Override
			protected void clickA() {
				host(true);
			}

			@Override
			protected void renAction() {
				activeSet(selected >= 0);
			}
		});
		add(screen);

		Scrollable.ScrollRow[] rows = new Scrollable.ScrollRow[ROWS];
		for (int i = 0; i < ROWS; i++)
			rows[i] = new Row(UI.FONT().M.height() + 10);
		list = new GScrollable(rows) {
			@Override
			public int nrOFEntries() {
				return saves.size();
			}
		};
		GuiSection section = new GuiSection();
		section.add(list.getView());
		section.addDown(16, new RENDEROBJ.RenderImp(900, UI.FONT().M.height() * 5) {
			@Override
			public void render(SPRITE_RENDERER r, float ds) {
				COLOR.WHITE100.bind();
				UI.FONT().M.render(r, note, body.x1(), body.y1(), body.width(), 1.0);
				COLOR.unbind();
				error.render(r, body.x1(), body.y1() + UI.FONT().M.height() * 3);
			}
		});
		error.color(COLORS.error);
		section.body().centerIn(MenuScreen.inner);
		add(section);
	}

	/** A row of the list, showing the save {@link Scrollable} gives it as the list scrolls. */
	private final class Row extends CLICKABLE.ClickableAbs implements Scrollable.ScrollRow {

		private int index = -1;

		Row(int height) {
			super(ROW_WIDTH, height);
		}

		@Override
		public void init(int index) {
			this.index = index;
		}

		@Override
		protected void render(SPRITE_RENDERER r, float ds, boolean isActive, boolean isSelected, boolean isHovered) {
			if (index < 0 || index >= saves.size())
				return;
			if (isSelected)
				COLOR.WHITE100.renderFrame(r, body, -3, 2);
			else if (isHovered && isActive)
				COLOR.WHITE50.renderFrame(r, body, -3, 1);
			lines.get(index).renderCY(r, body.x1() + 8, body.cY());
		}

		@Override
		protected void clickA() {
			selected = index;
			error.clear();
		}

		@Override
		protected void renAction() {
			activeSet(index >= 0 && index < saves.size());
			selectedSet(index >= 0 && selected == index);
		}
	}

	/** Lists the game's saves again, as the screen opens. */
	void open() {
		saves.clear();
		lines.clear();
		selected = -1;
		error.clear();
		for (SaveFile f : SaveFile.list())
			saves.add(f);
		list.set(0);
		for (SaveFile f : saves) {
			GText line = new GText(UI.FONT().M, 160);
			lines.add(line);
			line.add(f.name).add(", ").add(f.pop).add(" people, ").add(f.ago).add(" ago");
			if (VERSION.versionMajor(f.version) != VERSION.VERSION_MAJOR)
				line.add("  (another game version: it may not load)");
			line.color(COLOR.WHITE100);
			line.setMaxWidth(ROW_WIDTH - 24).setMultipleLines(false);
		}
		note.clear();
		if (saves.isEmpty())
			note.add("The game has no saves yet: save a game in single player first.");
		else
			note.add("You host as ").add(mp.prefs.name).add(", on port ").add(mp.prefs.port).add(" over IP, for up to ")
					.add(mp.prefs.maxPlayers).add(" players (set on Create Lobby). Anyone can join. At the start your PC sends the"
							+ " save to every player, and every player then plays its city together.");
	}

	/** Host (IP) or Host Steam lobby: the picked save's co-op lobby opens; false when it can't, with why shown. */
	boolean host(boolean steam) {
		if (selected < 0)
			return false;
		SaveFile f = saves.get(selected);
		try {
			MpCoopSave.ofGameSave(mp, f.path, f.name).host(mp, steam);
			return true;
		} catch (IOException e) {
			error.clear().add("Can't host ").add(f.name).add(": ").add(String.valueOf(e.getMessage()));
			return false;
		}
	}

	@Override
	public boolean back(Menu menu) {
		menu.switchScreen(mp.create);
		return true;
	}
}
