package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Anchored structures: content that has to be near where players actually dig, placed on
 * demand into the shadow dimension before the space it occupies is copied into the overworld.
 *
 * <p>Trigger, whichever comes first: a player near a hole, or a player who got deep through
 * caves, coming within {@link Anchored#triggerAbove()} blocks above the structure's depth.
 * The structure is placed beside the player's hole (or beside the player if not in a hole),
 * in unfilled space, connected to the hole wall. Placements are saved in DeepWorldState.
 */
public final class AnchorSystem {
	public interface Anchored {
		String id();

		/** The structure's main depth. */
		int depth();

		/** The depth at a given hole (the hole's {@link HoleLayout} for things it moves); {@link #depth} otherwise. */
		default int depthFor(ChunkPos hole) {
			return this.depth();
		}

		/** How far above the depth a player triggers placement. */
		int triggerAbove();

		boolean isPlaced(DeepWorldState state);

		/** For structures placed once per hole rather than once per server. */
		default boolean isPlacedFor(DeepWorldState state, ChunkPos hole) {
			return this.isPlaced(state);
		}

		/**
		 * Shadow chunks the structure can touch. Placement waits until all of them are generated
		 * (they're queued for background generation meanwhile), so it never has to generate
		 * terrain on the server thread. Default: within 6 chunks of the hole.
		 */
		default java.util.Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
			return squareAround(hole, 6);
		}

		/** True if it only goes beside a registered hole (not beside a player exploring caves). */
		default boolean requiresHole() {
			return false;
		}

		/** Places into the shadow dimension. Returns the origin to save, or null to try again later. */
		BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random);
	}

	private static final List<Anchored> STRUCTURES = List.of(new LiftShaft(), new UpdraftCave(), new RootCave(), new SnowCave(), new CandleWarren(), new OvergrowthCave(), SulfurCave.first(), SulfurCave.second(), new MirrorPassage(), new ShardPassage(), new LatticePassage(), CavernPassage.LOW_GRAVITY, CavernPassage.SCALE_FIELDS, CavernPassage.STOPPED_TIME, new OtherHole(), new HoleVillageAnchor(), new LastVillage());

	private AnchorSystem() {
	}

	/** Ticks between two structures placed one after the other: placing several in one tick stalled the server for a second. */
	private static final long APART = 5L;
	private static boolean more;

	public static void tick(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD || level.getGameTime() % (more ? APART : 40L) != 0L) {
			return;
		}
		more = false;
		ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		for (ServerPlayer player : level.players()) {
			if (player.isSpectator()) {
				continue;
			}
			int y = player.getBlockY();
			ChunkPos nearHole = nearestHole(state, player.chunkPosition());
			for (Anchored structure : STRUCTURES) {
				if (structure.requiresHole() && nearHole == null) {
					continue;
				}
				ChunkPos hole = nearHole != null ? nearHole : player.chunkPosition();
				int depth = structure.depthFor(hole);
				if (y > depth + structure.triggerAbove() || y < depth - 200) {
					continue;
				}
				if (structure.isPlacedFor(state, hole)) {
					continue;
				}
				if (place(level, shadow, state, structure, hole)) {
					// The next one waits its turn.
					more = true;
					return;
				}
			}
		}
	}

	/** The anchored structure with this id, or null. */
	public static Anchored find(String id) {
		for (Anchored structure : STRUCTURES) {
			if (structure.id().equals(id)) {
				return structure;
			}
		}
		return null;
	}

	/** For /deepworld place lastvillage and tests: place one structure now, beside the given chunk. */
	public static boolean forcePlace(ServerLevel level, String id, ChunkPos hole) {
		ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		DeepWorldState state = DeepWorldState.get(level);
		for (Anchored structure : STRUCTURES) {
			if (structure.id().equals(id)) {
				return place(level, shadow, state, structure, hole);
			}
		}
		return false;
	}

	public static java.util.List<Long> squareAround(ChunkPos centre, int radius) {
		java.util.List<Long> chunks = new java.util.ArrayList<>();
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dz = -radius; dz <= radius; dz++) {
				chunks.add(ChunkPos.pack(centre.x() + dx, centre.z() + dz));
			}
		}
		return chunks;
	}

	/** True once every chunk in the footprint is generated; otherwise queues the missing ones. */
	private static boolean ready(ServerLevel level, DeepWorldState state, Anchored structure, ChunkPos hole) {
		boolean ready = true;
		for (long key : structure.footprint(level, hole)) {
			if (!state.isPregenerated(key)) {
				PregenManager.queueChunk(state, key);
				ready = false;
			}
		}
		return ready;
	}

	private static boolean place(ServerLevel level, ServerLevel shadow, DeepWorldState state, Anchored structure, ChunkPos hole) {
		// A passage leads into a cavern that may still have to be made (LateZones).
		if (!ready(level, state, structure, hole) || structure.id().endsWith("_passage") && LateZones.pending(state, hole)) {
			return false;
		}
		RandomSource random = RandomSource.create(level.getSeed() ^ hole.pack() ^ structure.id().hashCode());
		long start = System.nanoTime();
		BlockPos origin = structure.place(level, shadow, hole, random);
		if (origin == null) {
			return false;
		}
		state.addAnchorPlacement(structure.id(), origin.asLong());
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: placed anchored structure {} at {} (hole {}) in {} ms", structure.id(), origin.toShortString(), hole,
			(System.nanoTime() - start) / 1_000_000L);
		return true;
	}

	/** The registered hole within 2 chunks, or null. */
	private static ChunkPos nearestHole(DeepWorldState state, ChunkPos at) {
		ChunkPos best = null;
		int bestDistance = 3;
		for (long key : state.holeChunkKeys()) {
			ChunkPos hole = ChunkPos.unpack(key);
			int distance = Math.max(Math.abs(hole.x() - at.x()), Math.abs(hole.z() - at.z()));
			if (distance < bestDistance) {
				bestDistance = distance;
				best = hole;
			}
		}
		return best;
	}

	/** True if any overworld section in the box has already been copied from the shadow. */
	public static boolean anyFilled(ServerLevel overworld, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		DeepWorldState state = DeepWorldState.get(overworld);
		for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
				for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
					if (state.isFilled(DeepWorldState.sectionKey(cx, sy, cz))) {
						return true;
					}
				}
			}
		}
		return false;
	}

}
