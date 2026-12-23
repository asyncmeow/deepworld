package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The last thing done to a village in the deep: works out the light in it and hangs a lantern wherever a monster could still
 * spawn, so its people are safe on any difficulty. The villages' own lights hang at set places, which leaves gaps.
 *
 * <p>Works the light out itself, as the game's isn't ready while the world generates. Blocks light only partly passes (stairs,
 * slabs) count as solid, so it's never brighter here than in the game.
 */
final class VillageLights {
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
	/** How far off a light can still matter. */
	static final int REACH = 14;
	/** How high over the floor a lantern hangs, and the least that leaves room to walk under it. */
	private static final int HANGS = 5;
	private static final int CLEAR = 2;
	private static final int HIGHEST = 40;
	/** The best place for a lantern is looked for this near a dark spot: the one with most other dark spots this near it. */
	private static final int LOOK = 6;
	private static final int LIGHTS = 8;

	private final WorldGenLevel level;
	private final BoundingBox box;
	private final int wide;
	private final int deep;
	private final byte[] light;
	private final byte[] dims;

	private VillageLights(WorldGenLevel level, BoundingBox box) {
		this.level = level;
		this.box = box;
		this.wide = box.getXSpan();
		this.deep = box.getZSpan();
		this.light = new byte[this.wide * this.deep * box.getYSpan()];
		this.dims = new byte[this.light.length];
	}

	/**
	 * Lights the dark floors of one chunk's share of a village (all of it within {@code all}), of those places that are really its
	 * own ({@code ours}). Blocks are read up to {@link #REACH} blocks round the chunk, but not outside {@code all}.
	 *
	 * @param planned lanterns that will hang near the chunk but may not yet
	 * @return where the lanterns were hung
	 */
	static List<BlockPos> light(WorldGenLevel level, BoundingBox all, ChunkPos chunk, List<BlockPos> planned, Predicate<BlockPos> ours) {
		BoundingBox clip = both(all, new BoundingBox(chunk.getMinBlockX(), all.minY(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), all.maxY(), chunk.getMaxBlockZ()));
		if (clip == null) {
			return List.of();
		}
		VillageLights lights = new VillageLights(level, both(all, clip.inflatedBy(REACH)));
		lights.read(planned);
		return lights.fill(clip, ours);
	}

	private static BoundingBox both(BoundingBox a, BoundingBox b) {
		return !a.intersects(b) ? null : new BoundingBox(Math.max(a.minX(), b.minX()), Math.max(a.minY(), b.minY()), Math.max(a.minZ(), b.minZ()),
			Math.min(a.maxX(), b.maxX()), Math.min(a.maxY(), b.maxY()), Math.min(a.maxZ(), b.maxZ()));
	}

	private int index(int x, int y, int z) {
		return ((y - this.box.minY()) * this.deep + z - this.box.minZ()) * this.wide + x - this.box.minX();
	}

