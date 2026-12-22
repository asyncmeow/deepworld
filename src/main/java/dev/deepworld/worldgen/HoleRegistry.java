package dev.deepworld.worldgen;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Chunks being dug as holes, readable from worldgen threads. Shadow terrain around a hole
 * is kept to ordinary caves ({@link HoleGuardDensityFunction}) and side caverns stay away
 * from it, so a 16x16 hole dug straight down doesn't fall into a huge open space.
 * The saved copy lives in DeepWorldState; this is a published snapshot of it.
 */
public final class HoleRegistry {
	/** Full guard out to this many blocks from the hole chunk, fading to none at FADE. */
	public static final int GUARD = 16;
	public static final int FADE = 48;

	private static volatile LongLinkedOpenHashSet holes = new LongLinkedOpenHashSet();
	private static volatile int version;

	private HoleRegistry() {
	}

	public static void publish(long[] chunkKeys) {
		holes = new LongLinkedOpenHashSet(chunkKeys);
		version++;
	}

	/** Every registered hole, oldest first. */
	public static List<ChunkPos> all() {
		List<ChunkPos> result = new ArrayList<>();
		for (long key : holes) {
			result.add(ChunkPos.unpack(key));
		}
		return result;
	}

	/** A registered hole within this many chunks is the same hole: digging it wider doesn't start another. */
	public static final int SAME_HOLE = 4;

	/** Whether the chunk is a registered hole's, or close enough to one to be part of it. */
	public static boolean partOfHole(ChunkPos chunk) {
		for (long key : holes) {
			ChunkPos hole = ChunkPos.unpack(key);
			if (Math.max(Math.abs(hole.x() - chunk.x()), Math.abs(hole.z() - chunk.z())) <= SAME_HOLE) {
				return true;
			}
		}
		return false;
	}

	public static int version() {
		return version;
	}

	/** Holes whose fade zone touches the given block rectangle. */
	public static List<ChunkPos> near(int minX, int minZ, int maxX, int maxZ) {
		return nearWithin(minX, minZ, maxX, maxZ, FADE);
	}

	/** Holes within {@code pad} blocks of the given block rectangle. */
	public static List<ChunkPos> nearWithin(int minX, int minZ, int maxX, int maxZ, int pad) {
		LongLinkedOpenHashSet snapshot = holes;
		List<ChunkPos> result = new ArrayList<>(0);
		if (snapshot.isEmpty()) {
			return result;
		}
		int fromX = (minX - pad) >> 4;
		int toX = (maxX + pad) >> 4;
		int fromZ = (minZ - pad) >> 4;
		int toZ = (maxZ + pad) >> 4;
		if ((long) (toX - fromX + 1) * (toZ - fromZ + 1) > snapshot.size()) {
			for (long key : snapshot) {
				ChunkPos pos = ChunkPos.unpack(key);
				if (pos.x() >= fromX && pos.x() <= toX && pos.z() >= fromZ && pos.z() <= toZ) {
					result.add(pos);
				}
			}
		} else {
			for (int cx = fromX; cx <= toX; cx++) {
				for (int cz = fromZ; cz <= toZ; cz++) {
					if (snapshot.contains(ChunkPos.pack(cx, cz))) {
						result.add(new ChunkPos(cx, cz));
					}
				}
			}
		}
		return result;
	}

	/** 1 within GUARD blocks of a hole chunk, fading linearly to 0 at FADE. */
	public static double weight(List<ChunkPos> holes, int x, int z) {
		double best = 0.0;
		for (ChunkPos hole : holes) {
			int dx = Math.max(0, Math.max(hole.getMinBlockX() - x, x - hole.getMaxBlockX()));
			int dz = Math.max(0, Math.max(hole.getMinBlockZ() - z, z - hole.getMaxBlockZ()));
			double distance = Math.sqrt(dx * dx + dz * dz);
			double w = distance <= GUARD ? 1.0 : 1.0 - (distance - GUARD) / (FADE - GUARD);
			best = Math.max(best, w);
		}
		return Math.clamp(best, 0.0, 1.0);
	}
}
