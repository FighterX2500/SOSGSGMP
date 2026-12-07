package prplegoo.regions.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import prplegoo.regions.persistence.data.RDDeficitData;
import prplegoo.regions.persistence.data.RDLogisticsData;
import prplegoo.regions.persistence.data.RDOptionalConsumptionData;
import prplegoo.regions.persistence.data.RDRecipeData;
import prplegoo.regions.persistence.data.RDSlaveryData;
import prplegoo.regions.persistence.data.RDUpgradesData;
import prplegoo.regions.persistence.data.ShipperData;

/** Region rework's data without Jackson: save, load, equal; a version this build doesn't know is refused. */
public class RegionsSaveFormatTest {

	private static HashMap<Integer, HashMap<Integer, Boolean>> slaves(int regions) {
		HashMap<Integer, HashMap<Integer, Boolean>> map = new HashMap<>();
		for (int r = regions - 1; r >= 0; r--) {
			HashMap<Integer, Boolean> races = new HashMap<>();
			for (int race = 0; race < 3; race++)
				races.put(race, (r + race) % 2 == 0);
			map.put(r * 7, races);
		}
		map.get(0).put(9, null);
		map.put(100, null);
		return map;
	}

	private static Map<String, Object> everything() {
		Map<String, Object> data = new HashMap<>();
		data.put(RDSlaveryData.class.toString(), new RDSlaveryData(slaves(5), new double[][] { { 1.5, -2 }, null, {} }));
		data.put(RDRecipeData.class.toString(), new RDRecipeData(new byte[][][] { { { 1, 2 }, null }, null, {} }));
		data.put(RDDeficitData.class.toString(), new RDDeficitData(new double[] { 0.25, Double.NaN }, new int[] { 1 }, null, new int[0],
				new int[] { Integer.MIN_VALUE, Integer.MAX_VALUE }, 12.5));
		data.put(ShipperData.class.toString(), new ShipperData(new double[] { 3 }, new double[][] { { 4, 5 } }, new int[][] { { 6 }, null }));
		data.put(RDOptionalConsumptionData.class.toString(), new RDOptionalConsumptionData(new boolean[][][] { { { true, false }, {} }, null }));
		data.put(RDUpgradesData.class.toString(), new RDUpgradesData(new int[][] { { 1, 2, 3 } }));
		data.put(RDLogisticsData.class.toString(), new RDLogisticsData(new int[][] { { -1 } }, new double[][] { { 0.5 } }, new int[] { 7, 8 }));
		return data;
	}

	@Test
	void everyEntryComesBackEqual() throws IOException {
		Map<String, Object> before = everything();
		Map<String, Object> after = RegionsSaveFormat.decode(RegionsSaveFormat.encode(before));
		assertEquals(before.keySet(), after.keySet());

		RDSlaveryData s0 = (RDSlaveryData) before.get(RDSlaveryData.class.toString());
		RDSlaveryData s1 = (RDSlaveryData) after.get(RDSlaveryData.class.toString());
		assertEquals(s0.data, s1.data);
		assertTrue(s1.data.get(0).containsKey(9) && s1.data.get(0).get(9) == null);
		assertTrue(s1.data.containsKey(100) && s1.data.get(100) == null);
		assertArrayEquals(s0.slaveDelivery, s1.slaveDelivery);

		assertArrayEquals(((RDRecipeData) before.get(RDRecipeData.class.toString())).enabledRecipeIndex,
				((RDRecipeData) after.get(RDRecipeData.class.toString())).enabledRecipeIndex);

		RDDeficitData d0 = (RDDeficitData) before.get(RDDeficitData.class.toString());
		RDDeficitData d1 = (RDDeficitData) after.get(RDDeficitData.class.toString());
		assertArrayEquals(d0.newDeficits, d1.newDeficits);
		assertArrayEquals(d0.deficits, d1.deficits);
		assertNull(d1.oldDeficits);
		assertArrayEquals(d0.supplies, d1.supplies);
		assertArrayEquals(d0.unresolvedDeficits, d1.unresolvedDeficits);
		assertEquals(d0.since, d1.since);

		ShipperData h0 = (ShipperData) before.get(ShipperData.class.toString());
		ShipperData h1 = (ShipperData) after.get(ShipperData.class.toString());
		assertArrayEquals(h0.since, h1.since);
		assertArrayEquals(h0.resources, h1.resources);
		assertArrayEquals(h0.slaves, h1.slaves);

		assertArrayEquals(((RDOptionalConsumptionData) before.get(RDOptionalConsumptionData.class.toString())).enabled,
				((RDOptionalConsumptionData) after.get(RDOptionalConsumptionData.class.toString())).enabled);
		assertArrayEquals(((RDUpgradesData) before.get(RDUpgradesData.class.toString())).levels,
				((RDUpgradesData) after.get(RDUpgradesData.class.toString())).levels);

		RDLogisticsData l0 = (RDLogisticsData) before.get(RDLogisticsData.class.toString());
		RDLogisticsData l1 = (RDLogisticsData) after.get(RDLogisticsData.class.toString());
		assertArrayEquals(l0.electedResources, l1.electedResources);
		assertArrayEquals(l0.logisticsCapacity, l1.logisticsCapacity);
		assertArrayEquals(l0.register, l1.register);
	}

