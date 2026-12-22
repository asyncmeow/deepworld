package dev.deepworld.worldgen;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Operator test tool. Breaking a block with it clears that whole Y-layer of the chunk
 * (blocks and fluids, no drops). Bedrock is left alone, so the band still has to be
 * revealed the normal way. Removals go through Level#setBlock, so they count as
 * player changes for the reveal trigger.
 */
public final class DebugPickaxe {
	private static final String TAG = "deepworld_layer_pickaxe";

	private DebugPickaxe() {
	}

	public static ItemStack create() {
		ItemStack stack = new ItemStack(Items.NETHERITE_PICKAXE);
		CompoundTag tag = new CompoundTag();
		tag.putBoolean(TAG, true);
		stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("Layer Pickaxe (debug)"));
		stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
		return stack;
	}

	public static boolean isDebugPickaxe(ItemStack stack) {
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		return data != null && data.copyTag().getBooleanOr(TAG, false);
	}

	public static void register() {
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
			if (level instanceof ServerLevel serverLevel
				&& player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)
				&& isDebugPickaxe(player.getMainHandItem())) {
				clearLayer(serverLevel, pos);
			}
		});
	}

	/** Flag 2 (send to clients) plus no drops and no container spills. */
	private static final int CLEAR_FLAGS = net.minecraft.world.level.block.Block.UPDATE_CLIENTS
		| net.minecraft.world.level.block.Block.UPDATE_SUPPRESS_DROPS
		| net.minecraft.world.level.block.Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;

	public record ClearResult(int bottomY, int cleared, int walled) {
	}

	/**
	 * Removes every non-bedrock block in the chunk from two above each column's highest bedrock (leaving
	 * the block directly on top of it) up to the build limit, then walls in fluids in the neighbouring chunks so they can't pour in.
	 */
	public static ClearResult clearChunk(ServerLevel level, ChunkPos chunkPos) {
		return clearChunk(level, chunkPos, 1);
	}

	/**
	 * Removes every block in the chunk from the build limit down to {@code bottomY} (inclusive),
	 * except bedrock, walling in neighbouring fluids first. Counts as player changes, like
	 * digging, so the fill leaves the space open.
	 */
	public static ClearResult clearChunkTo(ServerLevel level, ChunkPos chunkPos, int bottomY) {
		int[] columnBottom = new int[256];
		java.util.Arrays.fill(columnBottom, Math.max(bottomY, level.getMinY()));
		return clear(level, chunkPos, columnBottom);
	}

	/** keepLayers: how many blocks directly above each column's bedrock to leave (0 exposes the bedrock). */
	public static ClearResult clearChunk(ServerLevel level, ChunkPos chunkPos, int keepLayers) {
		int minX = chunkPos.getMinBlockX();
		int minZ = chunkPos.getMinBlockZ();
		int maxX = chunkPos.getMaxBlockX();
		int maxZ = chunkPos.getMaxBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		// Per column: the first block to clear is two above that column's highest bedrock,
		// so the block directly above the bedrock stays.
		int[] columnBottom = new int[256];
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				int bedrockY = -64;
				for (int y = -59; y >= -64; y--) {
					if (level.getBlockState(pos.set(x, y, z)).is(Blocks.BEDROCK)) {
						bedrockY = y;
						break;
					}
				}
				columnBottom[(x - minX) * 16 + (z - minZ)] = bedrockY + 1 + keepLayers;
			}
		}
		return clear(level, chunkPos, columnBottom);
	}

	/** Clears each column from the build limit down to its entry in {@code columnBottom}, keeping bedrock. */
	private static ClearResult clear(ServerLevel level, ChunkPos chunkPos, int[] columnBottom) {
		int minX = chunkPos.getMinBlockX();
		int maxX = chunkPos.getMaxBlockX();
		int minZ = chunkPos.getMinBlockZ();
		int maxZ = chunkPos.getMaxBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int bottomY = Integer.MAX_VALUE;
		for (int bottom : columnBottom) {
			bottomY = Math.min(bottomY, bottom);
		}
		int topY = level.getMaxY();

		// Wall first, so nothing flows in while the chunk is being emptied.
		int walled = 0;
		for (int x = minX - 1; x <= maxX + 1; x++) {
			for (int z = minZ - 1; z <= maxZ + 1; z++) {
				boolean ringX = x < minX || x > maxX;
				boolean ringZ = z < minZ || z > maxZ;
				// Only the 1-block ring that shares a face with the chunk; fluids don't flow diagonally.
				if (ringX == ringZ) {
					continue;
				}
				for (int y = bottomY; y <= topY; y++) {
					pos.set(x, y, z);
					BlockState state = level.getBlockState(pos);
					if (needsWall(level, pos, state, minX, maxX, minZ, maxZ)) {
						level.setBlock(pos, Blocks.GLASS.defaultBlockState(), CLEAR_FLAGS);
						walled++;
					}
				}
			}
		}

		int cleared = 0;
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				for (int y = topY; y >= columnBottom[(x - minX) * 16 + (z - minZ)]; y--) {
					pos.set(x, y, z);
					BlockState state = level.getBlockState(pos);
					if (!state.isAir() && !state.is(Blocks.BEDROCK)) {
						level.setBlock(pos, Blocks.AIR.defaultBlockState(), CLEAR_FLAGS);
						cleared++;
					}
				}
			}
		}
		// Tens of thousands of changes in one tick: resend the chunk and its neighbours so no
		// client keeps a stale block from a dropped update.
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				var chunk = level.getChunkSource().getChunkNow(chunkPos.x() + dx, chunkPos.z() + dz);
				if (chunk != null) {
					FillManager.resendChunk(level, chunk);
				}
			}
		}
		return new ClearResult(bottomY, cleared, walled);
	}

	private static boolean needsWall(ServerLevel level, BlockPos pos, BlockState state, int minX, int maxX, int minZ, int maxZ) {
		if (!state.getFluidState().isEmpty()) {
			return true;
		}
		if (!state.canBeReplaced()) {
			return false;
		}
		// Open space next to fluid would let the fluid reach the cleared chunk through it.
		for (net.minecraft.core.Direction direction : new net.minecraft.core.Direction[] {
			net.minecraft.core.Direction.UP, net.minecraft.core.Direction.NORTH, net.minecraft.core.Direction.SOUTH,
			net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.EAST
		}) {
			BlockPos next = pos.relative(direction);
			boolean inside = next.getX() >= minX && next.getX() <= maxX && next.getZ() >= minZ && next.getZ() <= maxZ;
			if (!inside && !level.getFluidState(next).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	private static void clearLayer(ServerLevel level, BlockPos origin) {
		ChunkPos chunkPos = ChunkPos.containing(origin);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		// Wall in fluids in the neighbouring chunks' one-block ring at this layer first, as
		// clearchunk does, so nothing pours into the cleared layer.
		int minX = chunkPos.getMinBlockX();
		int maxX = chunkPos.getMaxBlockX();
		int minZ = chunkPos.getMinBlockZ();
		int maxZ = chunkPos.getMaxBlockZ();
		for (int x = minX - 1; x <= maxX + 1; x++) {
			for (int z = minZ - 1; z <= maxZ + 1; z++) {
				boolean ringX = x < minX || x > maxX;
				boolean ringZ = z < minZ || z > maxZ;
				if (ringX == ringZ) {
					continue;
				}
				pos.set(x, origin.getY(), z);
				BlockState state = level.getBlockState(pos);
				if (needsWall(level, pos, state, minX, maxX, minZ, maxZ)) {
					level.setBlock(pos, Blocks.GLASS.defaultBlockState(), CLEAR_FLAGS);
				}
			}
		}
		for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
			for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
				pos.set(x, origin.getY(), z);
				BlockState state = level.getBlockState(pos);
				if (!state.isAir() && !state.is(Blocks.BEDROCK)) {
					// Flag 2: send to clients without neighbour updates, so water and
					// gravel from the next layer don't immediately pour in.
					level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
				}
			}
		}
	}
}
