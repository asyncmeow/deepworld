package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import dev.deepworld.world.RevealManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /deepworld goto <target>}: makes sure a structure, landmark or biome exists near the
 * nearest hole (registering the chunk you're in as a hole if there's none within 16 chunks,
 * and revealing the world if it isn't yet), waits for whatever has to generate or build, then
 * teleports you there, with a few seconds of protection while the overworld copy fills in.
 */
public final class DebugGoto {
	public static final List<String> TARGETS = List.of(
		"last_village", "hole_village", "hole_dungeon", "lift_shaft", "deep_mineshaft", "updraft_cave", "root_cave", "snow_cave", "candle_warren", "overgrowth_cave", "mirror_caves", "shard_fields", "lattice", "low_gravity", "scale_fields", "skeleton_cavern", "stopped_time", "other_hole_a", "other_hole_b", "showcase", "showcase_tunnel", "red_palette", "blue_palette", "green_palette", "purple_palette", "mono_palette",
		"mineshaft", "hole_bottom", "sculk_city", "cave_village");

	/** Deep biomes, for suggestions (any biome path works). */
	public static final List<String> BIOMES = List.of(
		"scorched_band", "deep_caves", "quiet_strata", "fossil_beds", "rust_caves", "nether_seep", "glass_strata",
		"lush_caves", "dripstone_caves", "deep_dark", "root_seam", "candle_warrens", "snowfall_caves", "mirror_caves", "shard_fields", "lattice", "low_gravity_caverns", "stopped_time", "scale_fields", "skeleton_cavern", "overgrowth", "red_palette", "blue_palette", "green_palette", "purple_palette", "mono_palette");

	private static final long TIMEOUT_TICKS = 20L * 600L;

	private record Task(UUID player, ServerPlayer entity, String target, ChunkPos hole, long started, BlockPos fixedTarget,
		net.minecraft.commands.CommandSourceStack source) {
		void tell(String message) {
			dev.deepworld.DeepWorld.LOGGER.info("Deep World goto: {}", message);
			if (this.source.getPlayer() != null) {
				this.source.sendSystemMessage(DebugChat.auto(message));
			}
		}
	}

	private static final Map<UUID, Task> TASKS = new HashMap<>();
	private static final Map<UUID, Long> LAST_PROGRESS = new HashMap<>();

	private DebugGoto() {
	}

	/** Starts a goto for the player. Biome targets are "biome:<name>". Returns a message. */
	public static String start(ServerPlayer player, String target, net.minecraft.commands.CommandSourceStack source) {
		ServerLevel level = (ServerLevel) player.level();
		if (level.dimension() != Level.OVERWORLD) {
			return "Only works in the overworld";
		}
		boolean isBiome = target.startsWith("biome:");
		if (!isBiome && !TARGETS.contains(target)) {
			return "Unknown target " + target;
		}
		DeepWorldState state = DeepWorldState.get(level);
		StringBuilder notes = new StringBuilder();
		ChunkPos hole = nearestHole(state, player.chunkPosition());
		if (hole == null) {
			hole = player.chunkPosition();
			state.addHole(hole.pack());
			PregenManager.anchor(state, hole);
			notes.append("Registered chunk ").append(hole.x()).append(", ").append(hole.z()).append(" as a hole. ");
		}
		if (!state.isRevealed()) {
			RevealManager.forceReveal(level, player.blockPosition());
			notes.append("Revealed the world. ");
		}
		BlockPos fixed = null;
		if (isBiome) {
			fixed = findBiome(level, target.substring("biome:".length()), player.blockPosition());
			if (fixed == null) {
				return notes + "No " + target.substring("biome:".length()) + " biome within 2,000 blocks";
			}
		} else if (target.equals("sculk_city") || target.equals("cave_village")) {
			List<BlockPos> found = target.equals("sculk_city")
				? CaveVillageStructure.cities(player.blockPosition(), 2000)
				: CaveVillageStructure.near(player.blockPosition(), 1000);
			if (found.isEmpty()) {
				return notes + "No " + target + " found nearby (the cavern field may not be set up yet: try again in a few seconds)";
			}
			fixed = found.getFirst();
		} else if (target.equals("deep_mineshaft")) {
			ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
			fixed = shadow == null ? null : DeepMineshaftStructure.nearest(shadow, player.blockPosition());
			if (fixed == null) {
				return notes + "No deep mineshaft found nearby";
			}
		}
		if (fixed != null) {
			PregenManager.anchor(state, ChunkPos.containing(fixed));
		}
		TASKS.put(player.getUUID(), new Task(player.getUUID(), player, target, hole, level.getGameTime(), fixed, source));
		return notes + "Going to " + target + (fixed != null ? " at " + fixed.toShortString() : " for hole " + hole.x() + ", " + hole.z())
			+ " once it's ready...";
	}

	public static void tick(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD || TASKS.isEmpty() || level.getGameTime() % 10L != 0L) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		for (Task task : new ArrayList<>(TASKS.values())) {
			ServerPlayer player = task.entity();
			if (player == null || player.isRemoved()) {
				TASKS.remove(task.player());
				continue;
			}
			if (level.getGameTime() - task.started() > TIMEOUT_TICKS) {
				TASKS.remove(task.player());
				task.tell("Gave up going to " + task.target() + " (took more than 10 minutes)");
				continue;
			}
			String waiting;
			BlockPos target;
			try {
				Resolution resolution = resolve(level, state, task);
				target = resolution.target();
				waiting = resolution.waiting();
			} catch (RuntimeException e) {
				TASKS.remove(task.player());
				task.tell("Going to " + task.target() + " failed: " + e);
				continue;
			}
			if (target == null) {
				long last = LAST_PROGRESS.getOrDefault(task.player(), 0L);
				if (level.getGameTime() - last >= 100L) {
					LAST_PROGRESS.put(task.player(), level.getGameTime());
					task.tell("Waiting: " + waiting + " (shadow chunks left to generate: " + PregenManager.queued() + ")");
				}
				continue;
			}
			TASKS.remove(task.player());
			teleport(level, player, target);
			task.tell("Teleported to " + task.target() + " at " + target.toShortString());
		}
	}

	private record Resolution(BlockPos target, String waiting) {
		static Resolution waitFor(String what) {
			return new Resolution(null, what);
		}
	}

	private static Resolution resolve(ServerLevel level, DeepWorldState state, Task task) {
		ChunkPos hole = task.hole();
		switch (task.target()) {
			case "last_village" -> {
				if (!state.isLastVillagePlaced()) {
					if (!AnchorSystem.forcePlace(level, LastVillage.ID, hole)) {
						return Resolution.waitFor("the Last Village's area to generate");
					}
				}
				if (ShadowBuild.busy()) {
					return Resolution.waitFor("the Last Village to finish building");
				}
				return new Resolution(BlockPos.of(state.lastVillagePos()).above(2), null);
			}
			case "hole_village" -> {
				BlockPos placed = nearestPlacement(state, HoleVillageAnchor.ID, hole, 8);
				if (placed == null) {
					AnchorSystem.forcePlace(level, HoleVillageAnchor.ID, hole);
					placed = nearestPlacement(state, HoleVillageAnchor.ID, hole, 8);
					if (placed == null) {
						return Resolution.waitFor("the cave village's area to generate");
					}
				}
				return new Resolution(placed, null);
			}
			case "hole_dungeon" -> {
				BlockPos dungeon = nearestPlacement(state, HoleDungeon.ID, hole, 2);
				if (dungeon == null) {
					if (!NetheriteTemplate.missing(state)) {
						throw new IllegalStateException("the world's template is already somewhere else");
					}
					AnchorSystem.forcePlace(level, HoleDungeon.ID, hole);
					dungeon = nearestPlacement(state, HoleDungeon.ID, hole, 2);
					if (dungeon == null) {
						return Resolution.waitFor("the hole's area to generate");
					}
				}
				// Beside the spawner, not in it.
				return new Resolution(dungeon.east(), null);
			}
			case "lift_shaft" -> {
				BlockPos lift = LiftShaft.near(state, hole);
				if (lift == null) {
					AnchorSystem.forcePlace(level, LiftShaft.ID, hole);
					lift = LiftShaft.near(state, hole);
					if (lift == null) {
						return Resolution.waitFor("the lift shaft's area to generate");
					}
				}
				if (ShadowBuild.busy()) {
					return Resolution.waitFor("the lift shaft to finish building");
				}
				// In the draft at the top, beside the chain.
				return new Resolution(lift.east(), null);
			}
			case "updraft_cave" -> {
				BlockPos mouth = UpdraftCave.near(state, hole);
				if (mouth == null) {
					AnchorSystem.forcePlace(level, UpdraftCave.ID, hole);
					mouth = UpdraftCave.near(state, hole);
					if (mouth == null) {
						return Resolution.waitFor("the updraft cave's area to generate");
					}
				}
				return new Resolution(mouth, null);
			}
			case "mirror_caves" -> {
				BlockPos end = MirrorPassage.near(state, hole);
				if (end == null) {
					AnchorSystem.forcePlace(level, MirrorPassage.ID, hole);
					end = MirrorPassage.near(state, hole);
					if (end == null) {
						return Resolution.waitFor("the mirror caves' area to generate");
					}
				}
				return new Resolution(end, null);
			}
			case "low_gravity", "stopped_time", "scale_fields" -> {
				CavernPassage passage = switch (task.target()) {
					case "low_gravity" -> CavernPassage.LOW_GRAVITY;
					case "scale_fields" -> CavernPassage.SCALE_FIELDS;
					default -> CavernPassage.STOPPED_TIME;
				};
				BlockPos end = passage.near(state, hole);
				if (end == null) {
					AnchorSystem.forcePlace(level, passage.id(), hole);
					end = passage.near(state, hole);
					if (end == null) {
						return Resolution.waitFor("the " + task.target().replace('_', ' ') + " cavern's area to generate");
					}
				}
				return new Resolution(end, null);
			}
			case "skeleton_cavern" -> {
				CavernZones.Zone cavern = CavernZones.SKELETONS.forHole(hole);
				// By the opening, in from the scale field.
				CavernZones.Zone field = CavernZones.SCALE_FIELDS.forHole(hole);
				double out = 0.62 * cavern.rx() / Math.hypot(field.cx() - cavern.cx(), field.cz() - cavern.cz());
				BlockPos at = new BlockPos(cavern.cx() + (int) ((field.cx() - cavern.cx()) * out), 0, cavern.cz() + (int) ((field.cz() - cavern.cz()) * out));
				at = at.atY(SkeletonCavernFeature.floorY(cavern, field, at.getX(), at.getZ()) + 1);
				return generated(state, at, "the skeleton cavern's area to generate");
			}
			case "lattice" -> {
				BlockPos end = LatticePassage.near(state, hole);
				if (end == null) {
					AnchorSystem.forcePlace(level, LatticePassage.ID, hole);
					end = LatticePassage.near(state, hole);
					if (end == null) {
						return Resolution.waitFor("the lattice's area to generate");
					}
				}
				return new Resolution(end, null);
			}
			case "shard_fields" -> {
				BlockPos end = ShardPassage.near(state, hole);
				if (end == null) {
					AnchorSystem.forcePlace(level, ShardPassage.ID, hole);
					end = ShardPassage.near(state, hole);
					if (end == null) {
						return Resolution.waitFor("the shard field's area to generate");
					}
				}
				return new Resolution(end, null);
			}
			case "red_palette", "blue_palette", "green_palette", "purple_palette", "mono_palette" -> {
				int index = List.of("red_palette", "blue_palette", "green_palette", "purple_palette", "mono_palette").indexOf(task.target());
				Showcase showcase = Showcase.of(hole);
				int[] centre = showcase.districtCentre(index);
				return generated(state, new BlockPos(centre[0], showcase.floorAt(centre[0], centre[1]), centre[1]), "the showcase's area to generate");
			}
			case "root_cave", "snow_cave", "candle_warren", "overgrowth_cave" -> {
				BlockPos middle = PocketCave.near(state, task.target(), hole);
				if (middle == null) {
					AnchorSystem.forcePlace(level, task.target(), hole);
					middle = PocketCave.near(state, task.target(), hole);
					if (middle == null) {
						return Resolution.waitFor("the " + task.target().replace('_', ' ') + "'s area to generate");
					}
				}
				return new Resolution(middle, null);
			}
			case "other_hole_a", "other_hole_b" -> {
				List<OtherHole.Layout> layouts = OtherHole.layouts(hole, level.getSeed());
				OtherHole.Layout layout = layouts.get(task.target().endsWith("a") ? 0 : 1);
				if (!state.anchorPlacements("other_hole").contains(layouts.getFirst().beacon().asLong())) {
					if (!AnchorSystem.forcePlace(level, "other_hole", hole)) {
						return Resolution.waitFor("the Other Holes' area to generate");
					}
				}
				return new Resolution(layout.beacon().above(2), null);
			}
			case "showcase", "showcase_tunnel" -> {
				Showcase showcase = Showcase.of(hole);
				List<BlockPos> tunnel = showcase.tunnelCentre();
				BlockPos at = task.target().equals("showcase") ? tunnel.getLast() : tunnel.getFirst();
				return generated(state, at, "the showcase's area to generate");
			}
			case "mineshaft" -> {
				BlockPos room = nearestPlacement(state, HoleInfo.MINESHAFT_ID, hole, 4);
				if (room == null) {
					int surface = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
						hole.getMiddleBlockX(), hole.getMiddleBlockZ());
					FirstHoleMineshaft.place(level, hole, surface - 6);
					room = nearestPlacement(state, HoleInfo.MINESHAFT_ID, hole, 4);
					if (room == null) {
						throw new IllegalStateException("no room for a mineshaft here (it only uses loaded chunks)");
					}
				}
				return new Resolution(room, null);
			}
			case "hole_bottom" -> {
				return generated(state, hole.getMiddleBlockPosition(-2020), "the hole's area to generate");
			}
			case "deep_mineshaft" -> {
				Resolution ready = generated(state, task.fixedTarget(), "its area to generate");
				return ready.target() == null ? ready : new Resolution(standing(level, ready.target()), null);
			}
			default -> {
				return generated(state, task.fixedTarget(), "its area to generate");
			}
		}
	}

	/** The nearest place with room to stand (a mine's rooms have rubble lying about), or the target itself if there's none close by. */
	private static BlockPos standing(ServerLevel level, BlockPos target) {
		ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			return target;
		}
		for (BlockPos pos : BlockPos.withinBoxByManhattanDistance(target, 4, 3, 4)) {
			if (shadow.getBlockState(pos).isAir() && shadow.getBlockState(pos.above()).isAir()
				&& shadow.getBlockState(pos.below()).isFaceSturdy(shadow, pos.below(), net.minecraft.core.Direction.UP)) {
				return pos.immutable();
			}
		}
		return target;
	}

	/** The target once the shadow around it is generated. */
	private static Resolution generated(DeepWorldState state, BlockPos at, String what) {
		ChunkPos chunk = ChunkPos.containing(at);
		boolean ready = true;
		// All asked for at once: the queue is long, and one after the other each would wait its turn at the back.
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				long key = ChunkPos.pack(chunk.x() + dx, chunk.z() + dz);
				if (!state.isPregenerated(key)) {
					PregenManager.queueChunk(state, key);
					ready = false;
				}
			}
		}
		return ready ? new Resolution(at, null) : Resolution.waitFor(what);
	}

	private static void teleport(ServerLevel level, ServerPlayer player, BlockPos target) {
		// A few seconds to land safely while the copy around you arrives.
		player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 200, 4, false, false));
		player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 200, 0, false, false));
		player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 400, 0, false, false));
		player.teleportTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
		ChunkPos chunk = ChunkPos.containing(target);
		int section = target.getY() >> 4;
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				FillManager.requestSections(level, new ChunkPos(chunk.x() + dx, chunk.z() + dz), section - 2, Math.min(section + 2, -5));
			}
		}
	}

	private static ChunkPos nearestHole(DeepWorldState state, ChunkPos at) {
		ChunkPos best = null;
		int bestDistance = Integer.MAX_VALUE;
		for (long key : state.holeChunkKeys()) {
			ChunkPos hole = ChunkPos.unpack(key);
			int distance = Math.max(Math.abs(hole.x() - at.x()), Math.abs(hole.z() - at.z()));
			if (distance <= 16 && distance < bestDistance) {
				bestDistance = distance;
				best = hole;
			}
		}
		return best;
	}

	private static BlockPos nearestPlacement(DeepWorldState state, String id, ChunkPos hole, int withinChunks) {
		for (long packed : state.anchorPlacements(id)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= withinChunks && Math.abs((pos.getZ() >> 4) - hole.z()) <= withinChunks) {
				return pos;
			}
		}
		return null;
	}

	/** Nearest point (sampled every 32 blocks out to 2,000) where the deep biome source gives this biome. */
	private static BlockPos findBiome(ServerLevel overworld, String name, BlockPos from) {
		ServerLevel shadow = overworld.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			return null;
		}
		NoiseBiomeResolver resolver = shadow.getChunkSource().getGenerator().getBiomeSource()
			.createUncachedResolver(shadow.getChunkSource().randomState());
		String wanted = name.contains(":") ? name.substring(name.indexOf(':') + 1) : name;
		for (int r = 0; r <= 2000; r += 32) {
			for (int dx = -r; dx <= r; dx += 32) {
				for (int dz = -r; dz <= r; dz += 32) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
						continue;
					}
					int x = from.getX() + dx;
					int z = from.getZ() + dz;
					for (int y = -80; y >= -2016; y -= 32) {
						Holder<Biome> biome = resolver.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
						if (biome.unwrapKey().map(key -> key.identifier().getPath().equals(wanted)).orElse(false)) {
							return new BlockPos(x, y, z);
						}
					}
				}
			}
		}
		return null;
	}
}
