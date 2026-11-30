package sosgsgmp.game;

import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.lwjgl.glfw.GLFW;

import snake2d.CORE;
import snake2d.GraphicContext;

/**
 * SOSGSGMP: the game window's state for the playtest log (session N3, 2026-11-29: a joining PC's game vanished with no
 * line, and nothing said whether its window had lost focus, been minimised or asked to close): focused, minimised
 * (iconified) and whether a close was asked (the window's X, Alt+F4). The window's handle is
 * {@code GraphicContext.getWindow()}, package-private, reached once by reflection; without it only focus is known.
 * A look is a few GLFW queries, made by the caller a few times a second at most. Game thread only.
 */
public final class WindowWatch {

    /** A bit of {@link #state()}. */
    public static final int FOCUSED = 1, ICONIFIED = 2, CLOSE_ASKED = 4;

    private final Method window;
    /** Why the handle can't be had, or null. */
    private final String missing;

    public WindowWatch() {
        Method m = null;
        String why = null;
        try {
            m = GraphicContext.class.getDeclaredMethod("getWindow");
            m.setAccessible(true);
        } catch (NoSuchMethodException | SecurityException | InaccessibleObjectException e) {
            why = "snake2d.GraphicContext.getWindow() isn't reachable (Songs of Syx V71): " + e;
        }
        window = m;
        missing = why;
    }

    /** Why only focus is watched, or null when the whole state is. */
    public String missing() {
        return missing;
    }

    /** The window's state now: {@link #FOCUSED}, {@link #ICONIFIED}, {@link #CLOSE_ASKED} as bits. */
    public int state() {
        GraphicContext g = CORE.getGraphics();
        if (g == null)
            return 0;
        int s = g.focused() ? FOCUSED : 0;
        long w = handle(g);
        if (w == 0)
            return s;
        if (GLFW.glfwGetWindowAttrib(w, GLFW.GLFW_ICONIFIED) == GLFW.GLFW_TRUE)
            s |= ICONIFIED;
        if (GLFW.glfwWindowShouldClose(w))
            s |= CLOSE_ASKED;
        return s;
    }

    private long handle(GraphicContext g) {
        if (window == null)
            return 0;
        try {
            return (long) window.invoke(g);
        } catch (IllegalAccessException | InvocationTargetException e) {
            return 0; // the state without the handle: focus only
        }
    }

    /** The state as words for the log. */
    public static String describe(int state) {
        return ((state & FOCUSED) != 0 ? "focused" : "not focused") + ((state & ICONIFIED) != 0 ? ", minimised" : "")
                + ((state & CLOSE_ASKED) != 0 ? ", its close asked (the window's X or Alt+F4)" : "");
    }
}
