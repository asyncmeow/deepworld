package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

/**
 * The shape of a cave village's cave: a winding gallery of three chambers (a tree farm, the plaza, a wheat field) joined
 * by narrower stretches, with a small mouth at each end. It runs along {@code dir}; positions in it are {@code s} along
 * that and {@code q} across it. Worked out from its middle and seed alone, so every chunk agrees on it.
 */
public final class CaveGallery {
	/** Half the gallery's length, and out to the ends of its mouths. */
	public static final int HALF = 36;
	private static final int MOUTH = 45;
	/** Everything the village touches, from its middle. */
	public static final int REACH = 48;
	public static final int REACH_DOWN = 12;
	public static final int REACH_UP = 24;
	/** The chambers: the tree farm at -CHAMBER, the plaza at 0, the wheat field at CHAMBER. */
	public static final int CHAMBER = 24;
	/** The floor at the plaza, under the gallery's middle. */
	private static final int FLOOR = 5;

	public final int cx;
	public final int cy;
	public final int cz;
	public final Direction dir;
	public final Direction side;
	public final long seed;
	private final PerlinNoise noise;
	private final double[] bendAt;
	private final double[] riseAt;

	public CaveGallery(int cx, int cy, int cz, Direction dir, long seed) {
		this.cx = cx;
		this.cy = cy;
		this.cz = cz;
		this.dir = dir;
		this.side = dir.getClockWise();
		this.seed = seed;
		RandomSource random = RandomSource.create(seed);
		this.noise = new PerlinNoise(random);
		// Straight at the near end (a passage from a hole joins there) and at the plaza; the chambers sit to either side.
		double first = (random.nextBoolean() ? 1 : -1) * (4.0 + random.nextInt(4));
		double last = (random.nextInt(3) == 0 ? 1 : -1) * Math.signum(first) * (4.0 + random.nextInt(4));
		this.bendAt = new double[]{0.0, first, 0.0, last, last * (random.nextDouble() - 0.3)};
		this.riseAt = new double[]{0.0, random.nextInt(5) - 2, 0.0, random.nextInt(5) - 2, random.nextInt(5) - 2};
	}

	public BlockPos at(int s, int q, int y) {
		return new BlockPos(this.cx + this.dir.getStepX() * s + this.side.getStepX() * q, y,
			this.cz + this.dir.getStepZ() * s + this.side.getStepZ() * q);
	}

	public int s(int x, int z) {
		return (x - this.cx) * this.dir.getStepX() + (z - this.cz) * this.dir.getStepZ();
	}

	public int q(int x, int z) {
		return (x - this.cx) * this.side.getStepX() + (z - this.cz) * this.side.getStepZ();
	}

	private static double smooth(double t) {
		double x = Math.clamp(t, 0.0, 1.0);
		return x * x * (3.0 - 2.0 * x);
	}

	/** 1 within {@code flat} of the chamber at {@code c}, falling to 0 over the next {@code fade}. */
	private static double near(int s, int c, double flat, double fade) {
		return smooth((flat + fade - Math.abs(s - c)) / fade);
	}

	/** How far {@code s} is into a chamber's level part (1) from the stretches between (0). */
	private static double chamber(int s) {
		return Math.max(near(s, 0, 6, 5), Math.max(near(s, CHAMBER, 6, 5), near(s, -CHAMBER, 6, 5)));
	}

	/** A value given at the near end, the three chambers and the far end, level through each chamber and eased between. */
	private static double along(double[] at, int s) {
		int[] middles = {-HALF - 4, -CHAMBER, 0, CHAMBER, HALF + 4};
		double[] halves = {4, 6, 6, 6, 0};
		for (int i = 0; i < 4; i++) {
			double from = middles[i] + halves[i];
			double to = middles[i + 1] - halves[i + 1];
			if (s <= from) {
				return at[i];
			}
			if (s < to) {
				return at[i] + (at[i + 1] - at[i]) * smooth((s - from) / (to - from));
			}
		}
		return at[4];
	}