	@Test
	void theVersionComesFirst() {
		byte[] bytes = RegionsSaveFormat.encode(everything());
		assertEquals(RegionsSaveFormat.VERSION, ByteBuffer.wrap(bytes).getInt());
	}

	@Test
	void anEntryNotSavedLoadsAsNull() throws IOException {
		Map<String, Object> some = new HashMap<>();
		some.put(RDUpgradesData.class.toString(), new RDUpgradesData(new int[][] { { 1 } }));
		Map<String, Object> after = RegionsSaveFormat.decode(RegionsSaveFormat.encode(some));
		assertEquals(1, after.size());
		assertNull(after.get(ShipperData.class.toString()));
	}

	@Test
	void theSameDataGivesTheSameBytesWhateverTheMapOrder() {
		Map<String, Object> a = everything();
		Map<String, Object> b = new LinkedHashMap<>();
		Object[] keys = a.keySet().toArray();
		for (int i = keys.length - 1; i >= 0; i--)
			b.put((String) keys[i], a.get(keys[i]));
		RDSlaveryData s = (RDSlaveryData) a.get(RDSlaveryData.class.toString());
		HashMap<Integer, HashMap<Integer, Boolean>> reordered = new HashMap<>(64);
		reordered.putAll(s.data);
		b.put(RDSlaveryData.class.toString(), new RDSlaveryData(reordered, s.slaveDelivery));
		assertArrayEquals(RegionsSaveFormat.encode(a), RegionsSaveFormat.encode(b));
	}

	@Test
	void anUnknownVersionIsRefused() {
		byte[] bytes = RegionsSaveFormat.encode(everything());
		ByteBuffer.wrap(bytes).putInt(0, RegionsSaveFormat.VERSION + 1);
		IOException e = assertThrows(IOException.class, () -> RegionsSaveFormat.decode(bytes));
		assertTrue(e.getMessage().contains("format version " + (RegionsSaveFormat.VERSION + 1)), e.getMessage());
	}

	@Test
	void theWorkshopModsJsonIsRefusedByName() {
		byte[] json = "{\n  \"class prplegoo.regions.persistence.data.RDUpgradesData\" : { } }".getBytes(StandardCharsets.UTF_8);
		IOException e = assertThrows(IOException.class, () -> RegionsSaveFormat.decode(json));
		assertTrue(e.getMessage().contains("Workshop Region rework"), e.getMessage());
	}

	@Test
	void truncatedOrPaddedDataIsRefused() {
		byte[] bytes = RegionsSaveFormat.encode(everything());
		assertThrows(IOException.class, () -> RegionsSaveFormat.decode(java.util.Arrays.copyOf(bytes, bytes.length - 3)));
		assertThrows(IOException.class, () -> RegionsSaveFormat.decode(java.util.Arrays.copyOf(bytes, bytes.length + 1)));
	}

	@Test
	void dataItHasNoFormatForFailsAtSave() {
		Map<String, Object> data = new HashMap<>();
		data.put("class prplegoo.regions.persistence.data.SellingData", new Object());
		assertThrows(IllegalArgumentException.class, () -> RegionsSaveFormat.encode(data));
	}
}
