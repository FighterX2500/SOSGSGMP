package sosgsgmp.log;

import java.nio.file.Path;

/**
 * A session's logs on this PC (SOS-246, SOS-248), opened at Host or Join and carried by the lobby and the setup into
 * the game and through a hot-join's restart: the playtest log, and the recorder (null when its file couldn't be made).
 * The sessions only carry it; the menu's classes write and close it. Plain Java.
 */
public final class SessionLog {

    private final PlayLog text;
    private final Recorder recorder;
    private final Path lastSession;

    public SessionLog(PlayLog text, Recorder recorder) {
        this(text, recorder, null);
    }

    /**
     * {@code lastSession}: the recorder's copy of this PC's last session, made at this Host or Join because that
     * session's game ended without its session's end (a crash, a closed window), or null: its log beside it, and the copy,
     * go to the host with this session's reports (session N3, 2026-11-29).
     */
    public SessionLog(PlayLog text, Recorder recorder, Path lastSession) {
        this.text = text;
        this.recorder = recorder;
        this.lastSession = lastSession;
    }

    /** The recorder's copy of the last session, which ended without its session's end, or null. */
    public Path lastSession() {
        return lastSession;
    }

    public PlayLog text() {
        return text;
    }

    /** The recorder, or null. */
    public Recorder recorder() {
        return recorder;
    }

    /** Both close: nothing more is written. */
    public void close() {
        text.close();
        if (recorder != null)
            recorder.close();
    }
}
