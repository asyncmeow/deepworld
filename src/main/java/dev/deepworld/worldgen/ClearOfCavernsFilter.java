package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * {@code deepworld:clear_of_caverns}: drops placements that could reach into one of the special caverns (or a cave village or
 * showcase). For fossils, which go in 15 to 24 blocks lower than the place tried and spread over the chunk, so one tried
 * in the rock could end up hanging in the open.
 */
public final class ClearOfCavernsFilter implements PlacementFilter {
	public static final ClearOfCavernsFilter INSTANCE = new ClearOfCavernsFilter();
	public static final MapCodec<ClearOfCavernsFilter> CODEC = MapCodec.unit(INSTANCE);

	private ClearOfCavernsFilter() {
	}

	@Override
	public boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos origin) {
		int x = origin.getX() & ~15;
		int z = origin.getZ() & ~15;
		return DeepMine.clear(new BoundingBox(x, origin.getY() - 26, z, x + 15, origin.getY(), z + 15));
	}

	@Override
	public MapCodec<ClearOfCavernsFilter> codec() {
		return CODEC;
	}
}
