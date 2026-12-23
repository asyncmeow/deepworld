package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Whether a block change in the deep is only water or lava flowing by itself. Such a change isn't a player's, so it
 * isn't recorded: recorded blocks survive a re-copy, and a flooded cave opened by the hole would keep its water,
 * standing in rock, through a village built there later. Fluids a player pours are recorded (the source is), and
 * so is everything above the band, where the hole detection needs it.
 */
public final class FluidFlow {
	private static final int BAND_BOTTOM = -64;
	/** Only read and written on the server thread. */
	private static boolean flowing;

	private FluidFlow() {
	}

	/** Marks a fluid's tick as running; returns what to give {@link #end}. */
	public static boolean start() {
		boolean before = flowing;
		flowing = true;
		return before;
	}

	public static void end(boolean before) {
		flowing = before;
	}

	public static boolean isFlow(BlockPos pos, BlockState now) {
		// Bubble columns come and go with the water they stand in, on a block tick of their own.
		return pos.getY() < BAND_BOTTOM && (flowing || now.is(Blocks.BUBBLE_COLUMN));
	}
}
