package sosgsgmp.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IncidentCopiesTest {

    @TempDir
    Path dir;

    @Test
    void theNewestCopiesStayAndTheCurrentFilesAreNeverTouched() throws IOException {
        for (int i = 0; i < 25; i++) {
            Path f = Files.writeString(dir.resolve("20261124-2100" + (10 + i) + "-join-Bo-" + (600 * i) + "-freeze.rec"), "x");
            Files.setLastModifiedTime(f, FileTime.fromMillis(1_000_000L * (i + 1)));
        }
        Path current = Files.writeString(dir.resolve("join-Bo.rec"), "current");
        Files.setLastModifiedTime(current, FileTime.fromMillis(1)); // the oldest of all, and kept
        assertEquals(5, IncidentCopies.prune(dir, 20));
        assertTrue(Files.exists(current));
        assertFalse(Files.exists(dir.resolve("20261124-210010-join-Bo-0-freeze.rec")));
        assertTrue(Files.exists(dir.resolve("20261124-210034-join-Bo-14400-freeze.rec")));
        try (var s = Files.list(dir)) {
            assertEquals(21, s.count());
        }
        assertEquals(0, IncidentCopies.prune(dir.resolve("none"), 20));
    }

    @Test
    void theCopiesInTheCampaignsAndPlayersFoldersCountTogether() throws IOException {
        Path campaign = Files.createDirectories(dir.resolve("84ed6e7b50de7fff"));
        Path player = Files.createDirectories(campaign.resolve("1-Bo"));
        Path oldest = Files.writeString(dir.resolve("20261101-100000-host-Ann-60-desync.rec"), "x");
        Path session = Files.writeString(campaign.resolve("20261102-100000-host-Ann.rec"), "x");
        Path joiners = Files.writeString(player.resolve("20261103-100000-join-Bo-600-error.rec"), "x");
        Path stream = Files.writeString(player.resolve("recorder.stream"), "kept: no copy");
        Files.setLastModifiedTime(oldest, FileTime.fromMillis(1_000));
        Files.setLastModifiedTime(session, FileTime.fromMillis(2_000));
        Files.setLastModifiedTime(joiners, FileTime.fromMillis(3_000));
        assertEquals(1, IncidentCopies.prune(dir, 2));
        assertFalse(Files.exists(oldest));
        assertTrue(Files.exists(session) && Files.exists(joiners) && Files.exists(stream));
    }
}
