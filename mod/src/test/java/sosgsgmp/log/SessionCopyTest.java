package sosgsgmp.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The recorder's session copy, promised at the game's start and made at its end or at the next start. */
class SessionCopyTest {

    @TempDir
    Path dir;

    @Test
    void aGameThatEndedWithoutItsSessionsEndGetsItsCopyAtTheNextStart() throws IOException {
        Path live = Files.writeString(Files.createDirectories(dir.resolve("recorder")).resolve("host-Ann.rec"), "last session");
        Path to = dir.resolve("logs").resolve("84ed6e7b50de7fff").resolve("20261129-145316-host-Ann.rec");
        SessionCopy.promise(live, to);

        assertEquals(to, SessionCopy.keep(live), "the process ended first: the next start makes it");
        assertEquals("last session", Files.readString(to));
        assertTrue(Files.notExists(SessionCopy.marker(live)));
        assertNull(SessionCopy.keep(live), "once");
    }

    @Test
    void aSessionThatEndedLeavesNothingForTheNextStart() throws IOException {
        Path live = Files.writeString(dir.resolve("join-Bo.rec"), "x");
        SessionCopy.promise(live, dir.resolve("a.rec"));
        SessionCopy.drop(live);
        assertNull(SessionCopy.keep(live));
        assertTrue(Files.notExists(dir.resolve("a.rec")));
    }

    @Test
    void aCopyAlreadyThereIsKeptAsItIs() throws IOException {
        Path live = Files.writeString(dir.resolve("join-Bo.rec"), "newer");
        Path to = Files.writeString(dir.resolve("a.rec"), "made at the end");
        SessionCopy.promise(live, to);
        assertNull(SessionCopy.keep(live));
        assertEquals("made at the end", Files.readString(to));
        assertTrue(Files.notExists(SessionCopy.marker(live)));
    }
}
