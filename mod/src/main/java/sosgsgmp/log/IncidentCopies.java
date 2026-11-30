package sosgsgmp.log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * The recorder's copies (SOS-248) in the logs and their folders: an incident's, {@code <log name>-<step>-<why>.rec}, and
 * a session end's, {@code <log name>.rec}, whose log name starts with the log's date, so with a digit; on the host also
 * the joining PCs' incident copies and their recorder streams, one per session, {@code <log name>.stream} and its older
 * half {@code .stream.1}. The live files, {@code <host|join>-<player>.rec}, are never touched, nor the copies beside the
 * campaign records, which the campaigns keep, nor an older version's {@code recorder.stream}. The newest are kept
 * within a count and a disk budget. Plain Java.
 */
public final class IncidentCopies {

    /** The copies kept at most, the newest: an incident's or a session's copy is 4 MB, a stream up to 16 MB a file. */
    public static final int KEEP = 120;
    /** The disk the kept copies take at most: a few long sessions' incident copies and streams. */
    public static final long KEEP_BYTES = 640L * 1024 * 1024;

    private IncidentCopies() {
    }

    /** A copy of the recorder by its name, not a live file. */
    public static boolean isCopy(Path file) {
        String name = file.getFileName().toString();
        return (name.endsWith(".rec") || name.endsWith(".stream") || name.endsWith(".stream.1")) && Character.isDigit(name.charAt(0));
    }

    /** {@link #prune(Path, int, long)} with no disk budget. */
    public static int prune(Path dir, int keep) throws IOException {
        return prune(dir, keep, Long.MAX_VALUE);
    }

    /**
     * Deletes all but the newest copies in {@code dir} and the folders in it, at most {@code keep} of them and
     * {@code keepBytes} in all; how many went. A folder not there has none.
     */
    public static int prune(Path dir, int keep, long keepBytes) throws IOException {
        if (!Files.isDirectory(dir))
            return 0;
        List<Path> copies = new ArrayList<>();
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) files::iterator)
                if (Files.isRegularFile(f) && isCopy(f))
                    copies.add(f);
        }
        List<FileTime> times = new ArrayList<>();
        List<Long> sizes = new ArrayList<>();
        long all = 0;
        for (Path f : copies) {
            times.add(Files.getLastModifiedTime(f));
            sizes.add(Files.size(f));
            all += sizes.get(sizes.size() - 1);
        }
        if (copies.size() <= keep && all <= keepBytes)
            return 0;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < copies.size(); i++)
            order.add(i);
        order.sort(Comparator.comparing(times::get, Comparator.reverseOrder()));
        int gone = 0;
        long kept = 0;
        for (int i = 0; i < order.size(); i++) {
            int k = order.get(i);
            if (i < keep && kept + sizes.get(k) <= keepBytes) {
                kept += sizes.get(k);
                continue;
            }
            Files.deleteIfExists(copies.get(k));
            gone++;
        }
        return gone;
    }
}
