package dev.deepworld.content;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CopperBulbBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The updraft column block. One placed in the middle of a ring of copper bulbs (the lift shaft's: a 3x3 opening with
 * bulbs all round it, level with the block) lights them, and they go out when it's taken away.
 */
public final class ColumnBlock extends DisplayedBlock {
	/** Bulbs needed for a ring to count, of the 12 round a 3x3 opening. */
	private static final int RING = 9;

	public ColumnBlock(Properties properties, BlockState standIn) {
		super(properties, standIn);
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
		super.onPlace(state, level, pos, oldState, movedByPiston);
		if (!oldState.is(this) && level instanceof ServerLevel server) {
			ring(server, pos, true);
		}
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
		super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
		ring(level, pos, false);
	}

	@Override
	protected void tickNear(ServerLevel level, BlockPos pos) {
		Updraft.wind(level, pos);
	}

	@Override
	protected float viewRange() {
		// Seen from far up or down the shaft.
		return 3.0F;
	}

	private static void ring(ServerLevel level, BlockPos pos, boolean lit) {
		java.util.List<BlockPos> bulbs = new java.util.ArrayList<>();
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				if (Math.max(Math.abs(dx), Math.abs(dz)) == 2 && Math.abs(dx) != Math.abs(dz)) {
					BlockPos at = pos.offset(dx, 0, dz);
					if (level.isLoaded(at) && level.getBlockState(at).getBlock() instanceof CopperBulbBlock) {
						bulbs.add(at);
					}
				}
			}
		}
		if (bulbs.size() < RING) {
			return;
		}
		boolean changed = false;
		for (BlockPos at : bulbs) {
			BlockState bulb = level.getBlockState(at);
			if (bulb.getValue(CopperBulbBlock.LIT) != lit) {
				level.setBlock(at, bulb.setValue(CopperBulbBlock.LIT, lit), Block.UPDATE_CLIENTS);
				changed = true;
			}
		}
		if (changed) {
			level.playSound(null, pos, lit ? SoundEvents.COPPER_BULB_TURN_ON : SoundEvents.COPPER_BULB_TURN_OFF, SoundSource.BLOCKS, 1.0F, 1.0F);
		}
	}
}
