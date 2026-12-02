package menu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;

import sosgsgmp.campaign.DataLayout;
import sosgsgmp.game.DataFolders;
import sosgsgmp.lobby.LobbyPrefs;
import sosgsgmp.log.RecorderStream;
import sosgsgmp.net.Message;
import sosgsgmp.report.CrashCopies;
import sosgsgmp.report.HsErr;
import sosgsgmp.report.ReportOutbox;
import sosgsgmp.report.ReportStore;
import sosgsgmp.session.SetupSession;

/**
 * SOSGSGMP: reports (SOS-133). A joining PC sends the host, in the background, its playtest log and Steam log as they
 * grow, the game's crash files and the JVM's {@code hs_err} files (SOS-246) of the last week it hasn't sent before, and
 * each campaign save with its record. The host keeps the saves in {@code %APPDATA%/songsofsyx/sosgsgmp/reports} and
 * everything else in {@code sosgsgmp/logs} (SOS-155), a folder per campaign and per player in each. {@code reports=false}
 * in a PC's lobby settings stops its sending.
 *
 * <p>A joining PC's last session whose game ended without the session's end (it died, session N3 of 2026-11-29) goes
 * too: its log from the start (the host keeps only what it lacks), its Steam log and the recorder's copy this Host or
 * Join made of it. At a clean end of the session (its last save, a co-op player's leave) everything still waiting goes
 * at once, ahead of the message that ends it ({@link #flush}), so the host has the last lines and saves before it closes.
 */
final class MpReports {

	/** Crash files older than this aren't sent: they belong to games long gone. */
	private static final long CRASH_AGE_MS = CrashCopies.AGE_MS;
	/** At most this much goes at once at the session's clean end: the last save and logs, with room to spare. */
	private static final long FLUSH_BYTES = 24L * 1024 * 1024;

	private final SetupSession setup;
	private final MpLog log;
	private final DataLayout layout = DataFolders.layout();
	private boolean started;
	/** A joining PC's files on their way; null on the host, or while reports are off here. */
	private ReportOutbox outbox;

	MpReports(SetupSession setup, MpLog log) {
		this.setup = setup;
		this.log = log;
	}

	/** Every frame: once the game runs, the start, then the next piece within the budget. */
	void frame() {
		if (!setup.playing())
			return;
		if (!started)
			start();
		if (outbox == null)
			return;
		Path incident;
		while ((incident = log.takeIncident()) != null) // a copy of the recorder, after a desync, a freeze or an error (SOS-248)
			add(incident, () -> {
			});
		long now = System.nanoTime();
		for (int i = 0; i < 2; i++) { // the recorder stream's piece, then a log's or a file's (SOS-248)
			Message.Report piece = outbox.next(now);
			if (piece == null)
				break;
			setup.report(piece);
		}
	}

