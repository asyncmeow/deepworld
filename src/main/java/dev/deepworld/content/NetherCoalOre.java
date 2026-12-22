package dev.deepworld.content;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Coal ore in netherrack, for the nether-like bands where vanilla's (which only replaces stone) can't be. Drops coal, and experience as coal ore does. */
public final class NetherCoalOre extends TexturedBlock {
	public NetherCoalOre(Properties properties) {
		super(properties, "nether_coal_ore", Blocks.COAL_ORE.defaultBlockState());
	}

	@Override
	protected void spawnAfterBreak(BlockState state, ServerLevel level, BlockPos pos, ItemStack tool, boolean dropExperience, Entity breaker) {
		super.spawnAfterBreak(state, level, pos, tool, dropExperience, breaker);
		if (dropExperience) {
			this.tryDropExperience(level, pos, tool, UniformInt.of(0, 2));
		}
	}
}
