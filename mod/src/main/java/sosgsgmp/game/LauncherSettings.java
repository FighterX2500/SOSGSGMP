package sosgsgmp.game;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;

import org.lwjgl.glfw.GLFW;

import init.settings.S;
import launcher.LSettings;
import snake2d.CORE;
import snake2d.LOG;

/**
 * SOSGSGMP: the launcher's settings a multiplayer game overrides on this PC, without changing the launcher's file.
 * Spec §4: no debug mode or cheats. The launcher's developer and debug options add the developer tools (the debug
 * panel, a station's Accept, a subject's grow up, the admin's "++"...), which write the simulation with no command, and
 * change game rules in about 20 simulation files ({@code AIManager}, {@code PBuyerRes}, {@code Humanoid}...), so a PC
 * with them on plays another game. {@code S.developer} and {@code S.debug} are final instance fields set once from the
 * launcher's file and read everywhere, so they are written here by reflection.
 * <p>
 * The window doesn't minimise when another application takes the focus: with the launcher's Iconify option (on by
 * default) a borderless or fullscreen game minimised at every click elsewhere, and a minimised PC holds back every
 * PC's game. GLFW's auto-iconify attribute can be set on the open window, so no game code changes. Game thread only.
 */
public final class LauncherSettings {

    private LauncherSettings() {
    }

    /**
     * The multiplayer screens open: developer and debug mode off. Before any multiplayer game is built, since most
     * developer buttons are added when a view is built.
     */
    public static void multiplayer() {
        S s = S.get();
        if (s.developer || s.debug)
            LOG.ln("SOSGSGMP: developer and debug mode are off in multiplayer (spec §4); the launcher's setting is kept");
        set(Handles.DEVELOPER, s, false);
        set(Handles.DEBUG, s, false);
        autoIconify(false);
    }

    /** The main menu is built again, with no game: the launcher's own values come back for single player. */
    public static void restore() {
        S s = S.get();
        LSettings launcher = (LSettings) read(Handles.SETTINGS, s);
        set(Handles.DEVELOPER, s, launcher.developer.get() == 1);
        set(Handles.DEBUG, s, launcher.debug.get() == 1);
        autoIconify(launcher.winIconi.get() == 1);
    }

    /** GLFW's auto-iconify on the game's window, set on the GL thread, which owns the window and its context. */
    private static void autoIconify(boolean on) {
        new CORE.GlJob() {
            @Override
            protected void doJob() {
                long window = GLFW.glfwGetCurrentContext();
                if (window == 0) {
                    LOG.err("SOSGSGMP: no game window to set auto-iconify on");
                    return;
                }
                GLFW.glfwSetWindowAttrib(window, GLFW.GLFW_AUTO_ICONIFY, on ? GLFW.GLFW_TRUE : GLFW.GLFW_FALSE);
            }
        }.perform();
    }

    private static void set(Field f, Object o, boolean value) {
        try {
            f.setBoolean(o, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("SOSGSGMP: can't write " + f + " (Songs of Syx V71)", e);
        }
    }

    private static Object read(Field f, Object o) {
        try {
            return f.get(o);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("SOSGSGMP: can't read " + f + " (Songs of Syx V71)", e);
        }
    }

    /** Resolved once, on first use. */
    private static final class Handles {
        static final Field DEVELOPER = field(S.class, "developer");
        static final Field DEBUG = field(S.class, "debug");
        static final Field SETTINGS = field(S.class, "settings");

        private static Field field(Class<?> c, String name) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException | SecurityException | InaccessibleObjectException e) {
                throw new IllegalStateException("SOSGSGMP: can't reach " + c.getName() + "." + name + " (Songs of Syx V71)", e);
            }
        }
    }
}
