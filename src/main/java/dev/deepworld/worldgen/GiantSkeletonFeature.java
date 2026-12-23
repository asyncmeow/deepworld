package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import dev.deepworld.DeepWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * {@code deepworld:giant_skeleton}: a huge skeleton lying on a cave floor, the fossil beds'
 * signature. A spine arching over the floor along a random direction, pairs of ribs curving
 * down to the floor on both sides, and a skull at one end with hollow eye sockets. Built from
 * bone blocks with their axis following each part. Only placed where there's a floor with
 * open space above, and ground under every rib; ends may sink into the walls. Kept within about 15 blocks of the origin,
 * inside the 3x3-chunk limit for features.
 */
public record GiantSkeletonFeature() implements Feature {
	private static final ResourceKey<Biome> FOSSIL_BEDS = ResourceKey.create(Registries.BIOME, DeepWorld.id("fossil_beds"));
	public static final MapCodec<GiantSkeletonFeature> CODEC = MapCodec.unit(GiantSkeletonFeature::new);

	@Override
	public MapCodec<GiantSkeletonFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		BlockPos floor = findFloor(level, origin);
		if (floor == null) {
			return false;
		}
		// Need a reasonably big open space: the spine arches up to 8 above the floor.
		for (int dy = 1; dy <= 8; dy++) {
			if (!level.getBlockState(floor.above(dy)).isAir()) {
				return false;
			}
		}
		// At most 26 long: half the spine plus the skull stays within 16 blocks of the origin.
		int length = 18 + random.nextInt(9);
		int height = 5 + random.nextInt(3);
		double facing = random.nextDouble() * Math.PI * 2.0;
		// Turned, or sunk into the ground a little, until it fits the lie of the land.
		for (int sunk = 0; sunk <= MOST_SUNK; sunk++) {
			for (int turn = 0; turn < TURNS; turn++) {
				if (lay(level, floor.below(sunk), facing + Math.PI * 2.0 * turn / TURNS, length, height)) {
					return true;
				}
			}
		}
		return false;
	}

	private static final int TURNS = 12;
	private static final int MOST_SUNK = 2;

	/** Lays a skeleton with its middle over {@code floor}, if it would rest on the ground there. */
	private static boolean lay(WorldGenLevel level, BlockPos floor, double angle, int length, int height) {
		double dirX = Math.cos(angle);
		double dirZ = Math.sin(angle);
		double sideX = -dirZ;
		double sideZ = dirX;
		Direction.Axis spineAxis = Math.abs(dirX) > Math.abs(dirZ) ? Direction.Axis.X : Direction.Axis.Z;

		// Everything is worked out first, so nothing is laid where it wouldn't rest on the ground.
		Map<BlockPos, Direction.Axis> bones = new LinkedHashMap<>();
		Set<BlockPos> feet = new LinkedHashSet<>();
		// Spine.
		for (int i = 0; i <= length; i++) {
			double t = (double) i / length;
			double along = (t - 0.5) * length;
			int y = floor.getY() + 1 + (int) Math.round(height * Math.sin(Math.PI * Math.min(1.0, t * 1.15)));
			BlockPos spine = new BlockPos(floor.getX() + (int) Math.round(dirX * along), y, floor.getZ() + (int) Math.round(dirZ * along));
			bones.put(spine, spineAxis);
			if (i == 0) {
				feet.add(spine);
			}
			// Ribs every 3 blocks over the middle of the body.
			if (i % 3 == 0 && t > 0.15 && t < 0.8) {
				int ribRadius = Math.max(2, (int) Math.round((y - floor.getY()) * 0.9));
				for (int side = -1; side <= 1; side += 2) {
					for (int step = 0; step <= 8; step++) {
						double a = Math.PI / 2.0 * step / 8.0;
						double out = Math.sin(a) * ribRadius * side;
						double down = (1.0 - Math.cos(a)) * (y - floor.getY() - 1);
						BlockPos rib = new BlockPos(
							(int) Math.round(floor.getX() + dirX * along + sideX * out),
							(int) Math.round(y - down),
							(int) Math.round(floor.getZ() + dirZ * along + sideZ * out)
						);
						bones.put(rib, step < 4 ? (Math.abs(sideX) > Math.abs(sideZ) ? Direction.Axis.X : Direction.Axis.Z) : Direction.Axis.Y);
						if (step == 8) {
							feet.add(rib);
						}
					}
				}
			}
		}
		// Skull at the head end (t = 1 side): a 5x4x5 block with two eye sockets.
		double headAlong = length * 0.5 + 1;
		int headX = floor.getX() + (int) Math.round(dirX * headAlong);
		int headZ = floor.getZ() + (int) Math.round(dirZ * headAlong);
		int headY = floor.getY() + 1;
		Set<BlockPos> hollow = new LinkedHashSet<>();
		for (int a = -2; a <= 2; a++) {
			for (int b = -2; b <= 2; b++) {
				for (int c = 0; c <= 3; c++) {
					boolean eye = c == 2 && Math.abs(b) == 1 && a == 2;
					boolean jaw = c == 0 && a == 2 && b == 0;
					BlockPos skull = new BlockPos(
						(int) Math.round(headX + dirX * a + sideX * b),
						headY + c,
						(int) Math.round(headZ + dirZ * a + sideZ * b)
					);
					if (eye || jaw) {
						hollow.add(skull);
						continue;
					}
					bones.put(skull, Direction.Axis.Y);
					if (c == 0) {
						feet.add(skull);
					}
				}
			}
		}
		bones.keySet().removeAll(hollow);
		feet.retainAll(bones.keySet());
		if (!rests(level, floor, feet, bones)) {
			return false;
		}
		int placed = 0;
		for (Map.Entry<BlockPos, Direction.Axis> bone : bones.entrySet()) {
			placed += bone(level, bone.getKey(), bone.getValue());
		}
		return placed > 0;
	}

	/** How far below a rib's end, the tail or the skull the ground may be: they're made that much longer. */
	private static final int LONGER = 3;

	/**
	 * Whether every end of a skeleton comes down on ground of the same biome as its middle's, or near enough over it to be
	 * made longer (which this adds to the bones). On a slope or a ledge it would hang in the air.
	 */
	private static boolean rests(WorldGenLevel level, BlockPos floor, Set<BlockPos> feet, Map<BlockPos, Direction.Axis> bones) {
		if (!level.getBiome(floor).is(FOSSIL_BEDS)) {
			return false;
		}
		Map<BlockPos, Direction.Axis> longer = new LinkedHashMap<>();
		for (BlockPos foot : feet) {
			int gap = 0;
			while (gap <= LONGER && !level.getBlockState(foot.below(gap + 1)).isSolid() && !level.getBlockState(foot.below(gap)).isSolid()) {
				gap++;
			}
			if (gap > LONGER || !level.getBiome(foot).is(FOSSIL_BEDS)) {
				return false;
			}
			for (int down = 1; down <= gap; down++) {
				longer.put(foot.below(down), Direction.Axis.Y);
			}
		}
		bones.putAll(longer);
		return true;
	}

	/** Lowest air above solid ground, searching down from the origin (or up a little). */
	private static BlockPos findFloor(WorldGenLevel level, BlockPos origin) {
		BlockPos.MutableBlockPos pos = origin.mutable();
		if (!level.getBlockState(pos).isAir()) {
			// Start inside rock: look up for the cave above, within a few blocks.
			for (int i = 0; i < 6 && !level.getBlockState(pos).isAir(); i++) {
				pos.move(Direction.UP);
			}
			if (!level.getBlockState(pos).isAir()) {
				return null;
			}
		}
		for (int i = 0; i < 24; i++) {
			BlockState below = level.getBlockState(pos.below());
			if (below.isSolid() && below.getFluidState().isEmpty()) {
				return pos.immutable();
			}
			if (!below.isAir()) {
				return null;
			}
			pos.move(Direction.DOWN);
		}
		return null;
	}

	/** Places a bone block in air or plain rock (never fluids, bedrock or other features). */
	private static int bone(WorldGenLevel level, BlockPos pos, Direction.Axis axis) {
		BlockState current = level.getBlockState(pos);
		boolean replaceable = current.isAir()
			|| current.is(Blocks.DEEPSLATE) || current.is(Blocks.TUFF) || current.is(Blocks.CALCITE)
			|| current.is(Blocks.PACKED_MUD) || current.is(Blocks.DRIPSTONE_BLOCK) || current.is(Blocks.STONE);
		if (!replaceable || !current.getFluidState().isEmpty()) {
			return 0;
		}
		level.setBlock(pos, Blocks.BONE_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis), 2);
		return 1;
	}
}