	/** The middle of the gallery, across. */
	public double bend(int s) {
		return along(this.bendAt, s);
	}

	private static double halfWidth(int s) {
		if (Math.abs(s) > HALF - 3) {
			// Down to the mouths.
			return 2.4 + 2.6 * smooth((HALF + 3 - Math.abs(s)) / 6.0);
		}
		return 5.0 + 6.0 * chamber(s);
	}

	private static double height(int s) {
		if (Math.abs(s) > HALF - 3) {
			return 3.6 + 2.4 * smooth((HALF + 3 - Math.abs(s)) / 6.0);
		}
		// The tree farm needs room for grown trees.
		return 6.0 + 5.5 * near(s, 0, 6, 5) + 3.5 * near(s, CHAMBER, 6, 5) + 8.5 * near(s, -CHAMBER, 6, 5);
	}

	/** Y of the top solid block of the floor. */
	public int floor(int x, int z) {
		int s = this.s(x, z);
		double level = this.cy - FLOOR + along(this.riseAt, s);
		if (Math.abs(s) < HALF - 3) {
			// Uneven between the chambers, and up a little toward the walls.
			double rough = 1.0 - chamber(s);
			double out = Math.abs(this.q(x, z) - this.bend(s)) / halfWidth(s);
			level += rough * (this.noise.get(x / 11.0, 0.0, z / 11.0) * 1.6 + 1.5 * smooth((out - 0.6) / 0.5));
		}
		return (int) Math.round(level);
	}

	/** Below 1 in the open cave; from 1 up, how far into the rock (about 0.1 a block). */
	public double distance(int x, int y, int z) {
		int s = this.s(x, z);
		int floor = this.floor(x, z);
		if (Math.abs(s) > MOUTH) {
			return 1.0 + 0.1 * (Math.abs(s) - MOUTH);
		}
		double across = (this.q(x, z) - this.bend(s)) / halfWidth(s);
		if (y <= floor) {
			return Math.max(1.0, Math.abs(across)) + 0.1 * (floor - y);
		}
		double up = (y - floor - 0.5) / height(s);
		double wobble = Math.clamp(this.noise.get(x / 9.0, y / 7.0, z / 9.0) * 0.35, -0.16, 0.16);
		return Math.sqrt(across * across + up * up) + wobble;
	}

	public boolean open(int x, int y, int z) {
		return this.distance(x, y, z) < 1.0;
	}

	public boolean open(BlockPos pos) {
		return this.open(pos.getX(), pos.getY(), pos.getZ());
	}

	/** The first rock across from the middle at {@code s}, at head height, on the side {@code sign}. */
	public int wall(int s, int sign) {
		int middle = (int) Math.round(this.bend(s));
		for (int out = 1; out < 18; out++) {
			BlockPos at = this.at(s, middle + sign * out, 0);
			if (!this.open(at.getX(), this.floor(at.getX(), at.getZ()) + 2, at.getZ())) {
				return middle + sign * out;
			}
		}
		return middle + sign * 18;
	}

	/** Y of the first rock over the floor in this column. */
	public int ceiling(int x, int z) {
		int y = this.floor(x, z) + 1;
		while (y < this.cy + REACH_UP && this.open(x, y, z)) {
			y++;
		}
		return y;
	}

	/** The village's cavern record: this gallery and the box round everything in the village. */
	public CavernField.Cavern cavern() {
		int wide = 36;
		int dx = this.dir.getAxis() == Direction.Axis.X ? REACH : wide;
		int dz = this.dir.getAxis() == Direction.Axis.X ? wide : REACH;
		return new CavernField.Cavern(this.cx, this.cy, this.cz, 40.0, REACH_UP, REACH_DOWN, 40.0, null, Integer.MIN_VALUE, 0.0,
			this.cx - dx, this.cx + dx, this.cy - REACH_DOWN, this.cy + REACH_UP, this.cz - dz, this.cz + dz, this);
	}
}
