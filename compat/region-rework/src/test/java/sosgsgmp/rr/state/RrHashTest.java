package sosgsgmp.rr.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.function.LongBinaryOperator;

import org.junit.jupiter.api.Test;

/** The world hash of Region rework's state: equal state, equal hash; a change shows; a digest kept by changes matches one recomputed. */
public class RrHashTest {

	/** FNV-1a over a value's 8 bytes, as the engine's mixer. */
	private static final LongBinaryOperator MIX = (h, v) -> {
		for (int b = 0; b < 8; b++) {
			h ^= (v >>> (8 * b)) & 0xff;
			h *= 0x100000001b3L;
		}
		return h;
	};

	@Test
	void equalStateHashesEqualAndAChangeShows() {
		int[][] a = { { 1, 2 }, { 3 } };
		int[][] b = { { 1, 2 }, { 3 } };
		assertEquals(RrHash.ints2(7, a, MIX), RrHash.ints2(7, b, MIX));
		b[1][0] = 4;
		assertNotEquals(RrHash.ints2(7, a, MIX), RrHash.ints2(7, b, MIX));
		// the same values cut into other rows are another state
		assertNotEquals(RrHash.ints2(7, new int[][] { { 1 }, { 2, 3 } }, MIX), RrHash.ints2(7, a, MIX));
		double[][] d = { { 0.5, -0.0 } };
		assertNotEquals(RrHash.doubles2(7, d, MIX), RrHash.doubles2(7, new double[][] { { 0.5, 0.0 } }, MIX));
		assertNotEquals(RrHash.booleans2(7, new boolean[][] { { true } }, MIX), RrHash.booleans2(7, new boolean[][] { { false } }, MIX));
		assertNotEquals(RrHash.longs2(7, new long[][] { { 1L << 40 } }, MIX), RrHash.longs2(7, new long[][] { { 0 } }, MIX));
	}

	@Test
	void aDigestKeptByChangesMatchesOneRecomputed() {
		byte[][][] box = new byte[4][5][6];
		long digest = RrHash.digest(box);
		assertEquals(0, digest);
		int[][] changes = { { 1, 2, 3, 5 }, { 3, 4, 5, 1 }, { 1, 2, 3, 0 }, { 0, 0, 0, 2 }, { 3, 4, 5, 2 } };
		for (int[] c : changes) {
			byte before = box[c[0]][c[1]][c[2]];
			box[c[0]][c[1]][c[2]] = (byte) c[3];
			digest = RrHash.change(digest, RrHash.place(c[0], c[1], c[2], 5, 6), before, c[3]);
		}
		assertEquals(RrHash.digest(box), digest);
		assertNotEquals(0, digest);
	}

	@Test
	void aBooleanDigestMatchesTheSameBoxAsBytes() {
		boolean[][][] box = new boolean[2][3][4];
		byte[][][] bytes = new byte[2][3][4];
		box[1][2][3] = true;
		bytes[1][2][3] = 1;
		box[0][1][0] = true;
		bytes[0][1][0] = 1;
		assertEquals(RrHash.digest(bytes), RrHash.digest(box));
	}

	@Test
	void theDigestDependsOnThePlaceNotOnlyTheValues() {
		byte[][][] a = new byte[2][2][2];
		byte[][][] b = new byte[2][2][2];
		a[0][0][1] = 1;
		b[0][1][0] = 1;
		assertNotEquals(RrHash.digest(a), RrHash.digest(b));
	}
}
