package sosgsgmp.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The game's crash files copied into the mod's logs at Host and Join. */
class CrashCopiesTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = 24 * 3600 * 1000L;

    @TempDir
    Path game;
    @TempDir
    Path logs;

    private Path crash(String name, long age) throws IOException {
        Path f = Files.writeString(game.resolve(name), name, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.fromMillis(NOW - age));
        return f;
    }

    @Test
    void theLastWeeksCrashFilesAreCopiedOnce() throws IOException {
        crash("error11-28-2026-10-00-00-000.txt", DAY);
        crash("error11-01-2026-10-00-00-000.txt", 28 * DAY);
        crash("other.txt", DAY);
        Path crashes = logs.resolve("crashes");

        assertEquals(List.of("error11-28-2026-10-00-00-000.txt"), CrashCopies.copy(game, crashes, NOW));
        assertEquals("error11-28-2026-10-00-00-000.txt", Files.readString(crashes.resolve("error11-28-2026-10-00-00-000.txt")));
        assertTrue(Files.exists(game.resolve("error11-28-2026-10-00-00-000.txt")), "a copy: the game's own stays");
        try (var s = Files.list(crashes)) {
            assertEquals(1, s.count(), "neither an old one nor another file");
        }

        crash("error11-29-2026-09-00-00-000.txt", 1000);
        assertEquals(List.of("error11-29-2026-09-00-00-000.txt"), CrashCopies.copy(game, crashes, NOW), "the next start: only the new one");
        assertEquals(List.of(), CrashCopies.copy(game.resolve("none"), crashes, NOW));
    }

    @Test
    void aFileThatCantBeCopiedIsNamedAndTheRestGoOn() throws IOException {
        crash("error11-28-2026-10-00-00-000.txt", DAY);
        crash("error11-28-2026-11-00-00-000.txt", DAY);
        Path blocked = Files.writeString(logs.resolve("crashes"), "a file where the folder goes");
        List<String> out = CrashCopies.copy(game, blocked, NOW);
        assertEquals(2, out.size(), String.valueOf(out));
        assertTrue(out.stream().allMatch(s -> s.contains("(not copied: ")), String.valueOf(out));
    }
}
