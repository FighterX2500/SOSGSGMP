package prplegoo.regions.persistence;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import prplegoo.regions.persistence.data.RDDeficitData;
import prplegoo.regions.persistence.data.RDLogisticsData;
import prplegoo.regions.persistence.data.RDOptionalConsumptionData;
import prplegoo.regions.persistence.data.RDRecipeData;
import prplegoo.regions.persistence.data.RDSlaveryData;
import prplegoo.regions.persistence.data.RDUpgradesData;
import prplegoo.regions.persistence.data.ShipperData;

/**
 * SOS GSG MP: Region rework's save format for Region rework's data, in place of its Jackson JSON (ADR
 * region-rework-compat). Plain Java, no game class: the bytes go into the game's save through FilePutterApi.
 *
 * <p>Version 1: the format version (int), the number of entries (int), then per entry its tag (UTF) and its fields in
 * declaration order. An array is a presence flag, its length and its items; a map a presence flag, its size and its
 * entries in key order (never a HashMap's order, so the same data gives the same bytes on every PC). Entries are
 * written in the fixed order of {@link #TAGS}. {@link #decode} reads exactly that back, and refuses any other version.
 *
 * <p>Region rework keys each entry by its data class (`XData.class.toString()`); the format writes a short tag of its
 * own instead, so renaming a class doesn't change saves. M7 moves this into the engine's world section, per human.
 */
public final class RegionsSaveFormat {

	public static final int VERSION = 1;

	/** Tags in write order, with Region rework's key for each. */
	private static final String[][] TAGS = {
			{ "slavery", RDSlaveryData.class.toString() },
			{ "recipes", RDRecipeData.class.toString() },
			{ "deficits", RDDeficitData.class.toString() },
			{ "shipper", ShipperData.class.toString() },
			{ "optionalConsumption", RDOptionalConsumptionData.class.toString() },
			{ "upgrades", RDUpgradesData.class.toString() },
			{ "logistics", RDLogisticsData.class.toString() },
	};

	private RegionsSaveFormat() {
	}

