package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A hole's caverns on ground that was already generated when it was dug (a second hole near another). They're features,
 * which only run while a chunk generates, so there they'd be solid rock. When a hole is registered, the chunks that exist
 * already and lack their part of a cavern get it now: the same feature (all are functions of position) run on the finished
 * shadow chunk, its biome, and a new copy wherever the overworld had one. A cavern that would cut into another hole or
 * anything of its own is left out whole. The mirror cave and the showcase are part of the terrain itself, so not done here.
 */
public final class LateZones {
	/** Saved per hole: still to do, and done (its chunk as a block position). */
	private static final String TODO = "late_zones_todo";
	private static final String DONE = "late_zones_done";
	/** Chunks under generation as the hole was registered may finish without its caverns: a second look after this long. */
	private static final long SECOND_LOOK_NANOS = 60_000_000_000L;
	/** Known shape, no drops, no onPlace: as worldgen writes (sand hangs, water waits). */
	private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_ON_PLACE;
	/** Fluids just behind the walls are turned to rock out to this distance. */
	private static final double SEALED = 1.08;
	/** More of a chunk's share than this open above the middle: it's there, whatever was known about the chunk. */
	private static final double ALL_OPEN = 0.97;

	private interface Shape {
		double distance(int x, int y, int z);
	}

	/**
	 * One of a hole's caverns: its box, its shape and what builds it. {@code open} is how much of its upper half is open at
	 * least (islands, shards and beams take up some), and {@code dry} the zone if the rock round it is kept free of springs.
	 */
	private record Space(String name, Feature feature, BoundingBox box, int middle, Shape shape, double open, CavernZones.Zone dry) {
	}

	private static final class Progress {
		private final Set<Long> looked = new HashSet<>();
		/** Chunks finished when the hole was registered (not known after a restart). */
		private final LongOpenHashSet before = new LongOpenHashSet();
		private final Set<String> left = new HashSet<>();
		private int running;
		private long nextLook;
		private boolean first = true;
		private boolean waiting;
		private int looks;
	}

	private static final Map<Long, Progress> PROGRESS = new HashMap<>();

	private LateZones() {
	}

	public static void reset() {
		PROGRESS.clear();
	}

	/** A new hole: its caverns are looked at from the next tick on. */
	public static void onHole(DeepWorldState state, long hole) {
		state.addAnchorPlacement(TODO, key(hole));
		Progress progress = new Progress();
		for (Space space : spaces(ChunkPos.unpack(hole))) {
			for (ChunkPos chunk : chunks(space)) {
				if (state.isPregenerated(chunk.pack())) {
					progress.before.add(chunk.pack());
				}
			}
		}
		PROGRESS.put(hole, progress);
	}

	private static long key(long hole) {
		return ChunkPos.unpack(hole).getWorldPosition().asLong();
	}

	/** True until every cavern of the hole has been looked at once: its passages wait for that. */
	public static boolean pending(DeepWorldState state, ChunkPos hole) {
		long key = key(hole.pack());
		if (!state.anchorPlacements(TODO).contains(key) || state.anchorPlacements(DONE).contains(key)) {
			return false;
		}
		Progress progress = PROGRESS.get(hole.pack());
		return progress == null || progress.first;
	}

	public static void tick(ServerLevel overworld) {
		if (overworld.dimension() != Level.OVERWORLD || overworld.getGameTime() % 20L != 0L) {
			return;
		}
		ServerLevel shadow = overworld.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(overworld);
		List<Long> done = state.anchorPlacements(DONE);
		for (long packed : List.copyOf(state.anchorPlacements(TODO))) {
			if (done.contains(packed)) {
				continue;
			}
			ChunkPos hole = ChunkPos.containing(BlockPos.of(packed));
			Progress progress = PROGRESS.computeIfAbsent(hole.pack(), k -> new Progress());
			if (progress.running > 0 || System.nanoTime() < progress.nextLook) {
				continue;
			}
			if (progress.nextLook != 0L) {
				progress.first = false;
			}
			if (progress.looks >= 2) {
				state.addAnchorPlacement(DONE, packed);
				PROGRESS.remove(hole.pack());
				continue;
			}
			progress.waiting = false;
			look(overworld, shadow, state, hole, progress);
			progress.nextLook = System.nanoTime() + (progress.waiting ? 5_000_000_000L : SECOND_LOOK_NANOS);
			if (!progress.waiting) {
				progress.looks++;
			}
		}
	}

