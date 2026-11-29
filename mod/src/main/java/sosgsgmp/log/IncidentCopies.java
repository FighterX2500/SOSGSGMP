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
 * the joining PCs' incident copies. The live files, {@code <host|join>-<player>.rec}, are never touched, nor the copies
 * beside the campaign records, which the campaigns keep. Plain Java.
 */
public final class IncidentCopies {

    /** The copies kept, the newest: 4 MB each. */
    public static final int KEEP = 40;

    private IncidentCopies() {
    }

    /** A copy of the recorder by its name, not a live file. */
    public static boolean isCopy(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(".rec") && Character.isDigit(name.charAt(0));
    }

    /**
     * Deletes all but the {@code keep} newest copies in {@code dir} and the folders in it; how many went. A folder not
     * there has none.
     */
    public static int prune(Path dir, int keep) throws IOException {
        if (!Files.isDirectory(dir))
            return 0;
        List<Path> copies = new ArrayList<>();
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) files::iterator)
                if (Files.isRegularFile(f) && isCopy(f))
                    copies.add(f);
        }
        if (copies.size() <= keep)
            return 0;
        List<FileTime> times = new ArrayList<>();
        for (Path f : copies)
            times.add(Files.getLastModifiedTime(f));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < copies.size(); i++)
            order.add(i);
        order.sort(Comparator.comparing(times::get, Comparator.reverseOrder()));
        int gone = 0;
        for (int i = keep; i < order.size(); i++) {
            Files.deleteIfExists(copies.get(order.get(i)));
            gone++;
        }
        return gone;
    }
}
