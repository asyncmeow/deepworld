package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A warren beside every hole in its candle warrens pocket, just above the cave village (on the
 * village's side when it's placed already): chambers joined into a long branching burrow, walled in
 * waxed copper (it never turns green), with hundreds of lit candles on every ledge and the odd
 * copper lantern. Who keeps them lit is left open.
 */
public final class CandleWarren extends PocketCave {
	public static final String ID = "candle_warren";
	/** Used for triggering; the warren sits at the hole's pocket centre (-460..-440), above the village (-500). */
	private static final int DEPTH = -450;
	private static final int CHAMBERS = 12;
	private static final int BRANCHES = 6;
	/** The warren's side burrows: shorter tunnels, nearly always ending in a room. */
	private static final SystemShape WARREN = new SystemShape(10, 24, 1.8, 2.8, 0.3, 0.85, 4.0, 7.0, 2, 0.35);
	private static final BlockState[] SHELL = block("waxed_copper_block", "waxed_copper_block", "waxed_exposed_copper", "waxed_weathered_copper",
		"waxed_oxidized_copper", "waxed_cut_copper", "waxed_exposed_cut_copper", "deepslate", "deepslate");
	private static final BlockState LANTERN = block("waxed_copper_lantern")[0].setValue(LanternBlock.HANGING, true);
	/** Candle colours, warm ones more often. */
	private static final Block[] CANDLES = {Blocks.CANDLE, Blocks.CANDLE, Blocks.CANDLE, Blocks.DYED_CANDLE.pick(DyeColor.WHITE),
		Blocks.DYED_CANDLE.pick(DyeColor.WHITE), Blocks.DYED_CANDLE.pick(DyeColor.YELLOW), Blocks.DYED_CANDLE.pick(DyeColor.ORANGE),
		Blocks.DYED_CANDLE.pick(DyeColor.BROWN), Blocks.DYED_CANDLE.pick(DyeColor.RED)};

	public CandleWarren() {
		super(ID, "candle_warrens", DEPTH);
	}

	private static BlockState[] block(String... ids) {
		BlockState[] states = new BlockState[ids.length];
		for (int i = 0; i < ids.length; i++) {
			states[i] = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(ids[i])).defaultBlockState();
		}
		return states;
	}

	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		return PocketCave.near(state, ID, hole);
	}

	@Override
	protected List<Direction> sides(ServerLevel overworld, ChunkPos hole, RandomSource random) {
		List<Direction> sides = super.sides(overworld, hole, random);
		// The village's side first: the warren sits right above the village passage.
		for (long packed : DeepWorldState.get(overworld).anchorPlacements(HoleVillageAnchor.ID)) {
			BlockPos village = BlockPos.of(packed);
			if (Math.abs((village.getX() >> 4) - hole.x()) <= 8 && Math.abs((village.getZ() >> 4) - hole.z()) <= 8) {
				int dx = village.getX() - hole.getMiddleBlockX();
				int dz = village.getZ() - hole.getMiddleBlockZ();
				sides.sort(java.util.Comparator.comparingInt(d -> -(d.getStepX() * dx + d.getStepZ() * dz)));
				break;
			}
		}
		return sides;
	}

	@Override
	protected int footprintRadius() {
		return 8;
	}

	@Override
	protected List<CavernField.Cavern> caverns(ChunkPos hole, Direction side, int cy, long seed) {
		Random random = new Random(seed ^ side.ordinal());
		List<CavernField.Cavern> caverns = new ArrayList<>();
		double away = Math.atan2(side.getStepZ(), side.getStepX());
		// The first chamber reaches into the hole's footprint, so digging the hole opens it.
		BlockPos first = HoleWallTunnel.out(hole, side, 10, cy);
		caverns.add(cavern(first.getX(), cy, first.getZ(), 6.0, 4.0, 2.0, 6.0));
		// A main burrow wandering outward, then branches off its chambers, some branching again.
		burrow(caverns, random, caverns.getFirst(), away, CHAMBERS, 4.0, 8.0, 0.8, 1.2, 8);
		// Side tunnels off its chambers to more rooms (the warren's burrows), branching again.
		int rooms = caverns.size();
		for (int i = 0; i < BRANCHES; i++) {
			CavernField.Cavern from = caverns.get(1 + random.nextInt(rooms - 1));
			double angle = away + (random.nextBoolean() ? 1 : -1) * (Math.PI / 2.5 + random.nextDouble() * 0.6);
			system(caverns, random, from.cx(), from.cy() - 1, from.cz(), angle, 0.0, 1, WARREN, hole.getMiddleBlockX(),
				hole.getMiddleBlockZ(), footprintRadius() * 16 - 6, hole.getMiddleBlockX(), hole.getMiddleBlockZ(), 14);
		}
		return caverns;
	}

	@Override
	protected BlockState shell(long seed, int x, int y, int z) {
		return SHELL[patch(seed, x, y, z, SHELL.length)];
	}

	@Override
	protected void decorate(ServerLevel shadow, List<BlockPos> open, RandomSource random, int flags) {
		for (BlockPos at : open) {
			if (!shadow.getBlockState(at).isAir()) {
				continue;
			}
			if (floor(shadow, at)) {
				if (random.nextFloat() < 0.3F) {
					Block candle = CANDLES[random.nextInt(CANDLES.length)];
					shadow.setBlock(at, candle.defaultBlockState().setValue(CandleBlock.CANDLES, 1 + random.nextInt(4)).setValue(CandleBlock.LIT, true), flags);
				}
			} else if (ceiling(shadow, at) && random.nextFloat() < 0.025F) {
				shadow.setBlock(at, LANTERN, flags);
			}
		}
	}
}