	private static void look(ServerLevel overworld, ServerLevel shadow, DeepWorldState state, ChunkPos hole, Progress progress) {
		for (Space space : spaces(hole)) {
			if (progress.left.contains(space.name)) {
				continue;
			}
			List<ChunkPos> chunks = new ArrayList<>();
			for (ChunkPos chunk : chunks(space)) {
				if (there(state, chunk) && !progress.looked.contains(look(space, chunk))) {
					chunks.add(chunk);
				}
			}
			if (chunks.isEmpty()) {
				continue;
			}
			String inTheWay = space.name.equals(CavernZones.SKELETONS.name) && progress.left.contains(CavernZones.SCALE_FIELDS.name)
				? "nothing (its scale field isn't there)" : inTheWay(state, hole, space);
			if (inTheWay != null) {
				progress.left.add(space.name);
				DeepWorld.LOGGER.info("Deep World: hole {}'s {} would cut into {}, left out where the ground was already there", hole, space.name, inTheWay);
				continue;
			}
			if (playerIn(overworld, space)) {
				// Not round their ears.
				progress.waiting = true;
				continue;
			}
			chunks.forEach(chunk -> progress.looked.add(look(space, chunk)));
			progress.running++;
			int[] built = {0};
			ShadowBuild.startLooking("hole " + hole + "'s " + space.name + " where it's missing", chunks, space.box.minY() - 4, space.box.maxY() + (space.dry != null ? ZoneCleanupFeature.springsAbove(space.dry) : 4), chunk -> {
				// Finished before the hole was there: it can't have its part, however open another cave makes it look.
				boolean before = progress.before.contains(chunk.pack());
				boolean changed = false;
				if (touches(space, chunk, SEALED) && openShare(shadow, space, chunk) < (before ? ALL_OPEN : space.open)) {
					build(shadow, space, chunk);
					built[0]++;
					changed = true;
				}
				if (space.dry != null) {
					ZoneCleanupFeature.dry(quiet(shadow), space.dry, chunk.getMinBlockX(), chunk.getMinBlockZ(), chunk.getMaxBlockX(), chunk.getMaxBlockZ());
					changed = true;
				}
				return changed;
			}, () -> {
				progress.running--;
				DeepWorld.LOGGER.info("Deep World: hole {}'s {}: {} of the {} chunks already there lacked it", hole, space.name, built[0], chunks.size());
			});
		}
		if (progress.running == 0) {
			progress.first = false;
		}
	}