	private void start() {
		started = true;
		Path reports = layout.logs(); // sent.txt, the crash files this PC sent
		if (setup.isHost()) {
			setup.reportsTo(layout.reports(), layout.logs());
			log.line("reports: joining PCs' saves go to " + layout.reports() + ", their logs to " + layout.logs());
			return;
		}
		if (!on()) {
			log.line("reports: off on this PC (reports=false in its lobby settings)");
			return;
		}
		outbox = new ReportOutbox();
		if (log.recorder() != null) // this PC's own entries, as they come (SOS-248), a stream per session named after its log
			outbox.stream(new RecorderStream(log.recorder(), log.logName() + ReportStore.STREAM_SUFFIX));
		outbox.follow(log::file); // it moves into its campaign's folder once the campaign is known
		if (setup.network().startsWith("Steam")) {
			Path steam = newest(layout.logs(), "*-steam.log");
			if (steam != null)
				outbox.follow(steam);
		}
		lastSession(log.lastSession());
		Set<String> sent = sent(reports);
		long now = System.currentTimeMillis();
		int crashes = 0;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(layout.gameLogs(), "error*.txt")) {
			for (Path f : files)
				if (!sent.contains(f.getFileName().toString()) && now - Files.getLastModifiedTime(f).toMillis() < CRASH_AGE_MS) {
					add(f, () -> markSent(reports, f.getFileName().toString()));
					crashes++;
				}
		} catch (IOException e) {
			// no crash files folder: nothing to send from it
		}
		crashes += hsErrs(reports, sent, now);
		setup.chat().notice("Your game sends its logs and saves to the host, for bug reports.");
		log.line("reports: this PC's logs, " + crashes + " crash files and its saves go to the host"
				+ (log.recorder() != null ? ", and its recorder's own entries as they come" : ""));
	}

	/**
	 * The JVM's fatal error files of the last week not sent before (SOS-246), this game's only, without their
	 * environment, user name and home folder. The JVM writes one in its working folder, the game's folder as the launcher
	 * starts the game on Windows, Linux and macOS alike (no {@code -XX:ErrorFile} in its arguments), or in the temp
	 * folder, which every JVM on the PC shares, when it can't write there. A file is known as sent by its name and time:
	 * a later process may have the same pid.
	 */
	private int hsErrs(Path reports, Set<String> sent, long now) {
		int n = 0;
		for (String dir : new String[] { System.getProperty("user.dir"), System.getProperty("java.io.tmpdir") }) {
			if (dir == null)
				continue;
			try (DirectoryStream<Path> files = Files.newDirectoryStream(Path.of(dir), HsErr.GLOB)) {
				for (Path f : files) {
					String name = f.getFileName().toString();
					long time = Files.getLastModifiedTime(f).toMillis();
					String key = name + " " + time;
					if (sent.contains(key) || now - time >= CRASH_AGE_MS)
						continue;
					try {
						byte[] bytes = Files.readAllBytes(f);
						sent.add(key); // the temp folder may be the working folder
						if (!HsErr.isGame(bytes))
							continue; // another program's JVM: not this game's, nor anything to send
						outbox.add(name, HsErr.redact(bytes, System.getProperty("user.name"), System.getProperty("user.home")),
								() -> markSent(reports, key));
						n++;
					} catch (IOException | IllegalArgumentException e) {
						log.line("reports: " + name + " not sent: " + e.getMessage());
					}
				}
			} catch (IOException e) {
				log.line("reports: no hs_err files looked for in " + dir + ": " + e); // a folder that can't be listed
			}
		}
		return n;
	}

	/**
	 * The last session, whose game ended without the session's end: the recorder's copy made of it, its log (sent from
	 * the start: the host keeps only what it lacks) and its Steam log, the first one written from that log's start.
	 */
	private void lastSession(Path copy) {
		if (copy == null)
			return;
		add(copy, () -> {
		});
		String name = copy.getFileName().toString().replaceFirst("[.]rec$", "");
		Path dead = copy.resolveSibling(name + ".log");
		if (!Files.isRegularFile(dead)) {
			log.line("reports: the last session's log " + dead + " isn't there; its recorder copy goes alone");
			return;
		}
		outbox.follow(dead);
		Path steam = steamLogOf(name);
		if (steam != null)
			outbox.follow(steam);
		log.line("reports: the last session, which ended without its end, goes to the host: " + copy.getFileName() + ", "
				+ dead.getFileName() + (steam != null ? ", " + steam.getFileName() : ""));
	}

	/**
	 * The Steam log of the session whose log is {@code logName} (both start with their time, {@code yyyyMMdd-HHmmss}):
	 * the first one written at or after that log's start and before this session's log; null when there is none.
	 */
	private Path steamLogOf(String logName) {
		String from = logName.length() >= STAMP ? logName.substring(0, STAMP) : logName;
		String to = log.logName().substring(0, Math.min(STAMP, log.logName().length()));
		Path best = null;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(layout.logs(), "*-steam.log")) {
			for (Path f : files) {
				String n = f.getFileName().toString();
				if (n.compareTo(from) >= 0 && n.compareTo(to) < 0 && (best == null || n.compareTo(best.getFileName().toString()) < 0))
					best = f;
			}
		} catch (IOException e) {
			return null;
		}
		return best;
	}

	private static final int STAMP = "yyyyMMdd-HHmmss".length();

	/**
	 * A clean end of the session on a joining PC ({@code why}): the incident copies, then everything still waiting goes
	 * now, ahead of the message that ends the session, which the host reads after it.
	 */
	void flush(String why) {
		if (!started || outbox == null)
			return;
		Path incident;
		while ((incident = log.takeIncident()) != null)
			add(incident, () -> {
			});
		java.util.List<Message.Report> pieces = outbox.drain(FLUSH_BYTES);
		long bytes = 0;
		for (Message.Report r : pieces) {
			setup.report(r);
			bytes += r.length();
		}
		log.line("reports: " + pieces.size() + " pieces (" + (bytes >> 10) + " KB) sent at once before " + why
				+ (outbox.waiting() > 0 ? "; " + (outbox.waiting() >> 10) + " KB more don't go" : ""));
	}

	/** A joining PC saved the campaign: the save and its record go to the host after what waits. */
	void saved(Path save, Path record) {
		if (outbox == null)
			return;
		add(save, () -> {
		});
		add(record, () -> {
		});
	}

	private void add(Path file, Runnable done) {
		try {
			outbox.add(file, done);
		} catch (UncheckedIOException | IllegalArgumentException e) {
			log.line("reports: " + file.getFileName() + " not sent: " + e.getMessage());
		}
	}

	/** Whether this PC's lobby settings let it send reports; on when they can't be read. */
	private boolean on() {
		try {
			return LobbyPrefs.load(layout.lobbyPrefsToRead()).reports;
		} catch (IOException e) {
			return true;
		}
	}

	private static Path newest(Path dir, String glob) {
		Path best = null;
		long bestTime = 0;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, glob)) {
			for (Path f : files) {
				long t = Files.getLastModifiedTime(f).toMillis();
				if (best == null || t > bestTime) {
					best = f;
					bestTime = t;
				}
			}
		} catch (IOException e) {
			return null;
		}
		return best;
	}

	/** The crash files this PC sent in earlier sessions. */
	private static Set<String> sent(Path reports) {
		try {
			return new HashSet<>(Files.readAllLines(reports.resolve("sent.txt"), StandardCharsets.UTF_8));
		} catch (IOException e) {
			return new HashSet<>();
		}
	}

	private void markSent(Path reports, String name) {
		try {
			Files.createDirectories(reports);
			Files.writeString(reports.resolve("sent.txt"), name + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
					StandardOpenOption.APPEND);
		} catch (IOException e) {
			log.line("reports: can't note " + name + " as sent: " + e);
		}
	}
}
