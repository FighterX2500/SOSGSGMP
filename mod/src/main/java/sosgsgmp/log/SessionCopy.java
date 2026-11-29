package sosgsgmp.log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The recorder's session copy (SOS-248), which a game session promises once it plays: a marker beside the live file,
 * {@code <live>.copy}, names where the copy goes, beside the session's log. A session that ends makes it and drops the
 * marker; one whose process ended first (Exit to desktop, a closed window, a crash) leaves the marker, and the next
 * session of that live file makes the copy before it writes over the file. Plain Java.
 */
public final class SessionCopy {

    private SessionCopy() {
    }

    static Path marker(Path live) {
        return live.resolveSibling(live.getFileName() + ".copy");
    }

    /** The copy of {@code live} goes to {@code to}, at the session's end or at the next start. */
    public static void promise(Path live, Path to) throws IOException {
        Files.writeString(marker(live), to.toString(), StandardCharsets.UTF_8);
    }

    /** The session ended and its copy is made, or none will be: the promise goes. */
    public static void drop(Path live) throws IOException {
        Files.deleteIfExists(marker(live));
    }

    /**
     * Before a new session opens {@code live}: the copy an earlier session promised and didn't make, now, and its
     * marker goes. Returns the copy, or null when none was due (a copy already there is kept as it is).
     */
    public static Path keep(Path live) throws IOException {
        Path marker = marker(live);
        if (!Files.isRegularFile(marker))
            return null;
        Path to = Path.of(Files.readString(marker, StandardCharsets.UTF_8).strip());
        Path made = null;
        if (Files.isRegularFile(live) && !Files.exists(to)) {
            Files.createDirectories(to.toAbsolutePath().getParent());
            Files.copy(live, to); // dated now: a mapped file's own time is its creation's, which pruning would read as old
            made = to;
        }
        Files.delete(marker);
        return made;
    }
}
