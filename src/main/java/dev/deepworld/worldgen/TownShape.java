package dev.deepworld.worldgen;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

/**
 * The Last Village's caves: one big chamber in the middle, its walls stepping back in two terraces of rock, and four winding
 * galleries out of it to a loop of more galleries, with a chamber wherever they meet. {@link LastVillage} carves exactly
 * this, and {@link TownBuilder} builds against it.
 *
 * <p>Everything is planned on a square grid round the middle, in {@code u} and {@code v}; {@link #at} says where that is in the
 * world. Away from the big chamber the two drift apart by a few blocks, which is what makes the galleries wind.
 */
public final class TownShape {
	/** The big chamber's floor ends about here (from its middle), at the foot of the first terrace... */
	public static final int PLAZA = 31;
	/** ...and each terrace is this wide and this much higher than the last. */
	public static final int TERRACE = 6;
	public static final int STEP = 7;
	private static final int TERRACES = 2;
	/** Where the wall behind the top terrace is. */
	public static final int CHAMBER = PLAZA + TERRACES * TERRACE;
	/** How far out the loop of galleries runs. */
	public static final int LOOP = 66;
	/** The chambers where a gallery out of the middle meets the loop: how far out their middles are. */
	public static final int JUNCTION = 72;
	private static final double JUNCTION_SIZE = 12.5;
	/** The chambers at the loop's corners. */
	public static final int CORNER = 75;
	private static final double CORNER_SIZE = 15.5;
	/** Everything (houses in the rock included) is within this of the middle, along x and along z. */
	public static final int REACH = 108;
	private static final double HALF_WIDTH = 5.5;
	private static final double WIND = 13.0;

	/** The rock in one column: the floor's top solid block, and the first solid block over it. */
	private record Column(int floor, int ceiling, boolean open) {
	}

	private final int cx;
	private final int cz;
	private final int base;
	private final Direction entry;
	private final PerlinNoise noise;
	/** How far up or down the junctions (by side) and the corners (by the side they follow) are. */
	private final int[] junctionRise = new int[4];
	private final int[] cornerRise = new int[4];
	/** The one stretch of the loop left closed: which side it's on, and which way from that side's junction. */
	public final int closedSide;
	public final int closedWay;
	private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();

	/** {@code entry}: the way to the hole from here. The junction there is straight out from the middle, for the passage to join. */
	public TownShape(CavernField.Cavern cavern, long seed, Direction entry) {
		this.cx = cavern.cx();
		this.cz = cavern.cz();
		this.base = (int) Math.floor(cavern.cy() - cavern.ryDown());
		this.entry = entry;
		RandomSource random = RandomSource.create(seed ^ 0x70E45A9EL);
		this.noise = new PerlinNoise(random);
		for (int i = 0; i < 4; i++) {
			this.junctionRise[i] = random.nextInt(5) - 2;
			this.cornerRise[i] = random.nextInt(7) - 3;
		}
		this.closedSide = random.nextInt(4);
		this.closedWay = random.nextBoolean() ? 1 : -1;
	}

	/** Side {@code i} of the village; its {@code along} is the next one round. */
	public static Direction side(int i) {
		return Direction.from2DDataValue(i & 3);
	}

	/** The big chamber's floor (its top solid block). */
	public int plazaFloor() {
		return this.base;
	}

	// The plan and the world --------------------------------------------------------------------

	private double windU(double x, double z) {
		return WIND * this.noise.get(x / 44.0, 0.0, z / 44.0) * this.winding(x - this.cx, z - this.cz);
	}

	private double windV(double x, double z) {
		return WIND * this.noise.get(x / 44.0, 200.0, z / 44.0) * this.winding(x - this.cx, z - this.cz);
	}

	/** None in the big chamber, nor where the passage from the hole comes in. */
	private double winding(double dx, double dz) {
		double out = Math.max(Math.abs(dx), Math.abs(dz));
		double toEntry = Math.hypot(dx - this.entry.getStepX() * JUNCTION, dz - this.entry.getStepZ() * JUNCTION);
		return smooth((out - CHAMBER - 2.0) / 12.0) * smooth((toEntry - 15.0) / 22.0);
	}

	private double u(int x, int z) {
		return x - this.cx + this.windU(x, z);
	}

	private double v(int x, int z) {
		return z - this.cz + this.windV(x, z);
	}

	/** The world column of a point on the plan (its Y is 0). */
	public BlockPos at(double u, double v) {
		double x = this.cx + u;
		double z = this.cz + v;
		for (int i = 0; i < 12; i++) {
			double nextX = this.cx + u - this.windU(x, z);
			z = this.cz + v - this.windV(x, z);
			x = nextX;
		}
		return new BlockPos((int) Math.round(x), 0, (int) Math.round(z));
	}

	/** The same, {@code out} toward a side and {@code along} toward the next side round. */
	public BlockPos at(Direction out, double distance, double along) {
		Direction next = out.getClockWise();
		return this.at(out.getStepX() * distance + next.getStepX() * along, out.getStepZ() * distance + next.getStepZ() * along);
	}

	// Columns -----------------------------------------------------------------------------------

	private Column column(int x, int z) {
		long key = ChunkPos.pack(x, z);
		Column column = this.columns.get(key);
		if (column == null) {
			column = this.work(x, z);
			this.columns.put(key, column);
		}
		return column;
	}

