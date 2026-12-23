package dev.deepworld.worldgen;

import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The depths of the things each hole passes, worked out per hole from the world seed and the hole, so the order
 * down a hole isn't the same in every world. Some stay put: the updraft cave near the top (the first find), the hole
 * village (about -500), the overgrowth (about -820, the owner's call), the showcase and the Last Village at the floor.
 * The rest shuffle within their group, so the gentle things stay high and the strange ones deep, and each moves a
 * little off its slot:
 * <ul>
 * <li>pocket caves (the biome pockets, by biome name): root seam, snowfall caves, candle warrens;
 * <li>middle zones: mirror caves, low gravity, scale fields;
 * <li>deep zones: shard field, stopped time, lattice;
 * <li>sulfur caves: one near -728, and at about half the holes a second among the deep zones;
 * <li>colour bands: the five palettes as thin layers round the hole between -1120 and -1920, in a different order
 * per hole, kept out of the depths the zones use.
 * </ul>
 * Everything that places one of these asks {@link #depth}; anything that only needs to know whether a hole's zone
 * could be near a height asks {@link #lowest} and {@link #highest}.
 */
public final class HoleLayout {
	private record Group(String[] keys, int[] slots, int jitter) {
	}

	private static final Group POCKETS = new Group(new String[]{"root_seam", "snowfall_caves", "candle_warrens"},
		new int[]{-230, -340, -435}, 10);
	private static final Group MIDDLE = new Group(new String[]{"mirror", "low_gravity", "scale_fields"},
		new int[]{-630, -1000, -1160}, 15);
	private static final Group DEEP = new Group(new String[]{"shard", "stopped_time", "lattice"},
		new int[]{-1340, -1480, -1620}, 12);
	private static final Group[] GROUPS = {POCKETS, MIDDLE, DEEP};

	/** The sulfur caves: one at every hole between the mirror caves' slot and the overgrowth, and a second at about half, in the deep. */
	public static final String SULFUR = "sulfur_caves";
	public static final String SULFUR_TWO = "sulfur_caves_two";
	static final int SULFUR_Y = -728;
	private static final int SULFUR_JITTER = 8;
	/** How often one is tried for: with the holes that have no room for it, about half end up with one. */
	private static final double SECOND_SULFUR = 0.8;
	/** How far the second reaches above and below its depth: its biome with the edge wobble. */
	private static final int SULFUR_HALF = 33;

	public static final String[] BANDS = {"red_palette", "blue_palette", "green_palette", "purple_palette", "mono_palette"};
	public static final int BAND_TOP = -1120;
	public static final int BAND_BOTTOM = -1920;
	/** Half a band's thickness, with its edge wobble, and the rock kept between it and a zone or another band. */
	private static final int BAND_HALF = 15;
	private static final int BAND_GAP = 12;
	private static final int BAND_SPACING = 60;

	/** How far each zone reaches above and below its depth, for keeping the bands clear: {up, down}. */
	private static final Map<String, int[]> EXTENT = Map.of(
		"mirror", new int[]{40, 40},
		"low_gravity", new int[]{72, 28},
		"scale_fields", new int[]{52, 22},
		"shard", new int[]{68, 28},
		"stopped_time", new int[]{30, 16},
		"lattice", new int[]{62, 92});

	private static volatile long seed;
	private static final Map<Long, Map<String, Integer>> CACHE = new ConcurrentHashMap<>();

	private HoleLayout() {
	}

	static long seed() {
		return seed;
	}

	static void setSeed(long worldSeed) {
		if (seed != worldSeed) {
			seed = worldSeed;
			CACHE.clear();
		}
	}

	/** Whether the layout places this key. */
	public static boolean has(String key) {
		return group(key) != null || isBand(key) || key.equals(SULFUR) || key.equals(SULFUR_TWO);
	}

	/** Whether this hole has the thing (a second sulfur cave isn't at every hole). */
	public static boolean places(ChunkPos hole, String key) {
		return CACHE.computeIfAbsent(key(hole), packed -> plan(hole)).containsKey(key);
	}

	/** The depth of {@code key} at this hole, or {@code fallback} if the layout doesn't place it. */
	public static int depth(ChunkPos hole, String key, int fallback) {
		Integer depth = CACHE.computeIfAbsent(key(hole), packed -> plan(hole)).get(key);
		return depth != null ? depth : fallback;
	}

	/** The highest depth the key can have at any hole. */
	public static int highest(String key) {
		if (key.equals(SULFUR)) {
			return SULFUR_Y + SULFUR_JITTER;
		}
		if (isBand(key) || key.equals(SULFUR_TWO)) {
			return BAND_TOP;
		}
		Group group = group(key);
		return group.slots[0] + group.jitter;
	}

	/** The lowest depth the key can have at any hole. */
	public static int lowest(String key) {
		if (key.equals(SULFUR)) {
			return SULFUR_Y - SULFUR_JITTER;
		}
		if (isBand(key) || key.equals(SULFUR_TWO)) {
			return BAND_BOTTOM;
		}
		Group group = group(key);
		return group.slots[group.slots.length - 1] - group.jitter;
	}

	private static long key(ChunkPos hole) {
		return ((long) hole.x() << 32) ^ (hole.z() & 0xFFFFFFFFL);
	}

	private static boolean isBand(String key) {
		for (String band : BANDS) {
			if (band.equals(key)) {
				return true;
			}
		}
		return false;
	}

	private static Group group(String key) {
		for (Group group : GROUPS) {
			for (String k : group.keys) {
				if (k.equals(key)) {
					return group;
				}
			}
		}
		return null;
	}

	private static Map<String, Integer> plan(ChunkPos hole) {
		Map<String, Integer> plan = new java.util.HashMap<>();
		java.util.Random random = new java.util.Random(Hashing.hash(seed ^ 0x1A10_07L, hole.x(), 0, hole.z()));
		for (Group group : GROUPS) {
			List<Integer> slots = new ArrayList<>();
			for (int slot : group.slots) {
				slots.add(slot);
			}
			java.util.Collections.shuffle(slots, random);
			for (int i = 0; i < group.keys.length; i++) {
				plan.put(group.keys[i], slots.get(i) + random.nextInt(2 * group.jitter + 1) - group.jitter);
			}
		}
		// The bands: spread evenly from the top of their range, each moved to the nearest depth clear of the zones
		// and the bands above it, in a shuffled colour order.
		List<int[]> blocked = new ArrayList<>();
		for (Map.Entry<String, int[]> entry : EXTENT.entrySet()) {
			int depth = plan.get(entry.getKey());
			blocked.add(new int[]{depth - entry.getValue()[1] - BAND_HALF - BAND_GAP, depth + entry.getValue()[0] + BAND_HALF + BAND_GAP});
		}
		plan.put(SULFUR, SULFUR_Y + random.nextInt(2 * SULFUR_JITTER + 1) - SULFUR_JITTER);
		List<int[]> clear = List.copyOf(blocked);
		if (random.nextDouble() < SECOND_SULFUR) {
			// Wherever between the zones there's room for it: from a random depth on, round again from the top.
			int range = BAND_TOP - BAND_BOTTOM - 2 * SULFUR_HALF;
			int from = random.nextInt(range + 1);
			for (int i = 0; i <= range; i++) {
				int y = BAND_TOP - SULFUR_HALF - (from + i) % (range + 1);
				if (!isBlocked(clear, y + SULFUR_HALF - BAND_HALF) && !isBlocked(clear, y - SULFUR_HALF + BAND_HALF) && !isBlocked(clear, y)) {
					plan.put(SULFUR_TWO, y);
					blocked.add(new int[]{y - SULFUR_HALF - BAND_HALF - BAND_GAP, y + SULFUR_HALF + BAND_HALF + BAND_GAP});
					break;
				}
			}
		}
		if (!bands(plan, blocked, random)) {
			// No room for all five with it there.
			plan.remove(SULFUR_TWO);
			bands(plan, new ArrayList<>(clear), random);
		}
		return plan;
	}

	/** Places the bands, keeping out of {@code blocked}. False if one didn't fit. */
	private static boolean bands(Map<String, Integer> plan, List<int[]> blocked, java.util.Random random) {
		boolean all = true;
		List<String> colours = new ArrayList<>(List.of(BANDS));
		java.util.Collections.shuffle(colours, random);
		int step = (BAND_TOP - BAND_BOTTOM - 2 * BAND_HALF) / (colours.size() - 1);
		for (int i = 0; i < colours.size(); i++) {
			int target = BAND_TOP - BAND_HALF - i * step + random.nextInt(21) - 10;
			Integer best = null;
			for (int d = 0; d <= BAND_TOP - BAND_BOTTOM && best == null; d++) {
				for (int candidate : new int[]{target - d, target + d}) {
					if (candidate > BAND_TOP - BAND_HALF || candidate < BAND_BOTTOM + BAND_HALF || isBlocked(blocked, candidate)) {
						continue;
					}
					best = candidate;
					break;
				}
			}
			if (best == null) {
				all = false;
				plan.remove(colours.get(i));
				continue;
			}
			plan.put(colours.get(i), best);
			blocked.add(new int[]{best - BAND_SPACING, best + BAND_SPACING});
		}
		return all;
	}

	private static boolean isBlocked(List<int[]> blocked, int y) {
		for (int[] range : blocked) {
			if (y >= range[0] && y <= range[1]) {
				return true;
			}
		}
		return false;
	}

	/** The whole plan for a hole, sorted top to bottom, for /deepworld hole info. */
	public static List<Map.Entry<String, Integer>> describe(ChunkPos hole) {
		List<Map.Entry<String, Integer>> entries = new ArrayList<>(CACHE.computeIfAbsent(key(hole), packed -> plan(hole)).entrySet());
		entries.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
		return entries;
	}
}
