package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

/**
 * {@code deepworld:showcase_tunnel}: the last feature in every deep biome. Clears whatever
 * ended up inside a showcase tunnel in this chunk after the terrain was shaped (aquifer
 * barriers, geodes, ore blobs, anything a later step put there), so the way from the hole to
 * its showcase is always open. Runs once per chunk (placed at the chunk's corner).
 */
public record ShowcaseTunnelFeature() implements Feature {
	public static final MapCodec<ShowcaseTunnelFeature> CODEC = MapCodec.unit(ShowcaseTunnelFeature::new);

	@Override
	public MapCodec<ShowcaseTunnelFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int[] span = Showcase.tunnelSpanY(minX, minZ, minX + 15, minZ + 15);
		if (span == null) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		boolean changed = false;
		for (int x = minX; x <= minX + 15; x++) {
			for (int z = minZ; z <= minZ + 15; z++) {
				for (int y = span[0]; y <= span[1]; y++) {
					if (!Showcase.inTunnel(x, y, z)) {
						continue;
					}
					BlockState state = level.getBlockState(pos.set(x, y, z));
					if (!state.isAir() && state.getFluidState().isEmpty() && !state.is(Blocks.BEDROCK)) {
						level.setBlock(pos, air, 2);
						changed = true;
					}
				}
			}
		}
		return changed;
	}
}
