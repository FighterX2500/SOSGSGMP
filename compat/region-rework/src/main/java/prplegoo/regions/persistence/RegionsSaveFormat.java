package prplegoo.regions.persistence;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;

import prplegoo.regions.persistence.data.RDDeficitData;
import prplegoo.regions.persistence.data.RDLogisticsData;
import prplegoo.regions.persistence.data.RDOptionalConsumptionData;
import prplegoo.regions.persistence.data.RDRecipeData;
import prplegoo.regions.persistence.data.RDSlaveryData;
import prplegoo.regions.persistence.data.RDUpgradesData;
import prplegoo.regions.persistence.data.ShipperData;

/**
 * SOS GSG MP: Region rework's save format for Region rework's world data, in place of its Jackson JSON (ADR 0013). Plain
 * Java, no game class: the bytes are the engine's world section {@code sosgsgmp-rr.world} (sosgsgmp.rr.mp.RrSection).
 *
 * <p>Version 2, the only one read (version 1 was the script-save format of the compat's first, unreleased build): the
 * format version (int); then the humans: their number (int) and, for each human slice in order, its deficits (new
 * deficits, deficits, old deficits, supplies, unresolved deficits, the time since the last resolution, the supplies
 * received in total) and its logistics register; then the per-region data in a fixed order: slavery (choices, delivery),
 * recipes, shipper, optional consumption, upgrades, logistics (choices, capacity). An array is a presence flag, its
 * length and its items. The recipes and the optional consumption, mostly empty and large, are written as their sizes
 * and the cells that aren't 0. {@link #decode} reads exactly that back; any other version is refused with the reason.
 *
 * <p>Every entry is required: the section always writes all seven of Region rework's systems. They are keyed as Region
 * rework keys them ({@code XData.class.toString()}).
 */
public final class RegionsSaveFormat {

	public static final int VERSION = 2;

	public static final String SLAVERY = RDSlaveryData.class.toString();
	public static final String RECIPES = RDRecipeData.class.toString();
	public static final String DEFICITS = RDDeficitData.class.toString();
	public static final String SHIPPER = ShipperData.class.toString();
	public static final String OPTIONAL_CONSUMPTION = RDOptionalConsumptionData.class.toString();
	public static final String UPGRADES = RDUpgradesData.class.toString();
	public static final String LOGISTICS = RDLogisticsData.class.toString();

	private RegionsSaveFormat() {
	}