	/** The part of the caves nearest to a column, as the parts are gone through. */
	private static final class Nearest {
		private double edge = Double.MAX_VALUE;
		private double floor;
		private double ceiling = -Double.MAX_VALUE;
		private double rough;

		private void add(double edge, double floor, double height, double rough) {
			if (edge < 1.0) {
				// Steep walls under a rounded roof.
				this.ceiling = Math.max(this.ceiling, floor + 1.0 + height * Math.sqrt(1.0 - Math.pow(edge, 5.0)));
			}
			if (edge < this.edge) {
				this.edge = edge;
				this.floor = floor;
				this.rough = rough;
			}
		}
	}

	private Column work(int x, int z) {
		double u = this.u(x, z);
		double v = this.v(x, z);
		double wobble = 0.24 * this.noise.get(x / 9.0, 60.0, z / 9.0);
		// A square with well-rounded corners, so houses can face straight out of its sides.
		double out = Math.pow(u * u * u * u + v * v * v * v, 0.25) + 2.0 * this.noise.get(x / 14.0, 90.0, z / 14.0);
		Nearest galleries = new Nearest();
		for (int i = 0; i < 4; i++) {
			Direction side = side(i);
			Direction next = side.getClockWise();
			double s = u * side.getStepX() + v * side.getStepZ();
			double q = u * next.getStepX() + v * next.getStepZ();
			double junction = this.junctionRise[i];
			if (s > 0.0 && s < LOOP) {
				double t = smooth((s - CHAMBER) / (JUNCTION - JUNCTION_SIZE - CHAMBER));
				galleries.add(Math.abs(q) / HALF_WIDTH + wobble, this.base + junction * t, 7.5, s < CHAMBER ? 0.0 : middle(t));
			}
			galleries.add(Math.hypot(s - JUNCTION, q) / JUNCTION_SIZE + wobble * 0.6, this.base + junction, 11.0, 0.0);
			galleries.add(Math.hypot(s - CORNER, q - CORNER) / CORNER_SIZE + wobble * 0.6, this.base + this.cornerRise[i], 13.0, 0.0);
			for (int way = -1; way <= 1; way += 2) {
				double along = q * way;
				if (i == this.closedSide && way == this.closedWay || along < 0.0 || along > LOOP) {
					continue;
				}
				// The corner after this side is its own; the one before belongs to the side before.
				double corner = this.cornerRise[way > 0 ? i : i + 3 & 3];
				double t = smooth((along - JUNCTION_SIZE) / (CORNER - CORNER_SIZE - JUNCTION_SIZE));
				galleries.add(Math.abs(s - LOOP) / HALF_WIDTH + wobble, this.base + junction + (corner - junction) * t, 7.5, middle(t));
			}
		}
		if (out < CHAMBER) {
			int terrace = out < PLAZA ? 0 : 1 + (int) ((out - PLAZA) / TERRACE);
			// The galleries cut straight through the terraces.
			boolean cut = galleries.edge < 1.0;
			int floor = this.base + (cut ? 0 : Math.min(terrace, TERRACES) * STEP);
			double dome = this.base + TERRACES * STEP + 5.0 + 15.0 * Math.sqrt(1.0 - Math.pow(out / CHAMBER, 6.0))
				+ 4.0 * this.noise.get(x / 24.0, 120.0, z / 24.0);
			return new Column(floor, Math.max(floor + 5, (int) Math.round(dome)), true);
		}
		double floor = galleries.floor;
		if (galleries.rough > 0.0) {
			// Uneven between the chambers, and up a little toward the walls.
			floor += galleries.rough * (1.6 * this.noise.get(x / 11.0, 30.0, z / 11.0) + 1.3 * smooth((galleries.edge - 0.6) / 0.5));
		}
		int bottom = (int) Math.round(floor);
		if (galleries.edge >= 1.0) {
			return new Column(bottom, bottom + 1, false);
		}
		int top = (int) Math.round(galleries.ceiling + 2.0 * this.noise.get(x / 8.0, 150.0, z / 8.0));
		return new Column(bottom, Math.max(bottom + 1, top), top > bottom + 2);
	}

	/** 0 at both ends of a stretch and 1 along the middle of it. */
	private static double middle(double t) {
		return smooth(4.0 * Math.min(t, 1.0 - t));
	}

	private static double smooth(double t) {
		double x = Math.clamp(t, 0.0, 1.0);
		return x * x * (3.0 - 2.0 * x);
	}

	/** Y of the floor's top solid block. */
	public int floor(int x, int z) {
		return this.column(x, z).floor;
	}

	/** Y of the first solid block above the floor. */
	public int ceiling(int x, int z) {
		return this.column(x, z).ceiling;
	}

	/** Whether there's any cave in this column. */
	public boolean open(int x, int z) {
		return this.column(x, z).open;
	}

	public boolean open(int x, int y, int z) {
		Column column = this.column(x, z);
		return column.open && y > column.floor && y < column.ceiling;
	}

	public boolean open(BlockPos pos) {
		return this.open(pos.getX(), pos.getY(), pos.getZ());
	}

	/** Whether this column is part of the village's block of rock, sealed against other caves and fluids. */
	public boolean inside(int x, int z) {
		return Math.abs(x - this.cx) <= REACH && Math.abs(z - this.cz) <= REACH;
	}
}
