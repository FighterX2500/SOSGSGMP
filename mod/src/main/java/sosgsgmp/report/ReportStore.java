package sosgsgmp.report;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import sosgsgmp.campaign.DataLayout;
import sosgsgmp.log.RecorderStream;
import sosgsgmp.net.Message;

/**
 * The host's reports from one joining PC (SOS-133): each piece written at its offset into one of that PC's two folders,
 * its saves into the reports' and everything else into the logs' ({@link DataLayout#isSave}), under a name made here
 * from the one sent, never a path. A repeated piece, or one past a gap, changes nothing, so a file already here is
 * never sent twice; a piece that overlaps the file's end adds only what is new, so a joining PC can send again from
 * the start a log whose end it doesn't know reached the host (the log of a session its game died in). Per session, at
 * most {@link #MAX_LOGS} of logs and {@link #MAX_FILES} of whole files. A joining PC's recorder stream (a name ending
 * in {@value #STREAM_SUFFIX}: one per session, named after its log, or the older versions' {@value RecorderStream#NAME},
 * SOS-248) is kept apart, outside the caps, as a ring of two files of at most {@link #STREAM_FILE} bytes each: the
 * stream itself, and {@code <name>.1}, the part before it. Each starts with {@link #STREAM_MAGIC}, then whole records.
 * A store's first piece of a stream that is here already (an older version's one name, or a hot-join's restart, which
 * goes on in the same log) starts a new file, the old one becoming the older half. Plain Java; game thread only.
 */
public final class ReportStore {

    public static final long MAX_LOGS = 64L * 1024 * 1024;
    /** Whole files: a long session's every save (1.5 MB each, one every few minutes) and its incident copies (4 MB each). */
    public static final long MAX_FILES = 384L * 1024 * 1024;

    /** Each of a stream's two files at most: 32 MB for a session's stream in all. */
    public static final long STREAM_FILE = 16L * 1024 * 1024;
    /** A recorder stream's name ends so. */
    public static final String STREAM_SUFFIX = ".stream";
    /** The first bytes of a stream file: the magic, then format 1 as an int, then an int of 0. */
    public static final byte[] STREAM_MAGIC = { 'S', 'O', 'S', 'G', 'S', 'T', 'R', 'M', 0, 0, 0, 1, 0, 0, 0, 0 };

    private final Path saves;
    private final Path dir;
    /** Each stream's offset this store expects next: a session's stream starts at 0. */
    private final Map<String, Long> streamNext = new HashMap<>();
    private boolean streamFailed;
    /** The streams this store has written: a stream that is here already from before starts its own file. */
    private final Set<String> streamStarted = new HashSet<>();
    private final String who;
    private long logs;
    private long files;
    private boolean capped;

    /** The folders for one PC's saves and for its other files, and its player's name for the log's lines. */
    public ReportStore(Path saves, Path dir, String who) {
        this.saves = saves;
        this.dir = dir;
        this.who = who;
    }

    /** {@code name} as a file name here: letters, digits, space, '.', '-' and '_', not starting with a dot. */
    public static String clean(String name) {
        String s = name.replaceAll("[^A-Za-z0-9 ._-]", "_").strip();
        while (s.startsWith("."))
            s = s.substring(1);
        return s.isEmpty() ? "file" : s;
    }

    /**
     * Writes the piece. Returns a line for the playtest log when a whole file is complete, the first time a cap stops
     * a piece, or the write fails; null otherwise.
     */
    public String accept(Message.Report r) {
        if (isStream(r))
            return stream(r);
        boolean log = r.total() < 0;
        Path file = dir.resolve(clean(r.name()));
        if (DataLayout.isSave(file))
            file = saves.resolve(file.getFileName());
        int added;
        try {
            long have = Files.isRegularFile(file) ? Files.size(file) : 0;
            if (r.offset() > have || r.offset() + r.length() <= have)
                return null; // a gap, a repeat, or a file already here
            int skip = (int) (have - r.offset()); // the part the host has already
            added = r.length() - skip;
            if ((log ? logs : files) + added > (log ? MAX_LOGS : MAX_FILES)) {
                if (capped)
                    return null;
                capped = true;
                return "reports: " + who + "'s " + (log ? "logs" : "files") + " are over this session's cap; the rest is dropped";
            }
            Files.createDirectories(file.getParent());
            try (FileChannel out = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                out.position(have);
                ByteBuffer b = ByteBuffer.wrap(r.bytes(), skip, added);
                while (b.hasRemaining())
                    out.write(b);
            }
        } catch (IOException e) {
            return "reports: can't write " + who + "'s " + file.getFileName() + ": " + e;
        }
        if (log)
            logs += added;
        else
            files += added;
        if (!log && r.offset() + r.length() == r.total())
            return String.format(Locale.ROOT, "reports: %s's %s, %.1f MB", who, file.getFileName(), r.total() / 1048576.0);
        return null;
    }

    /**
     * A piece of the recorder stream: appended when it is the next one (a repeat changes nothing); a full file becomes
     * the ring's older half. A line for the playtest log the first time a write fails; null otherwise.
     */
    private String stream(Message.Report r) {
        String name = clean(r.name());
        if (r.offset() != streamNext.getOrDefault(name, 0L))
            return null; // a repeat, or one past a gap
        streamNext.put(name, r.offset() + r.length());
        Path file = dir.resolve(name);
        try {
            Files.createDirectories(dir);
            long have = Files.isRegularFile(file) ? Files.size(file) : 0;
            boolean fresh = streamStarted.add(name); // here from before this store: it becomes the older half
            if (have > 0 && (fresh || have + r.length() > STREAM_FILE)) {
                Files.move(file, dir.resolve(name + ".1"), StandardCopyOption.REPLACE_EXISTING);
                have = 0;
            }
            try (FileChannel out = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                out.position(have);
                if (have == 0)
                    write(out, STREAM_MAGIC);
                write(out, r.bytes());
            }
        } catch (IOException e) {
            if (streamFailed)
                return null;
            streamFailed = true;
            return "reports: can't keep " + who + "'s recorder stream: " + e;
        }
        return null;
    }

    /** A piece of a recorder stream, which grows with no known size: by its name, as each version names it. */
    private static boolean isStream(Message.Report r) {
        return r.total() < 0 && (r.name().endsWith(STREAM_SUFFIX) || r.name().equals(RecorderStream.NAME));
    }

    private static void write(FileChannel out, byte[] bytes) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(bytes);
        while (b.hasRemaining())
            out.write(b);
    }
}
