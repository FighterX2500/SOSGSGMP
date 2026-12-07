package prplegoo.regions.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import prplegoo.regions.persistence.data.RDDeficitData;
import prplegoo.regions.persistence.data.RDLogisticsData;
import prplegoo.regions.persistence.data.RDOptionalConsumptionData;
import prplegoo.regions.persistence.data.RDRecipeData;
import prplegoo.regions.persistence.data.RDSlaveryData;
import prplegoo.regions.persistence.data.RDUpgradesData;
import prplegoo.regions.persistence.data.ShipperData;

/**
 * Region rework's world data in the section, without Jackson: save, load, equal for every human and every region; the
 * large boxes written sparsely; a version this build doesn't know, a short or long block and a missing entry refused.
 */
public class RegionsSaveFormatTest {

	private static final int HUMANS = 3;
	private static final int RESOURCES = 4;

	private static Map<String, Object> everything() {
		double[][] newDeficits = new double[HUMANS][RESOURCES];
		int[][] deficits = new int[HUMANS][RESOURCES];
		int[][] oldDeficits = new int[HUMANS][RESOURCES];
		int[][] supplies = new int[HUMANS][RESOURCES];
		int[][] unresolved = new int[HUMANS][RESOURCES];
		double[] since = new double[HUMANS];
		long[][] received = new long[HUMANS][RESOURCES];
		int[][] register = new int[HUMANS][RESOURCES];
		for (int h = 0; h < HUMANS; h++) {
			since[h] = 10.5 * h;
			for (int r = 0; r < RESOURCES; r++) {
				newDeficits[h][r] = -0.25 * (h + 1) * r;
				deficits[h][r] = -10 * h - r;
				oldDeficits[h][r] = -100 * h + r;
				supplies[h][r] = 5 * h + r;
				unresolved[h][r] = h == 1 ? Integer.MIN_VALUE : -r;
				received[h][r] = 1L << (h + r + 33);
				register[h][r] = (h + r) % 7;
			}
		}
		Map<String, Object> data = new HashMap<>();
		data.put(RegionsSaveFormat.DEFICITS, new RDDeficitData(newDeficits, deficits, oldDeficits, supplies, unresolved, since, received));
		data.put(RegionsSaveFormat.SLAVERY, new RDSlaveryData(new boolean[][] { { true, false }, { false, true } }, new double[][] { { 1.5, -2 }, { 0, Double.NaN } }));
		byte[][][] recipes = new byte[5][4][3];
		recipes[1][2][0] = 2;
		recipes[4][3][2] = 1;
		data.put(RegionsSaveFormat.RECIPES, new RDRecipeData(recipes));
		data.put(RegionsSaveFormat.SHIPPER, new ShipperData(new double[] { 3, 4 }, new double[][] { { 4, 5 }, { 6, 7 } }, new int[][] { { 6 }, { 7 } }));
		boolean[][][] optional = new boolean[2][3][4];
		optional[0][2][3] = true;
		optional[1][0][0] = true;
		data.put(RegionsSaveFormat.OPTIONAL_CONSUMPTION, new RDOptionalConsumptionData(optional));
		data.put(RegionsSaveFormat.UPGRADES, new RDUpgradesData(new int[][] { { 1, 2, 3 }, { 0, 0, 1 } }));
		data.put(RegionsSaveFormat.LOGISTICS, new RDLogisticsData(new int[][] { { -1, 2 }, { 3, -1 } }, new double[][] { { 0.5, 1 }, { 2, 3 } }, register));
		return data;
	}

