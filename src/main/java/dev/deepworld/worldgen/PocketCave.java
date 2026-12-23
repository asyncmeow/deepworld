package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * A cave beside every hole, in the hole's pocket of one biome ({@link DeepBiomeSource.HolePocket}).
 * The rock around a hole is kept nearly solid (the hole guard), so without a cave like this the biome
 * would only show as layers in the shaft walls. The cave is one or more ellipsoids ({@link #caverns}), usually a
 * room or two with a {@link #system} of winding, branching tunnels and chambers off them, the nearest reaching into
 * the hole's footprint so digging the hole opens it; it gets a shell of the
 * biome's own blocks ({@link #shell}) and decorations ({@link #decorate}).
 */
public abstract class PocketCave implements AnchorSystem.Anchored {
	private final String id;
	private final Identifier biome;
	private final int depth;

	protected PocketCave(String id, String biome, int depth) {
		this.id = id;
		this.biome = dev.deepworld.DeepWorld.id(biome);
		this.depth = depth;
	}

	/** The caverns making up the cave, for a hole, a side and a centre height. */
	protected abstract List<CavernField.Cavern> caverns(ChunkPos hole, Direction side, int cy, long seed);

	/** The shell block at a position (distance 1..1.4 from the cave). */
	protected abstract BlockState shell(long seed, int x, int y, int z);

	/** Decorates the open cave. {@code open} lists its air blocks. */
	protected abstract void decorate(ServerLevel shadow, List<BlockPos> open, RandomSource random, int flags);

	/** The pocket caves in the order they take sides round a hole: each its own side, so they spread round it. */
	private static final List<String> SLOTS = List.of("root_cave", "snow_cave", "overgrowth_cave", "candle_warren", SulfurCave.ID, SulfurCave.DEEP_ID);

	/**
	 * Sides to try, best first. Each hole has its own order of the four sides (from the world seed and the hole),
	 * and each pocket cave starts from its own place in it, so they go to different sides. A cave near the updraft
	 * cave's depth keeps off its side.
	 */
	protected List<Direction> sides(ServerLevel overworld, ChunkPos hole, RandomSource random) {
		List<Direction> order = new ArrayList<>(List.of(HoleWallTunnel.SIDES));
		java.util.Collections.shuffle(order, new java.util.Random(Hashing.hash(overworld.getSeed() ^ 0x51DE5L, hole.x(), 0, hole.z())));
		int slot = Math.max(0, SLOTS.indexOf(this.id));
		List<Direction> sides = new ArrayList<>();
		for (int i = 0; i < order.size(); i++) {
			sides.add(order.get((slot + i) % order.size()));
		}
		BlockPos updraft = Math.abs(this.depth - UpdraftCave.DEPTH) < 150 ? UpdraftCave.near(DeepWorldState.get(overworld), hole) : null;
		if (updraft != null) {
			int dx = updraft.getX() - hole.getMiddleBlockX();
			int dz = updraft.getZ() - hole.getMiddleBlockZ();
			// Stable sort: the updraft cave's side goes last, the others keep their order.
			sides.sort(java.util.Comparator.comparingInt(d -> d.getStepX() * dx + d.getStepZ() * dz > 0 ? 1 : 0));
		}
		return sides;
	}

	@Override
	public String id() {
		return this.id;
	}

	@Override
	public int depth() {
		return this.depth;
	}

	@Override
	public int depthFor(ChunkPos hole) {
		return HoleLayout.depth(hole, this.layoutKey(), this.depth);
	}

	/** The key its depth goes by in {@link HoleLayout}. */
	protected String layoutKey() {
		return this.biome.getPath();
	}

	@Override
	public int triggerAbove() {
		return 100;
	}

	@Override
	public boolean requiresHole() {
		return true;
	}

	@Override
	public boolean isPlaced(DeepWorldState state) {
		return false;
	}

	@Override
	public boolean isPlacedFor(DeepWorldState state, ChunkPos hole) {
		return near(state, this.id, hole) != null;
	}

	/** The placed cave's middle for this hole, or null. */
	public static BlockPos near(DeepWorldState state, String id, ChunkPos hole) {
		for (long packed : state.anchorPlacements(id)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= 3 && Math.abs((pos.getZ() >> 4) - hole.z()) <= 3) {
				return pos;
			}
		}
		return null;
	}

	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		return AnchorSystem.squareAround(hole, this.footprintRadius());
	}

	/** How far (in chunks) the cave can reach from the hole. */
	protected int footprintRadius() {
		return 4;
	}

	/**
	 * Adds a burrow of {@code count} chambers to {@code caverns}, starting from {@code from} heading at
	 * {@code angle} (radians, in the XZ plane), each chamber overlapping the last, the heading wandering up
	 * to {@code turn} either way per step but staying within {@code spread} of the start, and the height
	 * within {@code rise} of the start. Chamber radii between {@code minR} and {@code maxR}.
	 */
	protected static void burrow(List<CavernField.Cavern> caverns, java.util.Random random, CavernField.Cavern from, double angle, int count,
		double minR, double maxR, double turn, double spread, int rise) {
		double heading = angle;
		double x = from.cx();
		double z = from.cz();
		int y = from.cy();
		CavernField.Cavern last = from;
		for (int i = 0; i < count; i++) {
			heading = Math.clamp(heading + (random.nextDouble() - 0.5) * 2.0 * turn, angle - spread, angle + spread);
			double r = minR + random.nextDouble() * (maxR - minR);
			double step = 0.8 * (Math.min(last.rx(), last.rz()) + r);
			x += Math.cos(heading) * step;
			z += Math.sin(heading) * step;
			y = Math.clamp(y + random.nextInt(5) - 2, from.cy() - rise, from.cy() + rise);
			last = cavern((int) Math.round(x), y, (int) Math.round(z), r, r * (0.55 + random.nextDouble() * 0.2), r * 0.35, r);
			caverns.add(last);
		}
	}

	/** How a {@link #system} grows: tunnel lengths and widths, how often it branches, its chambers' sizes. */
	protected record SystemShape(int minLength, int maxLength, double minRadius, double maxRadius, double branchChance,
		double chamberChance, double minChamber, double maxChamber, int depth, double maxPitch) {
		/** Ordinary caves: tunnels 18-40 long, 2-3.5 across in radius, rooms now and then. */
		public static final SystemShape CAVES = new SystemShape(18, 40, 1.9, 3.4, 0.35, 0.55, 4.0, 8.5, 3, 0.45);
	}

	/**
	 * Adds a cave system to {@code caverns}: {@code count} winding tunnels leaving the point at headings spread round
	 * {@code angle}, each rising and falling as it goes, some ending in a chamber, which sends off more tunnels
	 * ({@link SystemShape#depth} levels), and some branching on the way. Everything keeps within {@code reach} blocks
	 * (horizontally) of {@code (homeX, homeZ)} and further than {@code keepOut} from {@code (avoidX, avoidZ)} (the
	 * hole), turning back when it would leave.
	 */
	protected static void system(List<CavernField.Cavern> caverns, java.util.Random random, double x, double y, double z, double angle,
		double fan, int count, SystemShape shape, double homeX, double homeZ, double reach, double avoidX, double avoidZ, double keepOut) {
		for (int i = 0; i < count; i++) {
			double heading = angle + (count == 1 ? 0.0 : (i / (count - 1.0) - 0.5) * fan) + (random.nextDouble() - 0.5) * 0.5;
			grow(caverns, random, x, y, z, heading, shape, shape.depth(), homeX, homeZ, reach, avoidX, avoidZ, keepOut);
		}
	}

	private static void grow(List<CavernField.Cavern> caverns, java.util.Random random, double x, double y, double z, double heading,
		SystemShape shape, int depth, double homeX, double homeZ, double reach, double avoidX, double avoidZ, double keepOut) {
		int length = shape.minLength() + random.nextInt(shape.maxLength() - shape.minLength() + 1);
		double radius = shape.minRadius() + random.nextDouble() * (shape.maxRadius() - shape.minRadius());
		double pitch = (random.nextDouble() - 0.5) * shape.maxPitch();
		double turn = 0.0;
		double travelled = 0.0;
		while (travelled < length) {
			double r = radius * (0.85 + random.nextDouble() * 0.3);
			caverns.add(cavern((int) Math.round(x), (int) Math.round(y), (int) Math.round(z), r, r * 0.9, r * 0.75, r));
			double step = Math.max(1.2, r * 0.7);
			travelled += step;
			// Wander: the turn rate drifts, so the tunnel curves smoothly instead of zigzagging.
			turn = Math.clamp(turn + (random.nextDouble() - 0.5) * 0.18, -0.22, 0.22);
			heading += turn;
			pitch = Math.clamp(pitch + (random.nextDouble() - 0.5) * 0.2, -shape.maxPitch(), shape.maxPitch());
			double nx = x + Math.cos(heading) * Math.cos(pitch) * step;
			double nz = z + Math.sin(heading) * Math.cos(pitch) * step;
			// Steer back inside the area, and away from the hole.
			double hx = nx - homeX;
			double hz = nz - homeZ;
			double ax = nx - avoidX;
			double az = nz - avoidZ;
			if (hx * hx + hz * hz > reach * reach || ax * ax + az * az < keepOut * keepOut) {
				double back = hx * hx + hz * hz > reach * reach ? Math.atan2(-hz, -hx) : Math.atan2(az, ax);
				heading += Math.IEEEremainder(back - heading, 2.0 * Math.PI) * 0.5;
				turn = 0.0;
				nx = x + Math.cos(heading) * Math.cos(pitch) * step;
				nz = z + Math.sin(heading) * Math.cos(pitch) * step;
			}
			x = nx;
			z = nz;
			y += Math.sin(pitch) * step;
			if (depth > 0 && travelled > 8 && random.nextDouble() < shape.branchChance() * step / length) {
				double side = random.nextBoolean() ? 1.0 : -1.0;
				grow(caverns, random, x, y, z, heading + side * (0.7 + random.nextDouble() * 0.8), shape, depth - 1, homeX, homeZ, reach,
					avoidX, avoidZ, keepOut);
			}
		}
		if (random.nextDouble() < shape.chamberChance()) {
			double r = shape.minChamber() + random.nextDouble() * (shape.maxChamber() - shape.minChamber());
			double stretch = 0.7 + random.nextDouble() * 0.6;
			caverns.add(cavern((int) Math.round(x + Math.cos(heading) * r * 0.6), (int) Math.round(y + r * 0.15), (int) Math.round(z + Math.sin(heading) * r * 0.6),
				r * stretch, r * (0.5 + random.nextDouble() * 0.25), r * 0.3, r / stretch));
			if (depth > 0) {
				int more = 1 + random.nextInt(3);
				for (int i = 0; i < more; i++) {
					grow(caverns, random, x, y, z, heading + (random.nextDouble() - 0.5) * 2.6, shape, depth - 1, homeX, homeZ, reach,
						avoidX, avoidZ, keepOut);
				}
			}
		}
	}

	/** The hole's pocket centre depth for this biome, from the shadow's biome source; the default depth if it has none. */
	protected int pocketY(ServerLevel shadow, ChunkPos hole) {
		if (shadow.getChunkSource().getGenerator().getBiomeSource() instanceof DeepBiomeSource source) {
			List<DeepBiomeSource.HolePocket> pockets = source.holePockets();
			for (int i = 0; i < pockets.size(); i++) {
				if (pockets.get(i).key().equals(this.layoutKey()) && pockets.get(i).biome().is(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, this.biome))) {
					return DeepBiomeSource.pocketCentreY(hole, i, pockets.get(i));
				}
			}
		}
		return this.depth;
	}

	/** An ellipsoid cavern with a bounding box that covers its wobble and shell. */
	protected static CavernField.Cavern cavern(int cx, int cy, int cz, double rx, double up, double down, double rz) {
		int padX = (int) Math.ceil(rx * 1.6) + 2;
		int padZ = (int) Math.ceil(rz * 1.6) + 2;
		return new CavernField.Cavern(cx, cy, cz, rx, up, down, rz, null, Integer.MIN_VALUE, 0.0,
			cx - padX, cx + padX, cy - (int) Math.ceil(down * 1.6) - 2, cy + (int) Math.ceil(up * 1.6) + 2, cz - padZ, cz + padZ);
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		CavernField field = CavernField.current();
		if (field == null) {
			return null;
		}
		int cy = this.pocketY(shadow, hole);
		long seed = Hashing.hash(overworld.getSeed() ^ this.id.hashCode(), hole.x(), cy, hole.z());
		List<Direction> sides = this.sides(overworld, hole, random);
		// The first side whose space isn't copied into the overworld yet, if there is one.
		Direction side = sides.getFirst();
		for (Direction candidate : sides) {
			int[] box = box(this.caverns(hole, candidate, cy, seed));
			if (!AnchorSystem.anyFilled(overworld, box[0], box[1], box[2], box[3], box[4], box[5])) {
				side = candidate;
				break;
			}
		}
		List<CavernField.Cavern> caverns = this.caverns(hole, side, cy, seed);
		int[] box = box(caverns);
		FillManager.runUntracked(() -> this.build(shadow, field, caverns, box, seed));
		FillManager.refill(overworld, box[0], box[1], box[2], box[3], box[4], box[5]);
		CavernField.Cavern first = caverns.getFirst();
		return new BlockPos(first.cx(), first.cy(), first.cz());
	}

	private static int[] box(List<CavernField.Cavern> caverns) {
		int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (CavernField.Cavern c : caverns) {
			box[0] = Math.min(box[0], c.minX());
			box[1] = Math.min(box[1], c.minY());
			box[2] = Math.min(box[2], c.minZ());
			box[3] = Math.max(box[3], c.maxX());
			box[4] = Math.max(box[4], c.maxY());
			box[5] = Math.max(box[5], c.maxZ());
		}
		return box;
	}

	private void build(ServerLevel shadow, CavernField field, List<CavernField.Cavern> caverns, int[] box, long seed) {
		RandomSource random = RandomSource.create(seed);
		int quiet = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		List<BlockPos> open = new ArrayList<>();
		// The nearest cavern's distance at every position, each cavern filling in only its own box (a system has
		// hundreds of small ones, so checking every cavern at every position would be slow).
		int sizeX = box[3] - box[0] + 1;
		int sizeY = box[4] - box[1] + 1;
		int sizeZ = box[5] - box[2] + 1;
		float[] nearest = new float[sizeX * sizeY * sizeZ];
		java.util.Arrays.fill(nearest, Float.MAX_VALUE);
		for (CavernField.Cavern c : caverns) {
			for (int x = c.minX(); x <= c.maxX(); x++) {
				for (int z = c.minZ(); z <= c.maxZ(); z++) {
					for (int y = c.minY(); y <= c.maxY(); y++) {
						int index = ((x - box[0]) * sizeZ + (z - box[2])) * sizeY + (y - box[1]);
						nearest[index] = Math.min(nearest[index], (float) field.distance(c, x, y, z));
					}
				}
			}
		}
		// The lift and its mines are left alone. What's in them is put back afterwards, as what grows in the cave can reach into them.
		List<BoundingBox> lift = LiftShaft.kept(shadow.getServer().overworld(), new BoundingBox(box[0], box[1], box[2], box[3], box[4], box[5]).inflatedBy(12));
		java.util.Map<BlockPos, BlockState> before = new java.util.HashMap<>();
		for (BoundingBox part : lift) {
			for (BlockPos at : BlockPos.betweenClosed(part.minX(), part.minY(), part.minZ(), part.maxX(), part.maxY(), part.maxZ())) {
				before.put(at.immutable(), shadow.getBlockState(at));
			}
		}
		for (int x = box[0]; x <= box[3]; x++) {
			for (int z = box[2]; z <= box[5]; z++) {
				for (int y = box[1]; y <= box[4]; y++) {
					double distance = nearest[((x - box[0]) * sizeZ + (z - box[2])) * sizeY + (y - box[1])];
					pos.set(x, y, z);
					if (before.containsKey(pos)) {
						continue;
					}
					if (distance < 1.0) {
						shadow.setBlock(pos, air, quiet);
						open.add(pos.immutable());
					} else if (distance < 1.4) {
						BlockState here = shadow.getBlockState(pos);
						if (!here.getFluidState().isEmpty() || here.getBlock() instanceof net.minecraft.world.level.block.FallingBlock
							|| distance < 1.25 || here.isAir()) {
							shadow.setBlock(pos, this.shell(seed, x, y, z), quiet);
						}
					}
				}
			}
		}
		this.decorate(shadow, open, random, quiet);
		before.forEach((at, state) -> {
			if (shadow.getBlockState(at) != state) {
				shadow.setBlock(at, state, quiet);
			}
		});
	}

	/** Whether the block above is a ceiling (sturdy underside). */
	protected static boolean ceiling(ServerLevel level, BlockPos at) {
		return level.getBlockState(at.above()).isFaceSturdy(level, at.above(), Direction.DOWN);
	}

	/** Whether the block below is a floor (sturdy top). */
	protected static boolean floor(ServerLevel level, BlockPos at) {
		return level.getBlockState(at.below()).isFaceSturdy(level, at.below(), Direction.UP);
	}

	/** A patch index from the position, in 2-block cells (cheap 3D noise), so shells read as patches, not stripes. */
	protected static int patch(long seed, int x, int y, int z, int count) {
		return (int) ((Hashing.hash(seed, x >> 1, y >> 1, z >> 1) >>> 33) % count);
	}
}
