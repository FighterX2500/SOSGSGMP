package sosgsgmp.report;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sosgsgmp.log.Recorder;
import sosgsgmp.log.RecorderStream;
import sosgsgmp.net.Message;

/** A joining PC's outbox into the host's store, as the network would carry it (SOS-133). */
class ReportsTest {

    private static final long SECOND = 1_000_000_000L;
    /** A session's stream, named after its log (session N8). */
    private static final String STREAM = "20261129-212500-join-Dee.stream";

    @TempDir
    Path joiner;
    /** The host's logs folder for the joining PC: all it sends but its saves. */
    @TempDir
    Path host;
    /** The host's reports folder for the joining PC: its saves only. */
    @TempDir
    Path hostSaves;

    /** Every piece the outbox gives over {@code seconds}, one frame each 1/60 s, into the store. */
    private static int run(ReportOutbox out, ReportStore store, long from, double seconds) {
        int pieces = 0;
        for (long t = from; t < from + (long) (seconds * SECOND); t += SECOND / 60) {
            Message.Report r = out.next(t);
            if (r != null) {
                store.accept(r);
                pieces++;
            }
        }
        return pieces;
    }

    @Test
    void aSaveAndAGrowingLogArriveWholeWithinTheBudget() throws IOException {
        byte[] save = new byte[200 * 1024];
        new Random(1).nextBytes(save);
        Path saveFile = Files.write(joiner.resolve("MP campaign-1.save"), save);
        Path log = Files.writeString(joiner.resolve("20261103-join-Adam_Smith.log"), "first line\n", StandardCharsets.UTF_8);
        ReportOutbox out = new ReportOutbox();
        ReportStore store = new ReportStore(hostSaves, host, "Adam Smith");
        boolean[] done = new boolean[1];
        out.follow(log);
        out.add(saveFile, () -> done[0] = true);

        run(out, store, 0, 3);
        assertTrue(Files.size(hostSaves.resolve(saveFile.getFileName())) <= 4 * ReportOutbox.BYTES_PER_SECOND, "the budget holds");
        assertEquals("first line\n", Files.readString(host.resolve(log.getFileName())));

        Files.writeString(log, "second line\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        run(out, store, 3 * SECOND, 10);
        assertTrue(done[0]);
        assertArrayEquals(save, Files.readAllBytes(hostSaves.resolve(saveFile.getFileName())));
        assertEquals("first line\nsecond line\n", Files.readString(host.resolve(log.getFileName())));
        assertEquals(0, out.waiting());
    }

    @Test
    void theHostKeepsSavesInTheReportsAndEverythingElseInTheLogs() throws IOException {
        Path save = Files.write(joiner.resolve("MP campaign-2.save"), new byte[] { 1, 2, 3 });
        Path record = Files.writeString(joiner.resolve("84ed6e7b50de7fff-2.txt"), "format=3\n", StandardCharsets.UTF_8);
        Path crash = Files.writeString(joiner.resolve("error11-29-2026-10-00-00-000.txt"), "crash", StandardCharsets.UTF_8);
        Path log = Files.writeString(joiner.resolve("20261129-join-Bo.log"), "a line\n", StandardCharsets.UTF_8);
        ReportOutbox out = new ReportOutbox();
        out.follow(log);
        for (Path f : new Path[] { save, record, crash })
            out.add(f, () -> {
            });
        run(out, new ReportStore(hostSaves, host, "Bo"), 0, 3);

        try (var s = Files.list(hostSaves)) {
            assertEquals(java.util.List.of(save.getFileName()), s.map(Path::getFileName).toList(), "the reports hold the save alone");
        }
        assertArrayEquals(new byte[] { 1, 2, 3 }, Files.readAllBytes(hostSaves.resolve(save.getFileName())));
        assertEquals("format=3\n", Files.readString(host.resolve(record.getFileName())));
        assertEquals("crash", Files.readString(host.resolve(crash.getFileName())));
        assertEquals("a line\n", Files.readString(host.resolve(log.getFileName())));
        assertTrue(Files.notExists(host.resolve(save.getFileName())), "no save in the logs");
    }

    @Test
    void aFollowedLogThatMovesGoesOnFromItsNewPlace() throws IOException {
        Path[] at = { Files.writeString(joiner.resolve("20261129-join-Cy.log"), "before\n", StandardCharsets.UTF_8) };
        ReportOutbox out = new ReportOutbox();
        ReportStore store = new ReportStore(hostSaves, host, "Cy");
        out.follow(() -> at[0]);
        run(out, store, 0, 1);
        Path moved = Files.createDirectories(joiner.resolve("84ed6e7b50de7fff")).resolve(at[0].getFileName());
        Files.move(at[0], moved);
        at[0] = moved;
        Files.writeString(moved, "after\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        run(out, store, SECOND, 10);
        assertEquals("before\nafter\n", Files.readString(host.resolve(moved.getFileName())), "the same file at the host, whole");
    }

    @Test
    void aRepeatOrAGapChangesNothingAndNamesAreCleaned() throws IOException {
        ReportStore store = new ReportStore(hostSaves, host, "Bob");
        assertNull(store.accept(new Message.Report("..\\..\\evil.log", -1, 0, new byte[] {1, 2})));
        Path written = host.resolve("_.._evil.log");
        assertArrayEquals(new byte[] {1, 2}, Files.readAllBytes(written));
        store.accept(new Message.Report("..\\..\\evil.log", -1, 0, new byte[] {9, 9}));
        store.accept(new Message.Report("..\\..\\evil.log", -1, 5, new byte[] {9}));
        assertArrayEquals(new byte[] {1, 2}, Files.readAllBytes(written));
        assertEquals(1, Files.list(host).count());

        String line = store.accept(new Message.Report("a.save", 3, 0, new byte[] {1, 2, 3}));
        assertNotNull(line, "a whole file's end is logged");
        assertNull(store.accept(new Message.Report("a.save", 3, 0, new byte[] {1, 2, 3})), "a file already here isn't taken twice");
    }

    @Test
    void theCapStopsTheRestOnce() {
        ReportStore store = new ReportStore(hostSaves, host, "Cid");
        byte[] piece = new byte[48 * 1024];
        long offset = 0;
        String capLine = null;
        int capLines = 0;
        while (offset <= ReportStore.MAX_LOGS) {
            String line = store.accept(new Message.Report("big.log", -1, offset, piece));
            if (line != null) {
                capLine = line;
                capLines++;
            }
            offset += piece.length;
        }
        assertNotNull(capLine);
        assertEquals(1, capLines);
    }

    @Test
    void theRecorderStreamGoesFirstEveryFrameWithinItsOwnBudget() throws IOException {
        // not in a JUnit temp folder: Windows can't delete a file while it is mapped
        Recorder rec = Recorder.open(Path.of("build", "tmp", "recorder-tests", "join-Dee.rec"), false, "Dee", 0);
        byte[] save = new byte[100 * 1024];
        Path saveFile = Files.write(joiner.resolve("a.save"), save);
        ReportOutbox out = new ReportOutbox();
        ReportStore store = new ReportStore(hostSaves, host, "Dee");
        out.stream(new RecorderStream(rec, STREAM));
        out.add(saveFile, () -> {
        });
        rec.record(Recorder.NET_IN, 0, 10, 3, 0);
        rec.record(Recorder.COMMAND, 0, 0, 7000, 0); // the host records it itself
        long t = 0;
        Message.Report first = null;
        for (; first == null; t += SECOND / 60)
            first = out.next(t);
        assertEquals(STREAM, first.name(), "the stream comes before the save");
        assertEquals(Recorder.ENTRY, first.length());
        store.accept(first);
        int streamPieces = 0;
        for (int i = 0; i < 600; i++) { // ten seconds of frames, an entry each
            rec.record(Recorder.FRAME, -1, 0, i, 0);
            t += SECOND / 60;
            for (int k = 0; k < 2; k++) { // as MpReports sends: the stream's piece, then a file's
                Message.Report r = out.next(t);
                if (r != null) {
                    if (r.name().equals(STREAM))
                        streamPieces++;
                    store.accept(r);
                }
            }
        }
        t += ReportOutbox.STREAM_INTERVAL_NANOS; // the last quarter second's entries go in the next piece
        store.accept(out.next(t));
        assertTrue(streamPieces <= 41, streamPieces + " stream pieces in ten seconds: a quarter second apart at most");
        byte[] kept = Files.readAllBytes(host.resolve(STREAM));
        assertArrayEquals(ReportStore.STREAM_MAGIC, Arrays.copyOf(kept, ReportStore.STREAM_MAGIC.length));
        assertEquals(ReportStore.STREAM_MAGIC.length + 601 * Recorder.ENTRY, kept.length, "every frame's entry is at the host");
        assertArrayEquals(save, Files.readAllBytes(hostSaves.resolve("a.save")), "the save came too, behind the stream");
        rec.close();
    }

    @Test
    void theHostKeepsTheStreamAsARingOfTwoFilesOutsideTheCaps() throws IOException {
        ReportStore store = new ReportStore(hostSaves, host, "Eve");
        byte[] piece = new byte[48 * 1024];
        long offset = 0;
        while (offset < 3 * ReportStore.STREAM_FILE) {
            assertNull(store.accept(new Message.Report(RecorderStream.NAME, -1, offset, piece)));
            offset += piece.length;
        }
        assertNull(store.accept(new Message.Report(RecorderStream.NAME, -1, 0, piece)), "a repeat changes nothing");
        long now = Files.size(host.resolve(RecorderStream.NAME));
        long before = Files.size(host.resolve(RecorderStream.NAME + ".1"));
        assertTrue(now <= ReportStore.STREAM_FILE && before <= ReportStore.STREAM_FILE, now + " and " + before);
        assertTrue(now + before > ReportStore.STREAM_FILE, "the older half is kept");
        assertEquals(0, (now - ReportStore.STREAM_MAGIC.length) % piece.length, "whole pieces after the magic");
        assertNull(store.accept(new Message.Report("a.log", -1, 0, piece)), "the stream didn't count against the logs' cap");
    }

    @Test
    void aNewSessionsStreamStartsItsOwnFile() throws IOException {
        byte[] first = { 1, 2, 3 }, second = { 7, 8 };
        new ReportStore(hostSaves, host, "Fay").accept(new Message.Report(RecorderStream.NAME, -1, 0, first));
        // a resume or a hot-join's restart: a new store for the same folder, its joining PC's stream from offset 0 again
        new ReportStore(hostSaves, host, "Fay").accept(new Message.Report(RecorderStream.NAME, -1, 0, second));
        byte[] now = Files.readAllBytes(host.resolve(RecorderStream.NAME));
        byte[] before = Files.readAllBytes(host.resolve(RecorderStream.NAME + ".1"));
        int m = ReportStore.STREAM_MAGIC.length;
        assertArrayEquals(ReportStore.STREAM_MAGIC, Arrays.copyOf(now, m));
        assertArrayEquals(second, Arrays.copyOfRange(now, m, now.length));
        assertArrayEquals(ReportStore.STREAM_MAGIC, Arrays.copyOf(before, m));
        assertArrayEquals(first, Arrays.copyOfRange(before, m, before.length));
    }

    /** Session N8: each session's stream is a file of its own; one session's never pushes out another's. */
    @Test
    void eachSessionsStreamIsAFileOfItsOwn() throws IOException {
        byte[] a = { 1, 2, 3 }, b = { 7, 8 };
        new ReportStore(hostSaves, host, "Fay").accept(new Message.Report("20261129-202644-join-Fay.stream", -1, 0, a));
        new ReportStore(hostSaves, host, "Fay").accept(new Message.Report("20261129-204150-join-Fay.stream", -1, 0, b));
        int m = ReportStore.STREAM_MAGIC.length;
        byte[] first = Files.readAllBytes(host.resolve("20261129-202644-join-Fay.stream"));
        byte[] second = Files.readAllBytes(host.resolve("20261129-204150-join-Fay.stream"));
        assertArrayEquals(a, Arrays.copyOfRange(first, m, first.length));
        assertArrayEquals(b, Arrays.copyOfRange(second, m, second.length));
        assertTrue(Files.notExists(host.resolve("20261129-202644-join-Fay.stream.1")), "nothing pushed into an older half");
    }

    /**
     * Session N3: the log of a session whose game died is sent again from its start at the next join; the host, which
     * has its first part from that session, adds only the rest.
     */
    @Test
    void aLogSentAgainFromItsStartAddsOnlyWhatTheHostLacks() throws IOException {
        Path log = Files.writeString(joiner.resolve("20261129-204150-join-Gus.log"), "one\ntwo\n", StandardCharsets.UTF_8);
        ReportStore first = new ReportStore(hostSaves, host, "Gus");
        first.accept(new Message.Report(log.getFileName().toString(), -1, 0, "one\n".getBytes(StandardCharsets.UTF_8)));
        Files.writeString(log, "three, the last before the game died\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);

        ReportOutbox out = new ReportOutbox(); // the next join
        out.follow(log);
        run(out, new ReportStore(hostSaves, host, "Gus"), 0, 3);
        assertEquals(Files.readString(log), Files.readString(host.resolve(log.getFileName())), "whole, nothing twice");
    }

    /**
     * Session N8: at a clean end everything waiting goes at once, past the budgets, the stream first: the last log
     * lines and the last save reach the host before the message that ends the session.
     */
    @Test
    void drainGivesEverythingWaitingAtOnce() throws IOException {
        Recorder rec = Recorder.open(Path.of("build", "tmp", "recorder-tests", "join-Hal.rec"), false, "Hal", 0);
        byte[] save = new byte[600 * 1024];
        new Random(2).nextBytes(save);
        Path saveFile = Files.write(joiner.resolve("MP campaign-36.save"), save);
        Path log = Files.writeString(joiner.resolve("20261129-212500-join-Hal.log"), "line\n", StandardCharsets.UTF_8);
        ReportOutbox out = new ReportOutbox();
        ReportStore store = new ReportStore(hostSaves, host, "Hal");
        out.stream(new RecorderStream(rec, "20261129-212500-join-Hal.stream"));
        out.follow(log);
        boolean[] done = new boolean[1];
        out.add(saveFile, () -> done[0] = true);
        rec.record(Recorder.NET_IN, 0, 10, 3, 0);
        Files.writeString(log, "save 36 written\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);

        java.util.List<Message.Report> all = out.drain(16L * 1024 * 1024);
        assertEquals("20261129-212500-join-Hal.stream", all.get(0).name(), "the stream first");
        for (Message.Report r : all)
            store.accept(r);
        assertTrue(done[0]);
        assertEquals(0, out.waiting());
        assertArrayEquals(save, Files.readAllBytes(hostSaves.resolve(saveFile.getFileName())));
        assertEquals("line\nsave 36 written\n", Files.readString(host.resolve(log.getFileName())));
        rec.close();
    }
}
