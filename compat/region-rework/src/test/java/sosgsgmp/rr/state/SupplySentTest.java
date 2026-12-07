package sosgsgmp.rr.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * A city's supply totals: what is on its way is what the city sent less what the world took; a delivery the world takes
 * again (a report seen twice, which the engine gives the applier as nothing more) never makes the city send more; the
 * totals survive the city's save.
 */
public class SupplySentTest {

	@Test
	void whatIsOnItsWayIsSentLessReceived() {
		SupplySent sent = new SupplySent(4);
		sent.send(2, 50);
		assertEquals(50, sent.pending(2, 0));
		sent.send(2, 50);
		assertEquals(100, sent.pending(2, 0));
		assertEquals(50, sent.pending(2, 50)); // the first crate's report applied
		assertEquals(0, sent.pending(2, 100)); // both
		assertEquals(0, sent.pending(1, 0));
	}

	@Test
	void theWorldHavingTakenMoreThanTheCitySentIsNothingOnItsWay() {
		// a city loaded from a save older than the world's: its totals are below what the world took
		SupplySent sent = new SupplySent(2);
		sent.send(0, 30);
		assertEquals(0, sent.pending(0, 80));
	}

	@Test
	void aDeliveryCountedOnceStaysCountedOnce() {
		// the engine hands the world's applier only what a report's total grew by: a report seen twice adds 0
		SupplySent sent = new SupplySent(1);
		long received = 0;
		long[] reports = { 0, 50, 50, 50, 120, 120 };
		long applied = 0;
		for (long total : reports) {
			if (total > applied) {
				received += total - applied;
				applied = total;
			}
		}
		sent.send(0, 120);
		assertEquals(120, received);
		assertEquals(0, sent.pending(0, received));
	}

	@Test
	void theTotalsComeBackFromTheirBytes() throws IOException {
		SupplySent a = new SupplySent(3);
		a.send(0, 7);
		a.send(2, 1L << 40);
		SupplySent b = new SupplySent(3);
		b.fromBytes(a.toBytes());
		for (int i = 0; i < 3; i++)
			assertEquals(a.sent(i), b.sent(i));
		assertEquals(SupplySent.MAGIC, ByteBuffer.wrap(a.toBytes()).getInt(0));
	}

	@Test
	void anotherVersionOrOtherBytesAreRefused() {
		byte[] bytes = new SupplySent(1).toBytes();
		ByteBuffer.wrap(bytes).putInt(4, 9);
		IOException e = assertThrows(IOException.class, () -> new SupplySent(1).fromBytes(bytes));
		assertTrue(e.getMessage().contains("format version 9"), e.getMessage());
		assertThrows(IOException.class, () -> new SupplySent(1).fromBytes(new byte[] { 0, 0, 0, 1, 0, 0, 0, 1 }));
		byte[] good = new SupplySent(1).toBytes();
		assertThrows(IOException.class, () -> new SupplySent(1).fromBytes(Arrays.copyOf(good, good.length + 1)));
	}

	@Test
	void aSaveWithMoreResourcesDropsTheRest() throws IOException {
		SupplySent big = new SupplySent(5);
		big.send(4, 9);
		big.send(1, 3);
		SupplySent small = new SupplySent(2);
		small.fromBytes(big.toBytes());
		assertEquals(3, small.sent(1));
	}

	@Test
	void aNegativeDeliveryIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> new SupplySent(1).send(0, -1));
	}
}
