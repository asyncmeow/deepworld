package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The one netherite upgrade template in the world. Vanilla's come from bastions, which this world never reaches, and one
 * is enough: it can be copied at a crafting table. It goes in the barrel by the door of the copper golems'
 * store at the top of the first hole's lift ({@link LiftWorkshops}).
 */
public final class NetheriteTemplate {
	private static final String ID = "netherite_template";

	private NetheriteTemplate() {
	}

	/** True until the world has its template. */
	public static boolean missing(ServerLevel level) {
		return missing(DeepWorldState.get(level.getServer().overworld()));
	}

	static boolean missing(DeepWorldState state) {
		return state.anchorPlacements(ID).isEmpty();
	}

	/** Where it was put, or null. */
	static BlockPos placed(DeepWorldState state) {
		return missing(state) ? null : BlockPos.of(state.anchorPlacements(ID).iterator().next());
	}

	/** Puts it in an empty slot of the container at {@code pos}, and records it. False if there's no container or no room. */
	public static boolean put(ServerLevel overworld, ServerLevel level, BlockPos pos, RandomSource random) {
		if (!missing(overworld) || !(level.getBlockEntity(pos) instanceof Container container)) {
			return false;
		}
		if (container instanceof net.minecraft.world.RandomizableContainer loot && loot.getLootTable() != null) {
			// Fill it now: rolled later, its loot would replace what's put in here.
			loot.unpackLootTable(null);
		}
		int size = container.getContainerSize();
		int first = random.nextInt(size);
		for (int i = 0; i < size; i++) {
			int slot = (first + i) % size;
			if (container.getItem(slot).isEmpty()) {
				container.setItem(slot, new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE));
				container.setChanged();
				DeepWorldState.get(overworld.getServer().overworld()).addAnchorPlacement(ID, pos.asLong());
				DeepWorld.LOGGER.info("Deep World: the netherite upgrade template is in the container at {} in {}",
					pos.toShortString(), level.dimension().identifier());
				return true;
			}
		}
		return false;
	}
}
