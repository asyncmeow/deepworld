package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Simplified Engine tunnel: picks a deep heading, winds up, then carves a capsule wave. */
public final class EngineManager {
	private static final int WINDUP_TICKS = 40;
	private static final double SPEED = 1.5;
	private static final int MAX_DISTANCE = 1000;
	private static ActiveTunnel active;

	private EngineManager() {
	}

	public static boolean start(ServerLevel level, BlockPos origin) {
		if (active != null) {
			return false;
		}
		Path path = findPath(level, origin);
		active = new ActiveTunnel(level, Vec3.atCenterOf(origin), path, WINDUP_TICKS);
		return true;
	}

	public static void tick(ServerLevel level) {
		if (active == null || active.level != level) {
			return;
		}
		if (active.ticks-- > 0) {
			if (active.ticks % 10 == 0) {
				level.playSound(null, BlockPos.containing(active.center), SoundEvents.AMETHYST_BLOCK_CHIME,
					SoundSource.BLOCKS, 0.8F, 0.6F + (WINDUP_TICKS - active.ticks) / 100.0F);
			}
			return;
		}

		if (active.travelled == 0) {
			dev.deepworld.audio.DeepAudio.event("engine_fires", level, active.center);
		}
		active.center = active.center.add(active.path.direction.scale(SPEED));
		active.travelled += SPEED;
		carveCapsule(level, BlockPos.containing(active.center), 3);
		FillManager.debugFillSection(level, BlockPos.containing(active.center));

		level.sendParticles(ParticleTypes.EXPLOSION,
			active.center.x, active.center.y, active.center.z, 2, 0.5, 0.5, 0.5, 0.0);
		if (active.travelled % 15 < SPEED) {
			level.playSound(null, BlockPos.containing(active.center), SoundEvents.GENERIC_EXPLODE.value(),
				SoundSource.BLOCKS, 0.5F, 0.75F);
		}

		if (active.travelled >= active.path.distance) {
			active = null;
		}
	}

	private static void carveCapsule(ServerLevel level, BlockPos center, int radius) {
		DeepWorldState state = DeepWorldState.get(level);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = -radius; x <= radius; x++) {
			for (int y = -radius; y <= radius; y++) {
				for (int z = -radius; z <= radius; z++) {
					if (x * x + y * y + z * z > radius * radius) {
						continue;
					}
					pos.set(center.getX() + x, center.getY() + y, center.getZ() + z);
					if (level.isOutsideBuildHeight(pos)) {
						continue;
					}
					BlockState blockState = level.getBlockState(pos);
					if (blockState.isAir() || blockState.is(Blocks.BEDROCK)) {
						continue;
					}
					if (state.isChanged(pos) && !blockState.isAir()) {
						// Player-built or otherwise changed blocks stop the wave.
						continue;
					}
					if (blockState.is(BlockTags.ORES)) {
						Block.popResource(level, pos, new ItemStack(blockState.getBlock()));
					}
					level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
				}
			}
		}
	}

	private static Path findPath(ServerLevel level, BlockPos origin) {
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isLastVillagePlaced()) {
			BlockPos target = BlockPos.of(state.lastVillagePos());
			Vec3 delta = Vec3.atCenterOf(target).subtract(Vec3.atCenterOf(origin));
			double distance = Math.clamp(delta.length(), 300.0, MAX_DISTANCE);
			if (delta.lengthSqr() > 1.0) {
				return new Path(delta.normalize(), distance);
			}
		}

		Vec3 bestDirection = new Vec3(1, 0, 0);
		double bestScore = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < 64; i++) {
			double yaw = Math.PI * 2.0 * i / 64.0;
			double pitch = (i % 3 - 1) * 0.08;
			Vec3 direction = new Vec3(
				Math.cos(yaw) * Math.cos(pitch),
				Math.sin(pitch),
				Math.sin(yaw) * Math.cos(pitch)
			).normalize();
			double score = scorePath(level, origin, direction);
			if (score > bestScore) {
				bestScore = score;
				bestDirection = direction;
			}
		}
		return new Path(bestDirection, 600.0);
	}

	private static double scorePath(ServerLevel level, BlockPos origin, Vec3 direction) {
		double score = 0.0;
		for (int distance = 32; distance <= 640; distance += 32) {
			BlockPos pos = BlockPos.containing(
				origin.getX() + direction.x * distance,
				origin.getY() + direction.y * distance,
				origin.getZ() + direction.z * distance
			);
			if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) {
				continue;
			}
			BlockState state = level.getBlockState(pos);
			score += state.isAir() ? 2.0 : -0.2;
			if (level.getBiome(pos).is(net.minecraft.tags.BiomeTags.IS_OVERWORLD)) {
				score += 0.1;
			}
		}
		return score;
	}

	private record Path(Vec3 direction, double distance) {
	}

	private static final class ActiveTunnel {
		private final ServerLevel level;
		private final Path path;
		private Vec3 center;
		private int ticks;
		private double travelled;

		private ActiveTunnel(ServerLevel level, Vec3 center, Path path, int ticks) {
			this.level = level;
			this.center = center;
			this.path = path;
			this.ticks = ticks;
		}
	}
}
