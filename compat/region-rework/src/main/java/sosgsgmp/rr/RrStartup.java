package sosgsgmp.rr;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import game.VERSION;
import snake2d.CORE;
import snake2d.Errors;
import snake2d.LOG;

/**
 * SOS GSG MP: Region rework's start-up check (ADR region-rework-compat). When the game lists the scripts it loads and
 * initialises every class of each script jar, in jar order, before any game is made; this class is the compat jar's
 * first (the build checks it), so its initialiser runs before any other class of the jar is used. It checks the game
 * build, that SOSDET and SOS GSG MP are there, that every class of the jar was loaded from the jar (the compat is listed
 * first) and that what the compat uses of SOSDET and SOS GSG MP exists; on a problem it stops the game with the game's
 * own notice, as SOS GSG MP's hook M11 does for a missing engine. It keeps no state.
 */
public final class RrStartup {

	private static final String NEEDS = "sosgsgmp/rr/needs.txt";

	static {
		String problem = problem();
		if (problem != null)
			stop(problem);
	}

	private RrStartup() {
	}

	private static String problem() {
		ClassLoader loader = RrStartup.class.getClassLoader();
		Path own = ownJar();
		if (own == null)
			return null; // not run from a jar: a developer's classpath, nothing to check
		String ownLocation = own.toUri().toString();
		List<String> classes = new ArrayList<>();
		List<String> needs = new ArrayList<>();
		try (JarFile jar = new JarFile(own.toFile())) {
			for (JarEntry entry : Collections.list(jar.entries())) {
				String name = entry.getName();
				if (name.endsWith(".class"))
					classes.add(name.substring(0, name.length() - ".class".length()).replace('/', '.'));
			}
			JarEntry entry = jar.getJarEntry(NEEDS);
			if (entry != null) {
				try (InputStream in = jar.getInputStream(entry)) {
					needs.addAll(List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")));
				}
			}
		} catch (IOException e) {
			return "SOS GSG MP: Region rework can't read its own jar " + own + ": " + e;
		}
		boolean engine = present("sosdet.Sosdet", loader);
		boolean mod = present("menu.MpPlayers", loader);
		List<RrChecks.Origin> origins = new ArrayList<>();
		if (engine && mod) {
			for (String name : classes)
				origins.add(origin(name, loader));
		}
		List<String> missing = engine && mod ? RrApi.missing(needs, loader) : List.of();
		return RrChecks.problem(VERSION.VERSION_STRING, engine, mod, ownLocation, origins, missing);
	}

	private static Path ownJar() {
		CodeSource source = RrStartup.class.getProtectionDomain().getCodeSource();
		if (source == null || source.getLocation() == null)
			return null;
		try {
			Path path = Path.of(source.getLocation().toURI());
			return Files.isRegularFile(path) && path.toString().endsWith(".jar") ? path : null;
		} catch (URISyntaxException | IllegalArgumentException e) {
			LOG.err("SOSGSGMP-RR: no start-up check, the jar's location is unreadable: " + source.getLocation());
			return null;
		}
	}

	private static boolean present(String name, ClassLoader loader) {
		try {
			Class.forName(name, false, loader);
			return true;
		} catch (ClassNotFoundException | LinkageError e) {
			return false;
		}
	}

	private static RrChecks.Origin origin(String name, ClassLoader loader) {
		try {
			CodeSource source = Class.forName(name, false, loader).getProtectionDomain().getCodeSource();
			URL location = source == null ? null : source.getLocation();
			return new RrChecks.Origin(name, location == null ? "the game itself" : Path.of(location.toURI()).toUri().toString(), null);
		} catch (ClassNotFoundException | LinkageError | URISyntaxException | IllegalArgumentException e) {
			return new RrChecks.Origin(name, null, e.toString());
		}
	}

	/**
	 * Stops the game with the notice, the way the game stops on its own errors: {@link CORE#annihilate} keeps the error
	 * for the notice and ends the main loop. Thrown from a class initialiser the error would arrive wrapped, and the game
	 * would show an "Unexpected Problems" report instead; so on the updater thread, which lists the scripts, this thread
	 * waits for the game to close, and nothing after it can replace the notice. On the GL thread the game's handler
	 * shows the kept error first.
	 */
	private static void stop(String message) {
		LOG.err(message);
		Errors.GameError error = new Errors.GameError(message);
		try {
			CORE.annihilate(error);
		} catch (NullPointerException e) {
			throw error; // no game loop yet: nothing would show a kept error
		}
		if (CORE.isGLThread())
			throw error;
		while (true) {
			try {
				Thread.sleep(1000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw error;
			}
		}
	}
}
