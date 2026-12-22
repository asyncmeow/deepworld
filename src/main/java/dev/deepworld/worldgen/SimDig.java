package dev.deepworld.worldgen;

import com.mojang.authlib.GameProfile;
import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import dev.deepworld.world.RevealManager;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.UUID;

/**
 * Test aid ({@code /deepworld sim dig}): a fake player digs a 16x16 hole from the surface to
 * the floor, the way players would, so systems that only run near players (fill, spread,
 * pregen, anchors, spawning, the reveal) run during profiling. Removed blocks count as player
 * changes. Every 200 ticks it logs depth, average tick time, loaded chunks, entities and fill
 * activity, so lag growth can be matched to depth.
 */
public final class SimDig {
	private static final GameProfile PROFILE = new GameProfile(UUID.fromString("8d6f4b7e-3a1c-4e55-9d2a-6b1f0c2e7a91"), "DeepWorldDigger");

	private enum Phase { DIG_ABOVE_BAND, REVEAL, DIG_DEEP, DONE }

	private static ChunkPos hole;
	private static Phase phase;
	private static int layer;
	private static int ticksPerLayer;
	private static int stopY = Integer.MIN_VALUE;
	private static FakePlayer digger;
	private static CommandSourceStack source;
	private static long startedAt;

	private SimDig() {
	}

	public static void start(CommandSourceStack commandSource, int layerTicks) {
		start(commandSource, layerTicks, Integer.MIN_VALUE);
	}

	/** Digs one layer every {@code layerTicks} ticks, stopping at {@code stop} (or the floor). */
	public static void start(CommandSourceStack commandSource, int layerTicks, int stop) {
		stopY = stop;
		ServerLevel level = commandSource.getLevel();
		hole = ChunkPos.containing(BlockPos.containing(commandSource.getPosition()));
		level.getChunk(hole.x(), hole.z());
		layer = level.getHeight(Heightmap.Types.WORLD_SURFACE, hole.getMiddleBlockX(), hole.getMiddleBlockZ());
		ticksPerLayer = Math.max(1, layerTicks);
		phase = Phase.DIG_ABOVE_BAND;
		source = commandSource;
		startedAt = level.getGameTime();
		digger = FakePlayer.get(level, PROFILE);
		digger.snapTo(hole.getMiddleBlockX() + 0.5, layer, hole.getMiddleBlockZ() + 0.5, 0.0F, 0.0F);
		level.addNewPlayer(digger);
		commandSource.sendSuccess(() -> DebugChat.auto("Simulated dig started in chunk " + hole + " from Y " + layer
			+ ", one layer every " + ticksPerLayer + " ticks" + (stopY == Integer.MIN_VALUE ? "" : ", stopping at Y " + stopY)), true);
	}

	/** Moves the simulated player (for tests that need a player somewhere else, e.g. exploring). */
	public static boolean moveTo(ServerLevel level, BlockPos pos) {
		if (digger == null || digger.isRemoved()) {
			return false;
		}
		digger.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
		level.getChunkSource().move(digger);
		return true;
	}

	/** The simulated player, if one is running (lets console tests use player-only commands). */
	public static net.minecraft.server.level.ServerPlayer player() {
		return digger != null && !digger.isRemoved() ? digger : null;
	}

	public static void stop() {
		if (digger != null) {
			digger.discard();
		}
		phase = Phase.DONE;
	}

	public static void tick(ServerLevel level) {
		if (phase == null || phase == Phase.DONE || level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
			return;
		}
		long elapsed = level.getGameTime() - startedAt;
		if (elapsed % 200L == 0L) {
			report(level);
		}
		if (elapsed % ticksPerLayer != 0L) {
			return;
		}
		switch (phase) {
			case DIG_ABOVE_BAND -> {
				clearLayer(level, layer, false);
				moveDigger(level, layer);
				layer--;
				if (layer < -59) {
					phase = Phase.REVEAL;
				}
			}
			case REVEAL -> {
				// Dig out the band between the bedrock, as players have to, then let the trigger fire.
				for (int y = -59; y >= -64; y--) {
					clearLayer(level, y, true);
				}
				RevealManager.forceReveal(level, hole.getMiddleBlockPosition(-60));
				layer = -65;
				phase = Phase.DIG_DEEP;
			}
			case DIG_DEEP -> {
				// Wait for the band to stop being bedrock before digging through it.
				if (level.getBlockState(hole.getMiddleBlockPosition(-64)).is(Blocks.BEDROCK)) {
					return;
				}
				if (layer == -65) {
					for (int y = -60; y >= -64; y--) {
						clearLayer(level, y, false);
					}
				}
				clearLayer(level, layer, false);
				moveDigger(level, layer);
				layer--;
				if (layer < level.getMinY() + 6) {
					phase = Phase.DONE;
					report(level);
					source.sendSuccess(() -> DebugChat.auto("Simulated dig reached the floor"), true);
				} else if (layer < stopY) {
					phase = Phase.DONE;
					report(level);
					int at = layer + 1;
					source.sendSuccess(() -> DebugChat.auto("Simulated dig stopped at Y " + at), true);
				}
			}
			default -> {
			}
		}
	}

	private static void clearLayer(ServerLevel level, int y, boolean keepBedrock) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = hole.getMinBlockX(); x <= hole.getMaxBlockX(); x++) {
			for (int z = hole.getMinBlockZ(); z <= hole.getMaxBlockZ(); z++) {
				pos.set(x, y, z);
				BlockState state = level.getBlockState(pos);
				if (state.isAir() || (keepBedrock && state.is(Blocks.BEDROCK))) {
					continue;
				}
				// Flag 3 like a player break (neighbour updates, so fluids and gravel react).
				level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
			}
		}
	}

	private static void moveDigger(ServerLevel level, int y) {
		digger.teleportTo(hole.getMiddleBlockX() + 0.5, y, hole.getMiddleBlockZ() + 0.5);
		level.getChunkSource().move(digger);
		// Real players tagged dw_follow (spectators, for profiling with a real client) ride along a few
		// blocks above the digger, looking down and slowly turning, so the client sees the hole like a digger would.
		var followers = level.getServer().getPlayerList().getPlayers().stream()
			.filter(p -> p.entityTags().contains("dw_follow")).toList();
		if (!followers.isEmpty()) {
			float yaw = (float) ((level.getGameTime() * 0.5) % 360.0) - 180.0F;
			String command = String.format(java.util.Locale.ROOT, "tp @a[tag=dw_follow] %.1f %d %.1f %.1f 50",
				hole.getMiddleBlockX() + 0.5, y + 3, hole.getMiddleBlockZ() + 0.5, yaw);
			var server = level.getServer();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput()
				.withLevel(level), command);
		}
	}

	private static void report(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		double mspt = level.getServer().getAverageTickTimeNanos() / 1.0e6;
		int entities = 0;
		for (var ignored : level.getAllEntities()) {
			entities++;
		}
		ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		Runtime runtime = Runtime.getRuntime();
		String line = String.format("[simdig] y=%d phase=%s mspt=%.1f loadedChunks=%d shadowChunks=%d heapMB=%d entities=%d filledSections=%d pregenQueue=%d",
			layer, phase, mspt, level.getChunkSource().getLoadedChunksCount(),
			shadow == null ? 0 : shadow.getChunkSource().getLoadedChunksCount(),
			(runtime.totalMemory() - runtime.freeMemory()) >> 20, entities, state.filledSectionCount(), PregenManager.queued());
		DeepWorld.LOGGER.info(line);
	}
}