	/** The bytes for Region rework's world data, keyed as Region rework keys it. Fails fast on a missing or odd entry. */
	public static byte[] encode(Map<String, Object> data) {
		RDDeficitData deficits = (RDDeficitData) required(data, DEFICITS);
		RDLogisticsData logistics = (RDLogisticsData) required(data, LOGISTICS);
		RDSlaveryData slavery = (RDSlaveryData) required(data, SLAVERY);
		RDRecipeData recipes = (RDRecipeData) required(data, RECIPES);
		ShipperData shipper = (ShipperData) required(data, SHIPPER);
		RDOptionalConsumptionData optional = (RDOptionalConsumptionData) required(data, OPTIONAL_CONSUMPTION);
		RDUpgradesData upgrades = (RDUpgradesData) required(data, UPGRADES);
		if (data.size() != 7)
			throw new IllegalArgumentException("SOSGSGMP-RR: no save format for Region rework data " + data.keySet());
		int humans = deficits.since.length;
		if (deficits.newDeficits.length != humans || deficits.deficits.length != humans || deficits.oldDeficits.length != humans
				|| deficits.supplies.length != humans || deficits.unresolvedDeficits.length != humans
				|| deficits.received.length != humans || logistics.register.length != humans)
			throw new IllegalArgumentException("SOSGSGMP-RR: Region rework's per-human data has no common number of humans");
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			out.writeInt(VERSION);
			out.writeInt(humans);
			for (int h = 0; h < humans; h++) {
				doubles(out, deficits.newDeficits[h]);
				ints(out, deficits.deficits[h]);
				ints(out, deficits.oldDeficits[h]);
				ints(out, deficits.supplies[h]);
				ints(out, deficits.unresolvedDeficits[h]);
				out.writeDouble(deficits.since[h]);
				longs(out, deficits.received[h]);
				ints(out, logistics.register[h]);
			}
			booleans2(out, slavery.selected);
			doubles2(out, slavery.slaveDelivery);
			sparseBytes3(out, recipes.enabledRecipeIndex);
			doubles(out, shipper.since);
			doubles2(out, shipper.resources);
			ints2(out, shipper.slaves);
			sparseBooleans3(out, optional.enabled);
			ints2(out, upgrades.levels);
			ints2(out, logistics.electedResources);
			doubles2(out, logistics.logisticsCapacity);
		} catch (IOException e) {
			throw new UncheckedIOException("SOSGSGMP-RR: can't write to memory", e);
		}
		return bytes.toByteArray();
	}

	/** Reads what {@link #encode} wrote, keyed as Region rework keys it, every entry present. */
	public static Map<String, Object> decode(byte[] bytes) throws IOException {
		Map<String, Object> data = new HashMap<>();
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
			int version = in.readInt();
			if (version != VERSION)
				throw new IOException("SOS GSG MP: Region rework can't read this save's Region rework data: format version "
						+ version + ", and this build reads version " + VERSION + ". Load it with the build that saved it.");
			int humans = in.readInt();
			if (humans < 0 || humans > 4096)
				throw new IOException("SOSGSGMP-RR: " + humans + " humans in the Region rework save data");
			double[][] newDeficits = new double[humans][];
			int[][] deficits = new int[humans][];
			int[][] oldDeficits = new int[humans][];
			int[][] supplies = new int[humans][];
			int[][] unresolved = new int[humans][];
			double[] since = new double[humans];
			long[][] received = new long[humans][];
			int[][] register = new int[humans][];
			for (int h = 0; h < humans; h++) {
				newDeficits[h] = doubles(in);
				deficits[h] = ints(in);
				oldDeficits[h] = ints(in);
				supplies[h] = ints(in);
				unresolved[h] = ints(in);
				since[h] = in.readDouble();
				received[h] = longs(in);
				register[h] = ints(in);
			}
			data.put(DEFICITS, new RDDeficitData(newDeficits, deficits, oldDeficits, supplies, unresolved, since, received));
			data.put(SLAVERY, new RDSlaveryData(booleans2(in), doubles2(in)));
			data.put(RECIPES, new RDRecipeData(sparseBytes3(in)));
			data.put(SHIPPER, new ShipperData(doubles(in), doubles2(in), ints2(in)));
			data.put(OPTIONAL_CONSUMPTION, new RDOptionalConsumptionData(sparseBooleans3(in)));
			data.put(UPGRADES, new RDUpgradesData(ints2(in)));
			int[][] elected = ints2(in);
			data.put(LOGISTICS, new RDLogisticsData(elected, doubles2(in), register));
			if (in.available() != 0)
				throw new IOException("SOSGSGMP-RR: " + in.available() + " bytes left over in the Region rework save data");
		}
		return data;
	}

	private static Object required(Map<String, Object> data, String key) {
		Object value = data.get(key);
		if (value == null)
			throw new IllegalArgumentException("SOSGSGMP-RR: no Region rework data '" + key + "' to save");
		return value;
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

	private static void longs(DataOutputStream out, long[] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (long v : a)
			out.writeLong(v);
	}

	private static long[] longs(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		long[] a = new long[n];
		for (int i = 0; i < n; i++)
			a[i] = in.readLong();
		return a;
	}

	private static void booleans2(DataOutputStream out, boolean[][] a) throws IOException {
		if (!present(out, a))
			return;
		out.writeInt(a.length);
		for (boolean[] b : a) {
			if (!present(out, b))
				continue;
			out.writeInt(b.length);
			for (boolean v : b)
				out.writeBoolean(v);
		}
	}

	private static boolean[][] booleans2(DataInputStream in) throws IOException {
		int n = length(in);
		if (n < 0)
			return null;
		boolean[][] a = new boolean[n][];
		for (int i = 0; i < n; i++) {
			int m = length(in);
			if (m < 0)
				continue;
			a[i] = new boolean[m];
			for (int j = 0; j < m; j++)
				a[i][j] = in.readBoolean();
		}
		return a;
	}

	/** A full box of sizes a x b x c (no null inside): its sizes, the number of cells not 0, then each as i, j, k, value. */
	private static void sparseBytes3(DataOutputStream out, byte[][][] a) throws IOException {
		if (!present(out, a))
			return;
		int b = a.length == 0 ? 0 : a[0].length;
		int c = b == 0 ? 0 : a[0][0].length;
		int count = 0;
		for (byte[][] x : a) {
			if (x == null || x.length != b)
				throw new IllegalArgumentException("SOSGSGMP-RR: the recipes aren't a full box");
			for (byte[] y : x) {
				if (y == null || y.length != c)
					throw new IllegalArgumentException("SOSGSGMP-RR: the recipes aren't a full box");
				for (byte v : y)
					if (v != 0)
						count++;
			}
		}
		out.writeInt(a.length);
		out.writeInt(b);
		out.writeInt(c);
		out.writeInt(count);
		for (int i = 0; i < a.length; i++)
			for (int j = 0; j < b; j++)
				for (int k = 0; k < c; k++)
					if (a[i][j][k] != 0) {
						out.writeInt(i);
						out.writeInt(j);
						out.writeInt(k);
						out.writeByte(a[i][j][k]);
					}
	}

	private static byte[][][] sparseBytes3(DataInputStream in) throws IOException {
		if (!in.readBoolean())
			return null;
		int[] size = box(in);
		byte[][][] a = new byte[size[0]][size[1]][size[2]];
		int count = in.readInt();
		if (count < 0 || count > in.available())
			throw new IOException("SOSGSGMP-RR: bad count " + count + " in the Region rework save data");
		for (int n = 0; n < count; n++) {
			int i = in.readInt();
			int j = in.readInt();
			int k = in.readInt();
			cell(size, i, j, k);
			a[i][j][k] = in.readByte();
		}
		return a;
	}

	/** As {@link #sparseBytes3}, for true cells: each as i, j, k. */
	private static void sparseBooleans3(DataOutputStream out, boolean[][][] a) throws IOException {
		if (!present(out, a))
			return;
		int b = a.length == 0 ? 0 : a[0].length;
		int c = b == 0 ? 0 : a[0][0].length;
		int count = 0;
		for (boolean[][] x : a) {
			if (x == null || x.length != b)
				throw new IllegalArgumentException("SOSGSGMP-RR: the optional consumption isn't a full box");
			for (boolean[] y : x) {
				if (y == null || y.length != c)
					throw new IllegalArgumentException("SOSGSGMP-RR: the optional consumption isn't a full box");
				for (boolean v : y)
					if (v)
						count++;
			}
		}
		out.writeInt(a.length);
		out.writeInt(b);
		out.writeInt(c);
		out.writeInt(count);
		for (int i = 0; i < a.length; i++)
			for (int j = 0; j < b; j++)
				for (int k = 0; k < c; k++)
					if (a[i][j][k]) {
						out.writeInt(i);
						out.writeInt(j);
						out.writeInt(k);
					}
	}

	private static boolean[][][] sparseBooleans3(DataInputStream in) throws IOException {
		if (!in.readBoolean())
			return null;
		int[] size = box(in);
		boolean[][][] a = new boolean[size[0]][size[1]][size[2]];
		int count = in.readInt();
		if (count < 0 || count > in.available())
			throw new IOException("SOSGSGMP-RR: bad count " + count + " in the Region rework save data");
		for (int n = 0; n < count; n++) {
			int i = in.readInt();
			int j = in.readInt();
			int k = in.readInt();
			cell(size, i, j, k);
			a[i][j][k] = true;
		}
		return a;
	}

	private static int[] box(DataInputStream in) throws IOException {
		int[] size = { in.readInt(), in.readInt(), in.readInt() };
		long cells = (long) size[0] * size[1] * size[2];
		if (size[0] < 0 || size[1] < 0 || size[2] < 0 || cells > Integer.MAX_VALUE)
			throw new IOException("SOSGSGMP-RR: bad sizes " + size[0] + " x " + size[1] + " x " + size[2] + " in the Region rework save data");
		return size;
	}

	private static void cell(int[] size, int i, int j, int k) throws IOException {
		if (i < 0 || i >= size[0] || j < 0 || j >= size[1] || k < 0 || k >= size[2])
			throw new IOException("SOSGSGMP-RR: cell " + i + ", " + j + ", " + k + " outside the Region rework save data's sizes");
	}
}
