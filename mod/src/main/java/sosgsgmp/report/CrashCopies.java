package sosgsgmp.report;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies of the game's crash files ({@code error*.txt} in its logs folder) and of its JVM's fatal error files
 * ({@code hs_err_pid*.log}, {@link HsErr}) in the mod's logs, made at Host and Join, so a bug report finds them beside
 * the playtest logs. A file of the last {@link #AGE_MS} not copied yet is copied, under its own name, which holds its
 * time (an {@code hs_err} file's pid isn't unique: its copy's name has the file's time too); one copied before is not
 * copied again. Plain Java.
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

    /**
     * Copies this game's JVM fatal error files in {@code dirs} (the working folder, which is the game's, and the temp
     * folder) younger than {@link #AGE_MS} at {@code nowMs} into {@code to}, without their environment and with
     * {@code user} and {@code home} replaced ({@link HsErr#redact}), as {@code hs_err_pid<pid>-<time ms>.log}; another
     * program's JVM's files are left. Returns the names copied, and one that can't be read as {@code <name> (not
     * copied: <why>)}. A folder not there, or null, has none.
     */
    public static List<String> copyHsErr(List<Path> dirs, Path to, long nowMs, String user, String home) throws IOException {
        List<String> copied = new ArrayList<>();
        java.util.Set<Path> seen = new java.util.HashSet<>();
        for (Path dir : dirs) {
            if (dir == null || !Files.isDirectory(dir) || !seen.add(dir.toAbsolutePath().normalize()))
                continue;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, HsErr.GLOB)) {
                for (Path f : files) {
                    try {
                        long time = Files.getLastModifiedTime(f).toMillis();
                        Path copy = to.resolve(f.getFileName().toString().replaceFirst("[.]log$", "") + "-" + time + ".log");
                        if (Files.exists(copy) || !Files.isRegularFile(f) || nowMs - time >= AGE_MS)
                            continue;
                        byte[] bytes = Files.readAllBytes(f);
                        if (!HsErr.isGame(bytes))
                            continue;
                        Files.createDirectories(to);
                        Files.write(copy, HsErr.redact(bytes, user, home));
                        copied.add(copy.getFileName().toString());
                    } catch (IOException e) {
                        copied.add(f.getFileName() + " (not copied: " + e + ")");
                    }
                }
            }
        }
        return copied;
    }
}