	/** The bytes for Region rework's data, keyed as Region rework keys it. Fails fast on a key it doesn't know. */
	public static byte[] encode(Map<String, Object> data) {
		for (String key : data.keySet()) {
			if (tagOf(key) == null)
				throw new IllegalArgumentException("SOSGSGMP-RR: no save format for Region rework data '" + key + "'");
		}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			out.writeInt(VERSION);
			int count = 0;
			for (String[] tag : TAGS)
				if (data.get(tag[1]) != null)
					count++;
			out.writeInt(count);
			for (String[] tag : TAGS) {
				Object value = data.get(tag[1]);
				if (value == null)
					continue;
				out.writeUTF(tag[0]);
				write(out, tag[0], value);
			}
		} catch (IOException e) {
			throw new UncheckedIOException("SOSGSGMP-RR: can't write to memory", e);
		}
		return bytes.toByteArray();
	}

	/** Reads what {@link #encode} wrote, keyed as Region rework keys it; an entry not in the save is absent. */
	public static Map<String, Object> decode(byte[] bytes) throws IOException {
		if (bytes.length >= 1 && bytes[0] == '{')
			throw new IOException("SOS GSG MP: Region rework can't read this save's Region rework data: it was written by "
					+ "the Workshop Region rework (as JSON). Load the save with that mod instead.");
		Map<String, Object> data = new HashMap<>();
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
			int version = in.readInt();
			if (version != VERSION)
				throw new IOException("SOS GSG MP: Region rework can't read this save's Region rework data: format version "
						+ version + ", and this build reads version " + VERSION + ". Load it with the build that saved it.");
			int count = in.readInt();
			for (int i = 0; i < count; i++) {
				String tag = in.readUTF();
				String key = keyOf(tag);
				if (key == null)
					throw new IOException("SOSGSGMP-RR: unknown entry '" + tag + "' in the Region rework save data");
				if (data.put(key, read(in, tag)) != null)
					throw new IOException("SOSGSGMP-RR: entry '" + tag + "' twice in the Region rework save data");
			}
			if (in.available() != 0)
				throw new IOException("SOSGSGMP-RR: " + in.available() + " bytes left over in the Region rework save data");
		}
		return data;
	}

	private static String tagOf(String key) {
		for (String[] tag : TAGS)
			if (tag[1].equals(key))
				return tag[0];
		return null;
	}

	private static String keyOf(String tag) {
		for (String[] t : TAGS)
			if (t[0].equals(tag))
				return t[1];
		return null;
	}

	// ------------------------------------------------------------ entries, field by field

	private static void write(DataOutputStream out, String tag, Object value) throws IOException {
		switch (tag) {
		case "slavery" -> {
			RDSlaveryData d = (RDSlaveryData) value;
			slaves(out, d.data);
			doubles2(out, d.slaveDelivery);
		}
		case "recipes" -> bytes3(out, ((RDRecipeData) value).enabledRecipeIndex);
		case "deficits" -> {
			RDDeficitData d = (RDDeficitData) value;
			doubles(out, d.newDeficits);
			ints(out, d.deficits);
			ints(out, d.oldDeficits);
			ints(out, d.supplies);
			ints(out, d.unresolvedDeficits);
			out.writeDouble(d.since);
		}
		case "shipper" -> {
			ShipperData d = (ShipperData) value;
			doubles(out, d.since);
			doubles2(out, d.resources);
			ints2(out, d.slaves);
		}
		case "optionalConsumption" -> booleans3(out, ((RDOptionalConsumptionData) value).enabled);
		case "upgrades" -> ints2(out, ((RDUpgradesData) value).levels);
		case "logistics" -> {
			RDLogisticsData d = (RDLogisticsData) value;
			ints2(out, d.electedResources);
			doubles2(out, d.logisticsCapacity);
			ints(out, d.register);
		}
		default -> throw new IllegalStateException("SOSGSGMP-RR: no writer for " + tag);
		}
	}

	private static Object read(DataInputStream in, String tag) throws IOException {
		return switch (tag) {
		case "slavery" -> new RDSlaveryData(slaves(in), doubles2(in));
		case "recipes" -> new RDRecipeData(bytes3(in));
		case "deficits" -> new RDDeficitData(doubles(in), ints(in), ints(in), ints(in), ints(in), in.readDouble());
		case "shipper" -> new ShipperData(doubles(in), doubles2(in), ints2(in));
		case "optionalConsumption" -> new RDOptionalConsumptionData(booleans3(in));
		case "upgrades" -> new RDUpgradesData(ints2(in));
		case "logistics" -> new RDLogisticsData(ints2(in), doubles2(in), ints(in));
		default -> throw new IOException("SOSGSGMP-RR: no reader for " + tag);
		};
	}

	// ------------------------------------------------------------ values

	private static boolean present(DataOutputStream out, Object o) throws IOException {
		out.writeBoolean(o != null);
		return o != null;
	}

	private static int length(DataInputStream in) throws IOException {
		if (!in.readBoolean())
			return -1;
		int n = in.readInt();
		if (n < 0 || n > in.available())
			throw new IOException("SOSGSGMP-RR: bad length " + n + " in the Region rework save data");
		return n;
	}

	private static void doubles(DataOutputStream out, double[] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (double v : a)
			out.writeDouble(v);
	}

	private static double[] doubles(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		double[] a = new double[n];
		for (int i = 0; i < n; i++)
			a[i] = in.readDouble();
		return a;
	}

	private static void doubles2(DataOutputStream out, double[][] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (double[] v : a)
			doubles(out, v);
	}

	private static double[][] doubles2(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		double[][] a = new double[n][];
		for (int i = 0; i < n; i++)
			a[i] = doubles(in);
		return a;
	}

	private static void ints(DataOutputStream out, int[] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (int v : a)
			out.writeInt(v);
	}

	private static int[] ints(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		int[] a = new int[n];
		for (int i = 0; i < n; i++)
			a[i] = in.readInt();
		return a;
	}

	private static void ints2(DataOutputStream out, int[][] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (int[] v : a)
			ints(out, v);
	}

	private static int[][] ints2(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		int[][] a = new int[n][];
		for (int i = 0; i < n; i++)
			a[i] = ints(in);
		return a;
	}

	private static void bytes3(DataOutputStream out, byte[][][] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (byte[][] b : a) {
			if (!present(out, b))
				continue;
			out.writeInt(b.length);
			for (byte[] c : b) {
				if (!present(out, c))
					continue;
				out.writeInt(c.length);
				out.write(c);
			}
		}
	}

	private static byte[][][] bytes3(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		byte[][][] a = new byte[n][][];
		for (int i = 0; i < n; i++) {
			int m = length(in);
			if (m < 0)
				continue;
			a[i] = new byte[m][];
			for (int j = 0; j < m; j++) {
				int k = length(in);
				if (k < 0)
					continue;
				a[i][j] = new byte[k];
				in.readFully(a[i][j]);
			}
		}
		return a;
	}

	private static void booleans3(DataOutputStream out, boolean[][][] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (boolean[][] b : a) {
			if (!present(out, b))
				continue;
			out.writeInt(b.length);
			for (boolean[] c : b) {
				if (!present(out, c))
					continue;
				out.writeInt(c.length);
				for (boolean v : c)
					out.writeBoolean(v);
			}
		}
	}

	private static boolean[][][] booleans3(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		boolean[][][] a = new boolean[n][][];
		for (int i = 0; i < n; i++) {
			int m = length(in);
			if (m < 0)
				continue;
			a[i] = new boolean[m][];
			for (int j = 0; j < m; j++) {
				int k = length(in);
				if (k < 0)
					continue;
				a[i][j] = new boolean[k];
				for (int x = 0; x < k; x++)
					a[i][j][x] = in.readBoolean();
			}
		}
		return a;
	}

	/** Region rework's slave choices: region, then race, then a choice; null values kept as a third state. */
	private static void slaves(DataOutputStream out, HashMap<Integer, HashMap<Integer, Boolean>> map) throws IOException {
		if (!present(out, map))
			return;
		TreeMap<Integer, HashMap<Integer, Boolean>> sorted = new TreeMap<>(map);
		out.writeInt(sorted.size());
		for (Map.Entry<Integer, HashMap<Integer, Boolean>> region : sorted.entrySet()) {
			out.writeInt(region.getKey());
			if (!present(out, region.getValue()))
				continue;
			TreeMap<Integer, Boolean> races = new TreeMap<>(region.getValue());
			out.writeInt(races.size());
			for (Map.Entry<Integer, Boolean> race : races.entrySet()) {
				out.writeInt(race.getKey());
				out.writeByte(race.getValue() == null ? 2 : race.getValue() ? 1 : 0);
			}
		}
	}

	private static HashMap<Integer, HashMap<Integer, Boolean>> slaves(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		HashMap<Integer, HashMap<Integer, Boolean>> map = new HashMap<>();
		for (int i = 0; i < n; i++) {
			int region = in.readInt();
			int m = length(in);
			if (m < 0) {
				map.put(region, null);
				continue;
			}
			HashMap<Integer, Boolean> races = new HashMap<>();
			for (int j = 0; j < m; j++) {
				int race = in.readInt();
				byte v = in.readByte();
				if (v < 0 || v > 2)
					throw new IOException("SOSGSGMP-RR: bad slave choice " + v + " in the Region rework save data");
				races.put(race, v == 2 ? null : v == 1);
			}
			map.put(region, races);
		}
		return map;
	}
}
