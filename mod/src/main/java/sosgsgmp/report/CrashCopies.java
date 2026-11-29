package sosgsgmp.report;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies of the game's crash files ({@code error*.txt} in its logs folder) in the mod's logs, made at Host and Join, so
 * a bug report finds them beside the playtest logs. A file of the last {@link #AGE_MS} not copied yet is copied, under
 * its own name, which holds its time; one copied before is not copied again. Plain Java.
 */
public final class CrashCopies {

    /** Crash files older than this are left: they belong to games long gone. */
    public static final long AGE_MS = 7L * 24 * 3600 * 1000;

    private CrashCopies() {
    }

    /**
     * Copies the crash files in {@code from} younger than {@link #AGE_MS} at {@code nowMs} that {@code to} doesn't hold
     * yet; returns the names copied, and one that can't be copied (locked) as {@code <name> (not copied: <why>)}, the
     * rest going on. A folder {@code from} not there has none.
     */
    public static List<String> copy(Path from, Path to, long nowMs) throws IOException {
        List<String> copied = new ArrayList<>();
        if (!Files.isDirectory(from))
            return copied;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(from, "error*.txt")) {
            for (Path f : files) {
                Path copy = to.resolve(f.getFileName().toString());
                try {
                    if (Files.exists(copy) || !Files.isRegularFile(f) || nowMs - Files.getLastModifiedTime(f).toMillis() >= AGE_MS)
                        continue;
                    Files.createDirectories(to);
                    Files.copy(f, copy, StandardCopyOption.COPY_ATTRIBUTES);
                    copied.add(f.getFileName().toString());
                } catch (IOException e) {
                    copied.add(f.getFileName() + " (not copied: " + e + ")"); // named in the log; the next start tries again
                }
            }
        }
        return copied;
    }
}
