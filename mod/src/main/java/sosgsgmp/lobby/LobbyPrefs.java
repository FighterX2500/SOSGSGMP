package sosgsgmp.lobby;

import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import sosgsgmp.setup.MapOptions;

/**
 * What the lobby screens remember between sessions: the player's name, the last host address and port, the last
 * difficulty, player limit and map size, and the player key that identifies this player to a host over direct IP (player-slots.md §2). Stored as a plain
 * key=value file; a missing file gives the defaults. A setting that can't be read gets its default and leaves the others
 * as they are ({@link #damaged}): the key and whether reports go to the host don't hang on a mistyped port.
 */
public final class LobbyPrefs {

    public static final int DEFAULT_PORT = 47510;

    private static final int FORMAT = 1;

    public String name = "Player";
    public String address = "";
    public int port = DEFAULT_PORT;
    /** Key of the last difficulty mode; empty for the game's first. */
    public String difficulty = "";
    public int maxPlayers = 4;
    /** The host's last map size; one of the offered sizes. */
    public int mapSize = MapOptions.DEFAULT_SIZE;
    public long playerKey;
    /** This PC sends its logs and saves to the host when it joins (SOS-133); {@code reports=false} in the file stops it. */
    public boolean reports = true;
    /**
     * The key was made by this load, not read: it is who this player is in a campaign (SOS-64), so it must be saved
     * before any lobby uses it. Not stored.
     */
    public boolean keyIsNew;
    /** What in the file couldn't be read, one line each: keep a copy of it before saving. Not stored. */
    public final List<String> damaged = new ArrayList<>();

    private LobbyPrefs() {}

    /** The defaults, with a new player key. */
    public static LobbyPrefs defaults() {
        LobbyPrefs p = new LobbyPrefs();
        p.playerKey = new SecureRandom().nextLong();
        p.keyIsNew = true;
        return p;
    }

    /** Reads the file, or returns {@link #defaults()} when there is none. */
    public static LobbyPrefs load(Path file) throws IOException {
        if (!Files.isRegularFile(file))
            return defaults();
        LobbyPrefs p = new LobbyPrefs();
        Properties props = p.read(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
        int format = p.intOf(props, "format", FORMAT);
        if (format != FORMAT)
            p.damaged.add("format is " + format + "; this version reads " + FORMAT);
        p.name = props.getProperty("name", p.name);
        p.address = props.getProperty("address", p.address);
        p.port = p.intOf(props, "port", DEFAULT_PORT);
        p.difficulty = props.getProperty("difficulty", p.difficulty);
        p.maxPlayers = Math.clamp(p.intOf(props, "maxPlayers", p.maxPlayers), LobbySettings.MIN_PLAYERS, LobbySettings.MAX_PLAYERS);
        int size = p.intOf(props, "mapSize", p.mapSize);
        p.mapSize = MapOptions.isOfferedSize(size) ? size : MapOptions.DEFAULT_SIZE;
        Long key = p.longOf(props, "playerKey");
        p.playerKey = key == null ? new SecureRandom().nextLong() : key;
        p.keyIsNew = key == null;
        String reports = props.getProperty("reports");
        p.reports = reports == null || reports.strip().equalsIgnoreCase("true"); // anything else was meant to stop them
        return p;
    }

    /** The settings of {@code text} line by line, so a broken one costs only itself. */
    private Properties read(String text) throws IOException {
        Properties props = new Properties();
        for (String line : text.split("\r?\n")) {
            try {
                props.load(new StringReader(line));
            } catch (IllegalArgumentException e) {
                damaged.add("the line '" + line + "': " + e.getMessage());
            }
        }
        return props;
    }

    public void save(Path file) throws IOException {
        Properties props = new Properties();
        props.setProperty("format", Integer.toString(FORMAT));
        props.setProperty("name", name);
        props.setProperty("address", address);
        props.setProperty("port", Integer.toString(port));
        props.setProperty("difficulty", difficulty);
        props.setProperty("maxPlayers", Integer.toString(maxPlayers));
        props.setProperty("mapSize", Integer.toString(mapSize));
        props.setProperty("playerKey", Long.toString(playerKey));
        props.setProperty("reports", Boolean.toString(reports));
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        Path fresh = Files.createTempFile(folder, file.getFileName().toString(), ".tmp"); // a crash never leaves half a file
        try {
            try (Writer out = Files.newBufferedWriter(fresh, StandardCharsets.UTF_8)) {
                props.store(out, "SOS GSG MP lobby settings");
            }
            Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(fresh);
        }
    }

    /** Copies a file that couldn't be read whole beside itself, {@code <name>.damaged}; the copy's path. */
    public static Path keepDamaged(Path file) throws IOException {
        return Files.copy(file, file.resolveSibling(file.getFileName() + ".damaged"), StandardCopyOption.REPLACE_EXISTING);
    }

    /** A port typed by the player, or -1 when it isn't one (1 to 65535). */
    public static int parsePort(CharSequence text) {
        String s = text.toString().strip();
        if (s.isEmpty() || s.length() > 5)
            return -1;
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) < '0' || s.charAt(i) > '9')
                return -1;
        int port = Integer.parseInt(s);
        return port >= 1 && port <= 65535 ? port : -1;
    }

    private int intOf(Properties props, String key, int fallback) {
        Long v = longOf(props, key);
        if (v == null)
            return fallback;
        if (v == v.intValue())
            return v.intValue();
        damaged.add(key + " is " + v + ", out of range");
        return fallback;
    }

    /** The number at {@code key}, or null when there is none or it isn't one. */
    private Long longOf(Properties props, String key) {
        String v = props.getProperty(key);
        if (v == null)
            return null;
        try {
            return Long.valueOf(v.strip());
        } catch (NumberFormatException e) {
            damaged.add(key + " isn't a number");
            return null;
        }
    }
}