	@Test
	void everyHumanAndEveryRegionComeBackEqual() throws IOException {
		Map<String, Object> before = everything();
		Map<String, Object> after = RegionsSaveFormat.decode(RegionsSaveFormat.encode(before));
		assertEquals(before.keySet(), after.keySet());

		RDDeficitData d0 = (RDDeficitData) before.get(RegionsSaveFormat.DEFICITS);
		RDDeficitData d1 = (RDDeficitData) after.get(RegionsSaveFormat.DEFICITS);
		assertArrayEquals(d0.newDeficits, d1.newDeficits);
		assertArrayEquals(d0.deficits, d1.deficits);
		assertArrayEquals(d0.oldDeficits, d1.oldDeficits);
		assertArrayEquals(d0.supplies, d1.supplies);
		assertArrayEquals(d0.unresolvedDeficits, d1.unresolvedDeficits);
		assertArrayEquals(d0.since, d1.since);
		assertArrayEquals(d0.received, d1.received);

		RDSlaveryData s0 = (RDSlaveryData) before.get(RegionsSaveFormat.SLAVERY);
		RDSlaveryData s1 = (RDSlaveryData) after.get(RegionsSaveFormat.SLAVERY);
		assertArrayEquals(s0.selected, s1.selected);
		assertArrayEquals(s0.slaveDelivery, s1.slaveDelivery);

		assertArrayEquals(((RDRecipeData) before.get(RegionsSaveFormat.RECIPES)).enabledRecipeIndex,
				((RDRecipeData) after.get(RegionsSaveFormat.RECIPES)).enabledRecipeIndex);

		ShipperData h0 = (ShipperData) before.get(RegionsSaveFormat.SHIPPER);
		ShipperData h1 = (ShipperData) after.get(RegionsSaveFormat.SHIPPER);
		assertArrayEquals(h0.since, h1.since);
		assertArrayEquals(h0.resources, h1.resources);
		assertArrayEquals(h0.slaves, h1.slaves);

		assertArrayEquals(((RDOptionalConsumptionData) before.get(RegionsSaveFormat.OPTIONAL_CONSUMPTION)).enabled,
				((RDOptionalConsumptionData) after.get(RegionsSaveFormat.OPTIONAL_CONSUMPTION)).enabled);
		assertArrayEquals(((RDUpgradesData) before.get(RegionsSaveFormat.UPGRADES)).levels,
				((RDUpgradesData) after.get(RegionsSaveFormat.UPGRADES)).levels);

		RDLogisticsData l0 = (RDLogisticsData) before.get(RegionsSaveFormat.LOGISTICS);
		RDLogisticsData l1 = (RDLogisticsData) after.get(RegionsSaveFormat.LOGISTICS);
		assertArrayEquals(l0.electedResources, l1.electedResources);
		assertArrayEquals(l0.logisticsCapacity, l1.logisticsCapacity);
		assertArrayEquals(l0.register, l1.register);
	}

	@Test
	void theSameDataGivesTheSameBytes() {
		assertArrayEquals(RegionsSaveFormat.encode(everything()), RegionsSaveFormat.encode(everything()));
	}

	@Test
	void theFormatVersionComesFirstThenTheHumans() {
		byte[] bytes = RegionsSaveFormat.encode(everything());
		assertEquals(RegionsSaveFormat.VERSION, ByteBuffer.wrap(bytes).getInt(0));
		assertEquals(HUMANS, ByteBuffer.wrap(bytes).getInt(4));
	}

	@Test
	void theLargeBoxesAreWrittenSparsely() {
		Map<String, Object> small = everything();
		Map<String, Object> big = everything();
		big.put(RegionsSaveFormat.RECIPES, new RDRecipeData(new byte[200][50][50]));
		big.put(RegionsSaveFormat.OPTIONAL_CONSUMPTION, new RDOptionalConsumptionData(new boolean[200][50][50]));
		// 500,000 empty cells each: smaller than the small boxes, which hold 2 cells each
		assertTrue(RegionsSaveFormat.encode(big).length < RegionsSaveFormat.encode(small).length);
	}

	@Test
	void anUnknownVersionIsRefusedByName() throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			out.writeInt(1);
			out.writeInt(0);
		}
		IOException e = assertThrows(IOException.class, () -> RegionsSaveFormat.decode(bytes.toByteArray()));
		assertTrue(e.getMessage().contains("format version 1") && e.getMessage().contains("reads version 2"), e.getMessage());
	}

	@Test
	void aShortOrLongBlockIsRefused() {
		byte[] bytes = RegionsSaveFormat.encode(everything());
		assertThrows(IOException.class, () -> RegionsSaveFormat.decode(Arrays.copyOf(bytes, bytes.length - 3)));
		assertThrows(IOException.class, () -> RegionsSaveFormat.decode(Arrays.copyOf(bytes, bytes.length + 1)));
	}

	@Test
	void aMissingOrUnknownEntryIsRefused() {
		Map<String, Object> missing = everything();
		missing.remove(RegionsSaveFormat.SHIPPER);
		assertThrows(IllegalArgumentException.class, () -> RegionsSaveFormat.encode(missing));
		Map<String, Object> extra = everything();
		extra.put("class prplegoo.regions.persistence.data.SellingData", new Object());
		assertThrows(IllegalArgumentException.class, () -> RegionsSaveFormat.encode(extra));
	}

	@Test
	void perHumanArraysOfDifferentCountsAreRefused() {
		Map<String, Object> data = everything();
		RDLogisticsData l = (RDLogisticsData) data.get(RegionsSaveFormat.LOGISTICS);
		data.put(RegionsSaveFormat.LOGISTICS, new RDLogisticsData(l.electedResources, l.logisticsCapacity, new int[HUMANS + 1][RESOURCES]));
		assertThrows(IllegalArgumentException.class, () -> RegionsSaveFormat.encode(data));
	}
}
