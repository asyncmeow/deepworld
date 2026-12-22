package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;

/**
 * {@code deepworld:away_from_lakes}: drops placements near a cavern lake or a showcase tunnel. For features that
 * carve air or add fluid (geodes, dungeons, springs), which would open a hole in a lake.
 */
public final class AwayFromLakesFilter implements PlacementFilter {
	public static final AwayFromLakesFilter INSTANCE = new AwayFromLakesFilter();
	public static final MapCodec<AwayFromLakesFilter> CODEC = MapCodec.unit(INSTANCE);

	private AwayFromLakesFilter() {
	}

	@Override
	public boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos origin) {
		// Also keeps these out of a showcase's tunnel, which a geode or room would plug.
		return !CavernLakes.inDryZone(origin.getX(), origin.getY(), origin.getZ())
			&& !Showcase.nearTunnel(origin.getX(), origin.getY(), origin.getZ(), 20);
	}

	@Override
	public MapCodec<AwayFromLakesFilter> codec() {
		return CODEC;
	}
}