	/**
	 * Whether the chunk may have been through its features already: finished, or right by a finished one (finishing a
	 * chunk runs its neighbours that far).
	 */
	private static boolean there(DeepWorldState state, ChunkPos chunk) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (state.isPregenerated(ChunkPos.pack(chunk.x() + dx, chunk.z() + dz))) {
					return true;
				}
			}
		}
		return false;
	}

	private static long look(Space space, ChunkPos chunk) {
		return Hashing.hash(space.name.hashCode(), chunk.x(), 0, chunk.z());
	}

	/** The caverns of a hole that a feature builds. The scale field comes before the skeleton cavern that opens into it. */
	private static List<Space> spaces(ChunkPos hole) {
		List<Space> spaces = new ArrayList<>();
		add(spaces, CavernZones.SCALE_FIELDS, new ScaleFieldsFeature(), hole);
		add(spaces, CavernZones.SKELETONS, new SkeletonCavernFeature(), hole);
		add(spaces, CavernZones.LOW_GRAVITY, new LowGravityFeature(), hole);
		add(spaces, CavernZones.STOPPED_TIME, new StoppedTimeFeature(), hole);
		ShardZones.Zone shards = ShardZones.forHole(hole);
		spaces.add(new Space("shard field", new ShardFieldFeature(), new BoundingBox(shards.cx() - shards.rx() - 8, shards.minY(), shards.cz() - shards.rz() - 8,
			shards.cx() + shards.rx() + 8, shards.maxY(), shards.cz() + shards.rz() + 8), shards.cy(), shards::distance, 0.5, null));
		LatticeZones.Zone lattice = LatticeZones.forHole(hole);
		spaces.add(new Space("lattice", new LatticeFeature(), new BoundingBox(lattice.cx() - lattice.rx() - 12, lattice.minY(), lattice.cz() - lattice.rz() - 12,
			lattice.cx() + lattice.rx() + 12, lattice.maxY(), lattice.cz() + lattice.rz() + 12), lattice.cy(), lattice::distance, 0.5, null));
		return spaces;
	}

	private static void add(List<Space> spaces, CavernZones kind, Feature feature, ChunkPos hole) {
		CavernZones.Zone zone = kind.forHole(hole);
		if (zone != null) {
			spaces.add(new Space(kind.name, feature, new BoundingBox(zone.cx() - zone.rx() - 8, zone.minY(), zone.cz() - zone.rz() - 8,
				zone.cx() + zone.rx() + 8, zone.maxY(), zone.cz() + zone.rz() + 8), zone.cy(), zone::distance,
				kind == CavernZones.LOW_GRAVITY ? 0.5 : 0.9, kind == CavernZones.SCALE_FIELDS || kind == CavernZones.SKELETONS ? zone : null));
		}
	}

	private static List<ChunkPos> chunks(Space space) {
		List<ChunkPos> chunks = new ArrayList<>();
		int middleX = (space.box.minX() + space.box.maxX()) >> 5;
		int middleZ = (space.box.minZ() + space.box.maxZ()) >> 5;
		int past = space.dry != null ? (int) (Math.max(space.dry.rx(), space.dry.rz()) * (ZoneCleanupFeature.SPRINGS - 1.0)) + 16 : 0;
		for (int cx = (space.box.minX() - past) >> 4; cx <= (space.box.maxX() + past) >> 4; cx++) {
			for (int cz = (space.box.minZ() - past) >> 4; cz <= (space.box.maxZ() + past) >> 4; cz++) {
				ChunkPos chunk = new ChunkPos(cx, cz);
				if (touches(space, chunk, space.dry != null ? ZoneCleanupFeature.SPRINGS : SEALED)) {
					chunks.add(chunk);
				}
			}
		}
		chunks.sort(Comparator.comparingInt(chunk -> Math.abs(chunk.x() - middleX) + Math.abs(chunk.z() - middleZ)));
		return chunks;
	}

	private static boolean touches(Space space, ChunkPos chunk, double out) {
		for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x += 3) {
			for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z += 3) {
				if (space.shape.distance(x, space.middle, z) < out) {
					return true;
				}
			}
		}
		return false;
	}

	/** How much of the chunk's part of a cavern, from its middle up, is open. With hardly any part in it: all. */
	private static double openShare(ServerLevel shadow, Space space, ChunkPos chunk) {
		double share = openShare(shadow, space, chunk, 3);
		return share >= 0.0 ? share : Math.abs(openShare(shadow, space, chunk, 1));
	}

	/** Looking at every {@code step}th block each way; -1 if too few are in it to say. */
	private static double openShare(ServerLevel shadow, Space space, ChunkPos chunk, int step) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int open = 0;
		int all = 0;
		for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x += step) {
			for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z += step) {
				for (int y = space.middle; y <= space.box.maxY(); y += step) {
					if (space.shape.distance(x, y, z) < 0.95) {
						all++;
						if (!shadow.getBlockState(pos.set(x, y, z)).isSolid()) {
							open++;
						}
					}
				}
			}
		}
		return all < 8 ? -1.0 : open / (double) all;
	}

	private static void build(ServerLevel shadow, Space space, ChunkPos chunk) {
		WorldGenLevel level = quiet(shadow);
		space.feature.place(level, shadow.getChunkSource().getGenerator(), RandomSource.create(Hashing.hash(space.middle, chunk.x(), 1, chunk.z())),
			new BlockPos(chunk.getMinBlockX(), shadow.getMinY(), chunk.getMinBlockZ()));
		// Everything round it is finished already, so its water and lava would run in.
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
			for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
				for (int y = Math.max(space.box.minY() - 3, shadow.getMinY() + 1); y <= space.box.maxY() + 3; y++) {
					if (shadow.getFluidState(pos.set(x, y, z)).isEmpty()) {
						continue;
					}
					double distance = space.shape.distance(x, y, z);
					if (distance >= 1.0 && distance < SEALED) {
						shadow.setBlock(pos, Blocks.DEEPSLATE.defaultBlockState(), QUIET);
					}
				}
			}
		}
		biomes(shadow, space, chunk);
	}

	/** The cavern's biome (its fog and sounds), only inside it. */
	private static void biomes(ServerLevel shadow, Space space, ChunkPos at) {
		LevelChunk chunk = shadow.getChunk(at.x(), at.z());
		var source = shadow.getChunkSource().getGenerator().getBiomeSource().createUncachedResolver(shadow.getChunkSource().randomState());
		for (int sectionY = Math.max(space.box.minY() >> 4, chunk.getMinSectionY()); sectionY <= space.box.maxY() >> 4; sectionY++) {
			LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(sectionY));
			var old = section.getBiomes();
			Map<Long, Holder<Biome>> found = new HashMap<>();
			section.fillBiome((x, y, z) -> space.shape.distance(x, y, z) < 1.1
				? found.computeIfAbsent(BlockPos.asLong(x >> 2, y >> 2, z >> 2), key -> source.getNoiseBiome(x >> 2, y >> 2, z >> 2))
				: old.get(x & 15, y & 15, z & 15), at.getMinBlockX(), sectionY << 4, at.getMinBlockZ());
		}
		chunk.markUnsaved();
	}

	/**
	 * The shadow as features see a level while generating: writes have no side effects, and chunks that aren't loaded
	 * are air to read and closed to write (trees reach a block or two over the edge).
	 */
	private static WorldGenLevel quiet(ServerLevel shadow) {
		return (WorldGenLevel) Proxy.newProxyInstance(LateZones.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> {
			if (args != null && args.length > 0 && args[0] instanceof BlockPos pos) {
				String name = method.getName();
				boolean write = name.equals("setBlock");
				if ((write || name.equals("getBlockState") || name.equals("getFluidState"))
					&& shadow.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
					return write ? (Object) false : name.equals("getBlockState") ? Blocks.AIR.defaultBlockState() : Blocks.AIR.defaultBlockState().getFluidState();
				}
				if (write) {
					if (shadow.getBlockState(pos).hasBlockEntity()) {
						// Made first if it's still only saved data, which would be left behind.
						shadow.getBlockEntity(pos);
						shadow.removeBlockEntity(pos);
					}
					return shadow.setBlock(pos, (BlockState) args[1], QUIET);
				}
			}
			try {
				return method.invoke(shadow, args);
			} catch (InvocationTargetException e) {
				throw e.getCause();
			}
		});
	}

	/** What of another hole's a cavern would cut into, or null. */
	private static String inTheWay(DeepWorldState state, ChunkPos hole, Space space) {
		BoundingBox box = space.box;
		for (ChunkPos other : HoleRegistry.nearWithin(box.minX(), box.minZ(), box.maxX(), box.maxZ(), HoleRegistry.GUARD)) {
			if (!other.equals(hole) && touches(space, new BoundingBox(other.getMinBlockX() - HoleRegistry.GUARD, box.minY(), other.getMinBlockZ() - HoleRegistry.GUARD,
				other.getMaxBlockX() + HoleRegistry.GUARD, box.maxY(), other.getMaxBlockZ() + HoleRegistry.GUARD))) {
				return "hole " + other;
			}
		}
		for (ChunkPos other : HoleRegistry.all()) {
			if (other.equals(hole)) {
				// Those after it keep off its caverns, not the other way round.
				break;
			}
			for (Space theirs : spaces(other)) {
				if (theirs.box.intersects(box) && overlap(space, theirs.shape)) {
					return "hole " + other + "'s " + theirs.name;
				}
			}
			Showcase showcase = Showcase.of(other);
			for (int x = box.minX(); x <= box.maxX(); x += 12) {
				for (int z = box.minZ(); z <= box.maxZ(); z += 12) {
					int[] open = showcase.openSpan(x, z);
					if (open != null && box.minY() <= open[0] && box.maxY() >= open[1] && space.shape.distance(x, Math.clamp(open[0], box.minY(), box.maxY()), z) < 1.2) {
						return "hole " + other + "'s showcase";
					}
				}
			}
		}
		for (BoundingBox built : ProtectedAreas.placed(state)) {
			if (touches(space, built)) {
				return "something already built round " + built.getCenter().toShortString();
			}
		}
		CavernField field = CavernField.current();
		if (field != null) {
			for (CavernField.Cavern cavern : field.cavernsIn(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ(), false)) {
				if (CaveVillageStructure.hasVillage(cavern) && touches(space, new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(),
					cavern.maxX(), cavern.maxY(), cavern.maxZ()))) {
					return "a cave village at " + cavern.cx() + ", " + cavern.cy() + ", " + cavern.cz();
				}
			}
		}
		return null;
	}

	/** Whether the cavern reaches a box: at the box's point nearest its middle. */
	private static boolean touches(Space space, BoundingBox box) {
		if (!box.intersects(space.box)) {
			return false;
		}
		BlockPos middle = space.box.getCenter();
		return space.shape.distance(Math.clamp(middle.getX(), box.minX(), box.maxX()), Math.clamp(space.middle, box.minY(), box.maxY()),
			Math.clamp(middle.getZ(), box.minZ(), box.maxZ())) < 1.1;
	}

	private static boolean overlap(Space space, Shape other) {
		BoundingBox box = space.box;
		for (int x = box.minX(); x <= box.maxX(); x += 8) {
			for (int z = box.minZ(); z <= box.maxZ(); z += 8) {
				for (int y = box.minY(); y <= box.maxY(); y += 8) {
					if (space.shape.distance(x, y, z) < 1.1 && other.distance(x, y, z) < 1.1) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean playerIn(ServerLevel overworld, Space space) {
		for (ServerPlayer player : overworld.players()) {
			if (!player.isSpectator() && space.shape.distance(player.getBlockX(), player.getBlockY(), player.getBlockZ()) < 1.3) {
				return true;
			}
		}
		return false;
	}

	/** {@code /deepworld check zones}: how much of each of a hole's caverns is really open in the shadow, into the log. */
	public static void check(ServerLevel overworld, ChunkPos hole) {
		ServerLevel shadow = overworld.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		for (Space space : spaces(hole)) {
			List<ChunkPos> chunks = chunks(space).stream().filter(chunk -> touches(space, chunk, SEALED)).toList();
			int[] there = {0, 0};
			ShadowBuild.startLooking("(checking " + space.name + ")", chunks, 0, 0, chunk -> {
				there[0]++;
				if (openShare(shadow, space, chunk) >= space.open) {
					there[1]++;
				}
				return false;
			}, () -> DeepWorld.LOGGER.info("Deep World: zone check, hole {}: {} at {}: open in {} of {} chunks", hole, space.name,
				space.box.getCenter().toShortString(), there[1], there[0]));
		}
	}
}
