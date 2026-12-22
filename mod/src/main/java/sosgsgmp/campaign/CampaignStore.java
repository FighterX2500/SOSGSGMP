package sosgsgmp.campaign;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * This PC's campaign records (SOS-64): one file per save, {@code <campaign id>-<number>.txt}, in one folder, the newest
 * saves' with the recorder's copy beside them ({@link #recorderFile}). A record
 * that can't be read is left out of the list with the reason kept in {@link #problems()}, so one broken file doesn't
 * hide the others. An older version's folder, if given, is read too; a record in both counts once, the new one (SOS-155).
 * Plain Java; the game's save files are the caller's.
 */
public final class CampaignStore {

    private static final String ENDING = ".txt";
    private static final String RECORDER = ".rec";
    /** The recorder copies kept per campaign, the newest saves': 4 MB each. */
    public static final int KEEP_RECORDER_COPIES = 20;
    /** No save number: save numbers start at 1. */
    public static final int NO_SAVE = 0;

    private final Path dir;
    /** An older version's folder, read and cleaned but never written; null when there is none. */
    private final Path old;
    private final List<String> problems = new ArrayList<>();

    public CampaignStore(Path dir) {
        this(dir, null);
    }

    public CampaignStore(Path dir, Path old) {
        this.dir = dir;
        this.old = old;
    }

    /** Every record that reads, newest first. */
    public List<CampaignRecord> all() {
        problems.clear();
        List<CampaignRecord> all = new ArrayList<>();
        Set<String> names = new HashSet<>();
        read(dir, all, names);
        if (old != null)
            read(old, all, names);
        all.sort(Comparator.comparingLong(CampaignRecord::time).reversed().thenComparing(CampaignRecord::number,
                Comparator.reverseOrder()));
        return all;
    }

    /** Reads the records in {@code folder} whose file names {@code names} doesn't hold yet. */
    private void read(Path folder, List<CampaignRecord> all, Set<String> names) {
        if (!Files.isDirectory(folder))
            return;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (!name.endsWith(ENDING) || !names.add(name))
                    continue;
                try {
                    all.add(CampaignRecord.fromText(Files.readString(f, StandardCharsets.UTF_8)));
                } catch (IOException | IllegalArgumentException e) {
                    problems.add(name + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: can't list the campaign records in " + folder, e);
        }
    }

    /** Why records were left out of the last {@link #all()}, one line each. */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    /** The record of save {@code number} of campaign {@code campaignId}, or null. */
    public CampaignRecord find(long campaignId, int number) {
        for (CampaignRecord r : all())
            if (r.campaign().id() == campaignId && r.number() == number)
                return r;
        return null;
    }

    /**
     * The save this PC's frozen player in {@code slot} of campaign {@code campaignId} comes back from (spec §11 Freezing a
     * player): save {@code number}, or the newest older one that is {@code usable} (its game save is there). Never a newer
     * one: the host's world never saw it. {@code number} 0, from before it was kept: the newest. Null when there is none.
     */
    public CampaignRecord comeBack(long campaignId, int slot, int number, Predicate<CampaignRecord> usable) {
        CampaignRecord best = null;
        for (CampaignRecord r : all())
            if (r.campaign().id() == campaignId && r.slot() == slot && (number == NO_SAVE || r.number() <= number)
                    && (best == null || r.number() > best.number()) && usable.test(r))
                best = r;
        return best;
    }

    /** The number the host gives its next save of {@code campaignId}: one past the highest this PC has. */
    public int nextNumber(long campaignId) {
        int max = 0;
        for (CampaignRecord r : all())
            if (r.campaign().id() == campaignId)
                max = Math.max(max, r.number());
        return max + 1;
    }

    /** The record file of save {@code number} of {@code campaignId}, written or not. */
    public Path recordFile(long campaignId, int number) {
        return file(campaignId, number);
    }

    public void write(CampaignRecord r) {
        try {
            Files.createDirectories(dir);
            Files.writeString(file(r.campaign().id(), r.number()), r.toText(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: can't write campaign record " + r.number() + " in " + dir, e);
        }
    }

    /**
     * Removes the records of {@code campaignId}'s autosaves past the newest {@code keep} and returns them, for the
     * caller to delete their game saves. Saves of kind SAVE are never removed, nor the autosave numbered
     * {@code keepAlso} ({@link #NO_SAVE} for none): the newest one every PC made, so autosaves a PC couldn't make never
     * push out the last one a resume can use (SOS-229).
     */
    public List<CampaignRecord> rotate(long campaignId, int keep, int keepAlso) {
        List<CampaignRecord> gone = new ArrayList<>();
        int kept = 0;
        for (CampaignRecord r : all()) {
            if (r.campaign().id() != campaignId || r.kind() != CampaignRecord.Kind.AUTO)
                continue;
            if (kept < keep) {
                kept++;
                continue;
            }
            if (r.number() == keepAlso)
                continue;
            try {
                Files.deleteIfExists(file(campaignId, r.number()));
                Files.deleteIfExists(recorderFile(campaignId, r.number()));
                if (old != null)
                    Files.deleteIfExists(old.resolve(file(campaignId, r.number()).getFileName()));
            } catch (IOException e) {
                throw new UncheckedIOException("SOSGSGMP: can't delete campaign record " + r.number() + " in " + dir, e);
            }
            gone.add(r);
        }
        return gone;
    }

    /**
     * The recorder's copy as it was at save {@code number} (SOS-248), {@code <campaign id>-<number>.rec} beside its
     * record, made or not.
     */
    public Path recorderFile(long campaignId, int number) {
        return dir.resolve(Long.toHexString(campaignId) + "-" + number + RECORDER);
    }

    /**
     * Deletes {@code campaignId}'s recorder copies but the {@code keep} of its highest-numbered saves, the newest; how
     * many went.
     */
    public int pruneRecorderCopies(long campaignId, int keep) {
        String prefix = Long.toHexString(campaignId) + "-";
        List<Integer> numbers = new ArrayList<>();
        if (!Files.isDirectory(dir))
            return 0;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (!name.startsWith(prefix) || !name.endsWith(RECORDER))
                    continue;
                try {
                    numbers.add(Integer.parseInt(name.substring(prefix.length(), name.length() - RECORDER.length())));
                } catch (NumberFormatException e) {
                    // another file of that pattern: not a copy this store made
                }
            }
            numbers.sort(Comparator.reverseOrder());
            int gone = 0;
            for (int i = keep; i < numbers.size(); i++) {
                Files.deleteIfExists(recorderFile(campaignId, numbers.get(i)));
                gone++;
            }
            return gone;
        } catch (IOException e) {
            throw new UncheckedIOException("SOSGSGMP: can't delete the older recorder copies in " + dir, e);
        }
    }

    private Path file(long campaignId, int number) {
        return dir.resolve(Long.toHexString(campaignId) + "-" + number + ENDING);
    }
}
