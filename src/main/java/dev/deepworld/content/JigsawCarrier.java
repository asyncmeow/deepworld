package dev.deepworld.content;

import com.google.gson.JsonObject;
import net.minecraft.core.FrontAndTop;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumMap;
import java.util.Map;

/**
 * Deep World's custom full blocks are shown to players with the pack as jigsaw block states,
 * retextured by the pack's {@code jigsaw.json}. Jigsaws can't be had in survival, and unlike
 * note blocks (Polymer's usual carrier) their state never changes when a neighbour does, so a
 * client never predicts a different state and flashes the carrier block (breaking the block
 * above a note block makes the client recalculate its instrument). Jigsaws are unbreakable
 * client-side; Polymer handles the mining on the server. 12 orientations, so at most 12 blocks.
 */
public final class JigsawCarrier {
	/** In the order blocks are given them. */
	private static final FrontAndTop[] ORDER = {
		FrontAndTop.UP_NORTH, FrontAndTop.UP_EAST, FrontAndTop.UP_SOUTH, FrontAndTop.UP_WEST,
		FrontAndTop.DOWN_NORTH, FrontAndTop.DOWN_EAST, FrontAndTop.DOWN_SOUTH, FrontAndTop.DOWN_WEST,
		FrontAndTop.NORTH_UP, FrontAndTop.EAST_UP, FrontAndTop.SOUTH_UP, FrontAndTop.WEST_UP
	};
	/** Vanilla's rotations of its jigsaw model for each orientation (x, y), kept for jigsaws not taken. */
	private static final Map<FrontAndTop, int[]> VANILLA = new EnumMap<>(FrontAndTop.class);
	private static final Map<FrontAndTop, String> TAKEN = new EnumMap<>(FrontAndTop.class);

	static {
		VANILLA.put(FrontAndTop.DOWN_EAST, new int[]{90, 90});
		VANILLA.put(FrontAndTop.DOWN_NORTH, new int[]{90, 0});
		VANILLA.put(FrontAndTop.DOWN_SOUTH, new int[]{90, 180});
		VANILLA.put(FrontAndTop.DOWN_WEST, new int[]{90, 270});
		VANILLA.put(FrontAndTop.EAST_UP, new int[]{0, 90});
		VANILLA.put(FrontAndTop.NORTH_UP, new int[]{0, 0});
		VANILLA.put(FrontAndTop.SOUTH_UP, new int[]{0, 180});
		VANILLA.put(FrontAndTop.UP_EAST, new int[]{270, 270});
		VANILLA.put(FrontAndTop.UP_NORTH, new int[]{270, 180});
		VANILLA.put(FrontAndTop.UP_SOUTH, new int[]{270, 0});
		VANILLA.put(FrontAndTop.UP_WEST, new int[]{270, 90});
		VANILLA.put(FrontAndTop.WEST_UP, new int[]{0, 270});
	}

	private JigsawCarrier() {
	}

	/** Takes the next free jigsaw state for a block drawn with {@code deepworld:block/<model>}. */
	public static synchronized BlockState request(String model) {
		for (FrontAndTop orientation : ORDER) {
			if (!TAKEN.containsKey(orientation)) {
				TAKEN.put(orientation, model);
				return Blocks.JIGSAW.defaultBlockState().setValue(JigsawBlock.ORIENTATION, orientation);
			}
		}
		throw new IllegalStateException("Out of jigsaw states for custom blocks (12 at most)");
	}

	/** The pack's {@code assets/minecraft/blockstates/jigsaw.json}: taken states drawn as their block, the rest as vanilla's. */
	public static String blockstates() {
		JsonObject variants = new JsonObject();
		for (FrontAndTop orientation : FrontAndTop.values()) {
			JsonObject variant = new JsonObject();
			String model = TAKEN.get(orientation);
			if (model != null) {
				variant.addProperty("model", "deepworld:block/" + model);
			} else {
				variant.addProperty("model", "minecraft:block/jigsaw");
				int[] rotation = VANILLA.get(orientation);
				if (rotation[0] != 0) {
					variant.addProperty("x", rotation[0]);
				}
				if (rotation[1] != 0) {
					variant.addProperty("y", rotation[1]);
				}
			}
			variants.add("orientation=" + orientation.getSerializedName(), variant);
		}
		JsonObject root = new JsonObject();
		root.add("variants", variants);
		return root.toString();
	}
}
