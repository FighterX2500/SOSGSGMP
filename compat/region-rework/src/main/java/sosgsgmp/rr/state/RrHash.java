package sosgsgmp.rr.state;

import java.util.function.LongBinaryOperator;

/**
 * Mixing Region rework's world state into the engine's world hash (the section's {@code hash}, every 30 steps inside the
 * step): every value in index order, through the engine's mixer ({@code sosdet.ext.Mods::mix}, passed in so this stays
 * plain Java). Nothing here allocates.
 *
 * <p>Large, mostly empty boxes (the recipes, the optional consumption) are not walked every time: their owners keep a
 * digest, the sum of {@link #cell} over every cell that isn't 0, which a change updates by the difference
 * ({@link #change}) and a load recomputes ({@link #digest}). The sum doesn't depend on the order the cells changed in.
 */
public final class RrHash {

	private RrHash() {
	}

	public static long ints(long h, int[] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (int v : a)
			h = mix.applyAsLong(h, v);
		return h;
	}

	public static long ints2(long h, int[][] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (int[] v : a)
			h = ints(h, v, mix);
		return h;
	}

	public static long longs(long h, long[] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (long v : a)
			h = mix.applyAsLong(h, v);
		return h;
	}

	public static long longs2(long h, long[][] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (long[] v : a)
			h = longs(h, v, mix);
		return h;
	}

	public static long doubles(long h, double[] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (double v : a)
			h = mix.applyAsLong(h, Double.doubleToLongBits(v));
		return h;
	}

	public static long doubles2(long h, double[][] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (double[] v : a)
			h = doubles(h, v, mix);
		return h;
	}

	public static long booleans2(long h, boolean[][] a, LongBinaryOperator mix) {
		if (a == null)
			return mix.applyAsLong(h, -1);
		h = mix.applyAsLong(h, a.length);
		for (boolean[] row : a) {
			if (row == null) {
				h = mix.applyAsLong(h, -1);
				continue;
			}
			h = mix.applyAsLong(h, row.length);
			for (boolean v : row)
				h = mix.applyAsLong(h, v ? 1 : 0);
		}
		return h;
	}

	/** A cell's share of a digest: 0 for a cell that is 0, else a mix of its place and value (splitmix64's finaliser). */
	public static long cell(long place, int value) {
		if (value == 0)
			return 0;
		long z = place * 0x9E3779B97F4A7C15L + value;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	/** A digest after the cell at {@code place} went from {@code before} to {@code after}. */
	public static long change(long digest, long place, int before, int after) {
		return digest - cell(place, before) + cell(place, after);
	}

	/** The digest of a box, its cells numbered in index order. */
	public static long digest(byte[][][] a) {
		long d = 0;
		long place = 0;
		for (byte[][] x : a)
			for (byte[] y : x)
				for (byte v : y) {
					d += cell(place, v);
					place++;
				}
		return d;
	}

	/** As {@link #digest(byte[][][])}, a true cell counting as 1. */
	public static long digest(boolean[][][] a) {
		long d = 0;
		long place = 0;
		for (boolean[][] x : a)
			for (boolean[] y : x)
				for (boolean v : y) {
					d += cell(place, v ? 1 : 0);
					place++;
				}
		return d;
	}

	/** The place of cell [i][j][k] in a full box of sizes [*][b][c], as {@link #digest} numbers it. */
	public static long place(int i, int j, int k, int b, int c) {
		return ((long) i * b + j) * c + k;
	}
}
