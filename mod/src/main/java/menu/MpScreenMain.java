package menu;

import java.util.List;

import snake2d.util.color.COLOR;
import snake2d.util.gui.GuiSection;
import snake2d.util.gui.clickable.CLICKABLE;
import snake2d.util.gui.renderable.RENDEROBJ;
import view.menu.MenuScreen;

/** SOSGSGMP: Multiplayer: create, load (a campaign save, SOS-64) or join a lobby (spec §5, lobby step 1). */
final class MpScreenMain extends GUI.Shadower implements SC {

	MpScreenMain(MpMenu mp) {
		MenuScreen screen = new MenuScreen("multiplayer", GUI.labelColor) {
			@Override
			protected void back() {
				mp.menu.switchScreen(mp.menu.main);
			}
		};
		add(screen);

		GuiSection col = new GuiSection();
		CLICKABLE b = GUI.getNavButt("create lobby");
		b.clickActionSet(() -> mp.menu.switchScreen(mp.create));
		col.addDown(0, b);

		b = GUI.getNavButt("load saved lobby");
		b.clickActionSet(mp::openResume);
		col.addDown(8, b);

		b = GUI.getNavButt("join by IP");
		b.clickActionSet(() -> mp.menu.switchScreen(mp.join));
		col.addDown(8, b);

		b = GUI.getNavButt("join through Steam");
		b.clickActionSet(mp::openSteamJoin);
		col.addDown(8, b);

		col.addDown(32, MpMenu.note("Load Saved Lobby resumes a campaign the host saved from the multiplayer panel."));
		// spec §5, item 6: a mod known not to work in multiplayer keeps this PC out, and the screen says why
		List<String> refused = mp.builds.files().refused();
		if (!refused.isEmpty()) {
			for (RENDEROBJ o : col.elements())
				if (o instanceof CLICKABLE c)
					c.activeSet(false);
			for (String line : refused) {
				RENDEROBJ.Sprite n = new RENDEROBJ.Sprite(GUI.getSmallText(line));
				n.setColor(COLOR.RED200);
				col.addDown(8, n);
			}
		}

		col.body().centerIn(MenuScreen.inner);
		add(col);
	}

	@Override
	public boolean back(Menu menu) {
		menu.switchScreen(menu.main);
		return true;
	}
}
