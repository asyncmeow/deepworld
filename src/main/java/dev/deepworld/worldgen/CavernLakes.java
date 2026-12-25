package dev.deepworld.worldgen;

import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** Per-block lake lookup for the aquifer, with the column's flooded caverns cached per thread. */
public final class CavernLakes {
	/** Cache granularity: the aquifer queries points spread over neighbouring chunks. */
	private static final int REGION_SHIFT = 6;
	private static final int CACHE_SIZE = 8;
	private static final int PAD = 100;
	private static final ThreadLocal<Column[]> CACHE = ThreadLocal.withInitial(() -> {
		Column[] columns = new Column[CACHE_SIZE];
		for (int i = 0; i < CACHE_SIZE; i++) {
			columns[i] = new Column();
		}
		return columns;
	});
	private static final ThreadLocal<int[]> NEXT_SLOT = ThreadLocal.withInitial(() -> new int[1]);

	private CavernLakes() {
	}

	private static final class Column {
		private CavernField field;
		private int regionX = Integer.MIN_VALUE;
		private int regionZ = Integer.MIN_VALUE;
		private int holesVersion = -1;
		private List<CavernField.Cavern> flooded = List.of();
		private List<CavernField.Cavern> cities = List.of();
	}

	public static BlockState fluidAt(int x, int y, int z) {
		CavernField field = CavernField.current();
		if (field == null) {
			return null;
		}
		Column column = column(field, x, z);
		for (CavernField.Cavern cavern : column.flooded) {
			if (y < cavern.minY() || y > cavern.lakeLevel() || x < cavern.minX() || x > cavern.maxX()
				|| z < cavern.minZ() || z > cavern.maxZ()) {
				continue;
			}
			BlockState fluid = field.lakeFluid(cavern, x, y, z);
			if (fluid != null) {
				return fluid;
			}
		}
		return null;
	}

	/** Flooded caverns that may matter near this column (cached per region and thread). */
	public static List<CavernField.Cavern> floodedNear(CavernField field, int x, int z) {
		return column(field, x, z).flooded;
	}

	/** Whether aquifers must stay dry here because a cavern lake is close. */
	public static boolean inDryZone(int x, int y, int z) {
		CavernField field = CavernField.current();
		if (field == null) {
			return false;
		}
		for (CavernField.Cavern cavern : column(field, x, z).flooded) {
			if (field.inDryZone(cavern, x, y, z)) {
				return true;
			}
		}
		return false;
	}

	/** True in or near a sculk city cavern, where aquifers stay dry (no fluid pockets in the city). */
	public static boolean inCity(int x, int y, int z) {
		CavernField field = CavernField.current();
		if (field == null) {
			return false;
		}
		for (CavernField.Cavern cavern : column(field, x, z).cities) {
			if (x < cavern.minX() || x > cavern.maxX() || y < cavern.minY() || y > cavern.maxY() || z < cavern.minZ() || z > cavern.maxZ()) {
				continue;
			}
			double dx = (x - cavern.cx()) / cavern.rx();
			double dz = (z - cavern.cz()) / cavern.rz();
			double dy = (y - cavern.cy()) / (y >= cavern.cy() ? cavern.ryUp() : cavern.ryDown());
			if (dx * dx + dy * dy + dz * dz < 1.5 * 1.5) {
				return true;
			}
		}
		return false;
	}

	private static Column column(CavernField field, int x, int z) {
		int regionX = x >> REGION_SHIFT;
		int regionZ = z >> REGION_SHIFT;
		Column[] columns = CACHE.get();
		for (Column column : columns) {
			if (column.field == field && column.regionX == regionX && column.regionZ == regionZ
				&& column.holesVersion == HoleRegistry.version()) {
				return column;
			}
		}
		int[] next = NEXT_SLOT.get();
		Column column = columns[next[0]];
		next[0] = (next[0] + 1) % CACHE_SIZE;
		column.field = field;
		column.regionX = regionX;
		column.regionZ = regionZ;
		column.holesVersion = HoleRegistry.version();
		// Wide enough for the dry zones around flooded caverns, not just their bounds.
		int minX = regionX << REGION_SHIFT;
		int minZ = regionZ << REGION_SHIFT;
		int size = 1 << REGION_SHIFT;
		List<CavernField.Cavern> all = field.cavernsIn(minX - PAD, -2032, minZ - PAD, minX + size - 1 + PAD, -65, minZ + size - 1 + PAD);
		column.flooded = all.stream().filter(CavernField.Cavern::flooded).toList();
		column.cities = all.stream().filter(CavernField::isCity).toList();
		return column;
	}
}
