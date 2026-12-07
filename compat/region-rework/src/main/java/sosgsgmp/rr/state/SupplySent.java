package sosgsgmp.rr.state;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;

/**
 * A city's supply deliveries to the world (the supply building's crates), in total per resource: city state, kept with
 * the city's save (Region rework's script save) and the same on every PC that runs the city. The world keeps what it took
 * in total per human ({@code RDDeficits}' received supplies); the difference is on its way, sent by the city but not yet
 * applied (the engine's crossing applies it with the city's next report), so the city must not send it again.
 *
 * <p>Its bytes: {@link #MAGIC}, the format version, the number of totals, the totals.
 */
public final class SupplySent {

	/** "RRS1": never the length of an older script save's data, so the two are told apart. */
	public static final int MAGIC = 0x52525331;
	public static final int VERSION = 1;

	private final long[] sent;

	public SupplySent(int size) {
		if (size < 1)
			throw new IllegalArgumentException("SOSGSGMP-RR: supply totals of size " + size);
		sent = new long[size];
	}

	public int size() {
		return sent.length;
	}

	/** The city sends {@code amount} (0 or more) of resource {@code i}. */
	public void send(int i, long amount) {
		if (amount < 0)
			throw new IllegalArgumentException("SOSGSGMP-RR: a supply delivery of " + amount);
		sent[i] += amount;
	}

	public long sent(int i) {
		return sent[i];
	}

	/**
	 * What the city sent of resource {@code i} that the world hasn't taken, given what the world took in total; never
	 * below 0 (a city loaded from a save older than the world's).
	 */
	public long pending(int i, long received) {
		return Math.max(0, sent[i] - received);
	}

	public void clear() {
		Arrays.fill(sent, 0);
	}

	public byte[] toBytes() {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			out.writeInt(MAGIC);
			out.writeInt(VERSION);
			out.writeInt(sent.length);
			for (long v : sent)
				out.writeLong(v);
		} catch (IOException e) {
			throw new UncheckedIOException("SOSGSGMP-RR: can't write to memory", e);
		}
		return bytes.toByteArray();
	}

	/** Replaces the totals with what {@link #toBytes} wrote; a total past this size is dropped, a missing one is 0. */
	public void fromBytes(byte[] bytes) throws IOException {
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
			if (in.readInt() != MAGIC)
				throw new IOException("SOSGSGMP-RR: not the city's supply totals");
			int version = in.readInt();
			if (version != VERSION)
				throw new IOException("SOS GSG MP: Region rework can't read this save's supply totals: format version " + version
						+ ", and this build reads version " + VERSION + ". Load it with the build that saved it.");
			int n = in.readInt();
			if (n < 0 || n > in.available() / 8)
				throw new IOException("SOSGSGMP-RR: " + n + " supply totals in the save");
			clear();
			for (int i = 0; i < n; i++) {
				long v = in.readLong();
				if (v < 0)
					throw new IOException("SOSGSGMP-RR: a supply total of " + v + " in the save");
				if (i < sent.length)
					sent[i] = v;
			}
			if (in.available() != 0)
				throw new IOException("SOSGSGMP-RR: " + in.available() + " bytes after the supply totals");
		}
	}
}