	private void read(List<BlockPos> planned) {
		List<List<BlockPos>> sources = levels();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = this.box.minY(); y <= this.box.maxY(); y++) {
			for (int z = this.box.minZ(); z <= this.box.maxZ(); z++) {
				for (int x = this.box.minX(); x <= this.box.maxX(); x++) {
					BlockState state = this.level.getBlockState(pos.set(x, y, z));
					if (state.isAir()) {
						continue;
					}
					this.dims[this.index(x, y, z)] = (byte) (state.useShapeForLightOcclusion() ? 15 : state.getLightDampening());
					if (state.getLightEmission() > 0) {
						sources.get(state.getLightEmission()).add(pos.immutable());
					}
				}
			}
		}
		for (BlockPos lantern : planned) {
			if (this.box.isInside(lantern)) {
				sources.get(15).add(lantern);
			}
		}
		this.spread(sources);
	}

	private static List<List<BlockPos>> levels() {
		List<List<BlockPos>> levels = new ArrayList<>();
		for (int i = 0; i <= 15; i++) {
			levels.add(new ArrayList<>());
		}
		return levels;
	}

	/** Spreads light out from places by how bright they are, brightest first. */
	private void spread(List<List<BlockPos>> levels) {
		for (int bright = 15; bright > 0; bright--) {
			List<BlockPos> places = levels.get(bright);
			for (int i = 0; i < places.size(); i++) {
				BlockPos at = places.get(i);
				int index = this.index(at.getX(), at.getY(), at.getZ());
				if (this.light[index] >= bright) {
					continue;
				}
				this.light[index] = (byte) bright;
				for (Direction side : Direction.values()) {
					BlockPos next = at.relative(side);
					if (!this.box.isInside(next)) {
						continue;
					}
					int there = this.index(next.getX(), next.getY(), next.getZ());
					int left = bright - Math.max(1, this.dims[there]);
					if (left > this.light[there]) {
						levels.get(left).add(next);
					}
				}
			}
		}
	}

	private List<BlockPos> fill(BoundingBox clip, Predicate<BlockPos> ours) {
		List<BlockPos> dark = new ArrayList<>();
		for (BlockPos pos : BlockPos.betweenClosed(clip.minX(), clip.minY(), clip.minZ(), clip.maxX(), clip.maxY(), clip.maxZ())) {
			if (this.dark(pos) && this.spawns(pos) && ours.test(pos)) {
				dark.add(pos.immutable());
			}
		}
		List<BlockPos> hung = new ArrayList<>();
		while (!dark.isEmpty()) {
			BlockPos lantern = this.hang(dark);
			if (lantern == null) {
				// Nowhere to hang one, or to stand one.
				dark.removeFirst();
				continue;
			}
			hung.add(lantern);
			List<List<BlockPos>> levels = levels();
			levels.get(15).add(lantern);
			this.spread(levels);
			dark.removeIf(pos -> !this.dark(pos) || pos.equals(lantern));
		}
		return hung;
	}

	private boolean dark(BlockPos pos) {
		return this.light[this.index(pos.getX(), pos.getY(), pos.getZ())] == 0;
	}

	private boolean spawns(BlockPos pos) {
		BlockPos under = pos.below();
		return this.empty(pos) && this.empty(pos.above()) && this.level.getBlockState(under).isValidSpawn(this.level, under, EntityTypes.ZOMBIE);
	}

	private boolean empty(BlockPos pos) {
		BlockState state = this.level.getBlockState(pos);
		return state.getFluidState().isEmpty() && state.getCollisionShape(this.level, pos).isEmpty();
	}

	/** Hangs a lantern where it lights most of the dark places round the first of them, or stands one there if none can hang. */
	private BlockPos hang(List<BlockPos> dark) {
		BlockPos first = dark.getFirst();
		BlockPos best = null;
		int most = 0;
		for (BlockPos at : dark) {
			if (Math.abs(at.getX() - first.getX()) + Math.abs(at.getZ() - first.getZ()) > LOOK || Math.abs(at.getY() - first.getY()) > 2) {
				continue;
			}
			int lit = 0;
			for (BlockPos other : dark) {
				if (Math.abs(other.getX() - at.getX()) + Math.abs(other.getZ() - at.getZ()) <= LIGHTS && Math.abs(other.getY() - at.getY()) <= 3) {
					lit++;
				}
			}
			if (lit > most && this.ceiling(at) != Integer.MIN_VALUE) {
				most = lit;
				best = at;
			}
		}
		if (best != null) {
			int ceiling = this.ceiling(best);
			BlockPos lantern = best.atY(Math.min(ceiling - 1, best.getY() + HANGS));
			for (int y = ceiling - 1; y > lantern.getY(); y--) {
				this.level.setBlock(best.atY(y), Blocks.IRON_CHAIN.defaultBlockState(), QUIET);
			}
			this.level.setBlock(lantern, DugVillage.hanging(), QUIET);
			return lantern;
		}
		if (this.level.getBlockState(first).isAir() && this.level.getBlockState(first.below()).isFaceSturdy(this.level, first.below(), Direction.UP)) {
			this.level.setBlock(first, Blocks.LANTERN.defaultBlockState(), QUIET);
			return first;
		}
		return null;
	}

	/** The block a lantern over a place would hang from, or {@code MIN_VALUE} if there's none, or no room under it. */
	private int ceiling(BlockPos at) {
		for (int up = CLEAR; up <= HIGHEST; up++) {
			BlockPos pos = at.above(up);
			BlockState state = this.level.getBlockState(pos);
			if (!state.isAir()) {
				return up > CLEAR && pos.getY() <= this.box.maxY() && state.isFaceSturdy(this.level, pos, Direction.DOWN) ? pos.getY() : Integer.MIN_VALUE;
			}
		}
		return Integer.MIN_VALUE;
	}
}
