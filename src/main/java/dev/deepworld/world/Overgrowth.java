package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import dev.deepworld.worldgen.FillManager;
import dev.deepworld.worldgen.OvergrowthCave;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SculkCatalystBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The overgrowth's sculk breathes. Each sculk catalyst in the overgrowth near a player is a heart: it blooms (its own
 * pulse, a bloom sound and soul particles), and sculk veins creep out over the surfaces round it a few at a time, hold,
 * and draw back the way they came; then it rests and does it again. The veins are only ever on air the heart found
 * empty, they're taken away again (and on shutdown), and none of it counts as a player's change.
 *
 * <p>Catalysts within a few blocks of each other breathe as one heart. A big one (three or more catalysts, the
 * overgrowth cave's heart) reaches twice as far and sets the pace: smaller hearts near it that are resting start
 * a beat after it, so the cave seems to have one pulse.
 */
public final class Overgrowth {
	private static final ResourceKey<Biome> BIOME = ResourceKey.create(Registries.BIOME, DeepWorld.id("overgrowth"));
	/** How far round a player hearts are looked for (in sections, so 3x3x3 sections). */
	private static final int SEARCH_SECTIONS = 1;
	private static final int SEARCH_EVERY = 40;
	private static final int MAX_HEARTS = 24;
	private static final int REACH = 5;
	private static final int BIG_REACH = 10;
	/** Catalysts this close join one heart. */
	private static final int JOIN = 6;
	/** A heart of this many catalysts is a big one. */
	private static final int BIG = 3;
	/** How far a big heart's beat carries, and how long after it the others start. */
	private static final int FOLLOW_RANGE = 48;
	private static final int BEAT = 12;
	/** Ticks: veins creep out over INHALE, hold, draw back over EXHALE, then rest (plus up to RAND). */
	private static final int INHALE = 30;
	private static final int HOLD = 25;
	private static final int EXHALE = 30;
	private static final int REST = 50;
	private static final int RAND = 40;
	private static final Map<BlockPos, Heart> HEARTS = new HashMap<>();

	private Overgrowth() {
	}

	private static final class Heart {
		final BlockPos pos;
		final List<BlockPos> catalysts = new ArrayList<>();
		/** Spots veins can go, nearest first. */
		final List<BlockPos> spots = new ArrayList<>();
		final List<BlockPos> placed = new ArrayList<>();
		int phase;
		long seen;

		Heart(BlockPos pos, int start) {
			this.pos = pos;
			this.phase = -start;
			this.catalysts.add(pos);
		}

		boolean big() {
			return this.catalysts.size() >= BIG;
		}

		int reach() {
			return this.big() ? BIG_REACH : REACH;
		}

		boolean resting() {
			return this.phase <= 0 || this.phase > INHALE + HOLD + EXHALE;
		}
	}

	/** Every catalyst that belongs to a heart, to the heart. */
	private static final Map<BlockPos, Heart> BY_CATALYST = new HashMap<>();

	public static void tick(ServerLevel overworld) {
		long time = overworld.getGameTime();
		if (time % SEARCH_EVERY == 0L) {
			for (ServerPlayer player : overworld.players()) {
				if (player.getBlockY() < -660 && !player.isSpectator()) {
					find(overworld, player, time);
				}
			}
		}
		if (HEARTS.isEmpty()) {
			return;
		}
		Iterator<Heart> iterator = HEARTS.values().iterator();
		while (iterator.hasNext()) {
			Heart heart = iterator.next();
			if (time - heart.seen > SEARCH_EVERY * 3L || !overworld.isLoaded(heart.pos)
				|| !overworld.getBlockState(heart.pos).is(Blocks.SCULK_CATALYST)) {
				retract(overworld, heart, heart.placed.size());
				heart.catalysts.forEach(BY_CATALYST::remove);
				iterator.remove();
				continue;
			}
			breathe(overworld, heart);
			if (heart.big() && heart.phase == 1) {
				// The others nearby that are resting follow a beat behind.
				for (Heart other : HEARTS.values()) {
					if (other != heart && other.resting() && other.pos.closerThan(heart.pos, FOLLOW_RANGE)) {
						other.phase = -BEAT - Math.floorMod(other.pos.hashCode(), 4);
					}
				}
			}
		}
	}

	private static void find(ServerLevel level, ServerPlayer player, long time) {
		int sx = SectionPos.blockToSectionCoord(player.getBlockX());
		int sy = SectionPos.blockToSectionCoord(player.getBlockY());
		int sz = SectionPos.blockToSectionCoord(player.getBlockZ());
		for (int cx = sx - SEARCH_SECTIONS; cx <= sx + SEARCH_SECTIONS; cx++) {
			for (int cz = sz - SEARCH_SECTIONS; cz <= sz + SEARCH_SECTIONS; cz++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				for (int y = sy - SEARCH_SECTIONS; y <= sy + SEARCH_SECTIONS; y++) {
					int index = level.getSectionIndexFromSectionY(y);
					if (index < 0 || index >= chunk.getSectionsCount()) {
						continue;
					}
					LevelChunkSection section = chunk.getSection(index);
					if (section.hasOnlyAir() || !section.maybeHas(state -> state.is(Blocks.SCULK_CATALYST))) {
						continue;
					}
					for (int i = 0; i < 4096; i++) {
						int lx = i & 15;
						int ly = (i >> 8) & 15;
						int lz = (i >> 4) & 15;
						if (!section.getBlockState(lx, ly, lz).is(Blocks.SCULK_CATALYST)) {
							continue;
						}
						BlockPos pos = new BlockPos(SectionPos.sectionToBlockCoord(cx) + lx, SectionPos.sectionToBlockCoord(y) + ly,
							SectionPos.sectionToBlockCoord(cz) + lz);
						Heart heart = BY_CATALYST.get(pos);
						if (heart == null) {
							if (!level.getBiome(pos).is(BIOME)) {
								continue;
							}
							for (Heart other : HEARTS.values()) {
								if (other.pos.closerThan(pos, JOIN + 0.5)) {
									heart = other;
									break;
								}
							}
							if (heart != null) {
								heart.catalysts.add(pos);
							} else if (HEARTS.size() < MAX_HEARTS) {
								heart = new Heart(pos, Math.floorMod(pos.hashCode(), REST + RAND));
								HEARTS.put(pos, heart);
							} else {
								continue;
							}
							BY_CATALYST.put(pos, heart);
						}
						heart.seen = time;
					}
				}
			}
		}
	}

	private static void breathe(ServerLevel level, Heart heart) {
		heart.phase++;
		int phase = heart.phase;
		if (phase <= 0) {
			return;
		}
		if (phase == 1) {
			heart.spots.clear();
			spots(level, heart);
			pulse(level, heart, true);
			boolean big = heart.big();
			level.playSound(null, heart.pos, SoundEvents.SCULK_CATALYST_BLOOM, SoundSource.BLOCKS, big ? 3.0F : 1.6F,
				(big ? 0.45F : 0.6F) + level.getRandom().nextFloat() * 0.2F);
			if (big) {
				level.playSound(null, heart.pos, SoundEvents.WARDEN_HEARTBEAT, SoundSource.BLOCKS, 2.5F, 0.7F);
				dev.deepworld.audio.DeepAudio.event("big_heart", level, net.minecraft.world.phys.Vec3.atCenterOf(heart.pos));
			}
			for (BlockPos catalyst : heart.catalysts) {
				level.sendParticles(ParticleTypes.SCULK_SOUL, catalyst.getX() + 0.5, catalyst.getY() + 1.15, catalyst.getZ() + 0.5, 3, 0.2, 0.0, 0.2, 0.02);
			}
		}
		if (phase <= INHALE) {
			int want = (int) Math.round(heart.spots.size() * (phase / (double) INHALE));
			while (heart.placed.size() < want) {
				BlockPos spot = heart.spots.get(heart.placed.size());
				BlockState current = level.getBlockState(spot);
				BlockState vein = current.isAir() ? OvergrowthCave.veinFor(level, spot) : null;
				if (vein != null) {
					FillManager.runUntracked(() -> level.setBlock(spot, vein, Block.UPDATE_CLIENTS));
					if (level.getRandom().nextFloat() < 0.15F) {
						level.sendParticles(ParticleTypes.SCULK_CHARGE_POP, spot.getX() + 0.5, spot.getY() + 0.5, spot.getZ() + 0.5, 1, 0.2, 0.2, 0.2, 0.0);
					}
				}
				heart.placed.add(spot);
			}
		} else if (phase <= INHALE + HOLD) {
			if (phase == INHALE + HOLD) {
				pulse(level, heart, false);
			}
		} else if (phase <= INHALE + HOLD + EXHALE) {
			int keep = (int) Math.round(heart.spots.size() * (1.0 - (phase - INHALE - HOLD) / (double) EXHALE));
			retract(level, heart, heart.placed.size() - keep);
		} else if (phase >= INHALE + HOLD + EXHALE + REST + Math.floorMod(heart.pos.hashCode() * 31 + (int) heart.seen, RAND)) {
			heart.phase = 0;
		}
	}

	/** Sets every catalyst of the heart blooming or not. */
	private static void pulse(ServerLevel level, Heart heart, boolean on) {
		FillManager.runUntracked(() -> {
			for (BlockPos catalyst : heart.catalysts) {
				BlockState state = level.getBlockState(catalyst);
				if (state.is(Blocks.SCULK_CATALYST)) {
					level.setBlock(catalyst, state.setValue(SculkCatalystBlock.PULSE, on), Block.UPDATE_ALL);
				}
			}
		});
	}

	/** Takes away the last {@code count} veins this heart placed (those still there). */
	private static void retract(ServerLevel level, Heart heart, int count) {
		FillManager.runUntracked(() -> {
			for (int i = 0; i < count && !heart.placed.isEmpty(); i++) {
				BlockPos spot = heart.placed.removeLast();
				if (level.isLoaded(spot) && level.getBlockState(spot).is(Blocks.SCULK_VEIN)) {
					level.setBlock(spot, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
				}
			}
		});
	}

	/** The empty spots on surfaces round the heart, nearest first (with a little jitter, so it creeps unevenly). */
	private static void spots(ServerLevel level, Heart heart) {
		List<long[]> found = new ArrayList<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		long salt = heart.pos.asLong() * 0x9E3779B97F4A7C15L;
		int reach = heart.reach();
		for (int dx = -reach; dx <= reach; dx++) {
			for (int dy = -2; dy <= reach; dy++) {
				for (int dz = -reach; dz <= reach; dz++) {
					double d = Math.sqrt(dx * dx + dy * dy * 1.5 + dz * dz);
					if (d > reach || d < 1.0) {
						continue;
					}
					pos.set(heart.pos.getX() + dx, heart.pos.getY() + dy, heart.pos.getZ() + dz);
					if (!level.getBlockState(pos).isAir() || OvergrowthCave.veinFor(level, pos) == null) {
						continue;
					}
					long jitter = (salt ^ pos.asLong()) * 0xBF58476D1CE4E5B9L;
					found.add(new long[]{pos.asLong(), (long) ((d + ((jitter >>> 40) & 0xFF) / 255.0 * 1.5) * 1000)});
				}
			}
		}
		found.sort(java.util.Comparator.comparingLong(entry -> entry[1]));
		for (long[] entry : found) {
			heart.spots.add(BlockPos.of(entry[0]));
		}
	}

	/** Draws back every vein (server stopping). */
	public static void clear(ServerLevel overworld) {
		for (Heart heart : HEARTS.values()) {
			retract(overworld, heart, heart.placed.size());
		}
		HEARTS.clear();
		BY_CATALYST.clear();
	}

	/** Veins out right now, for tests. */
	public static int veins() {
		return HEARTS.values().stream().mapToInt(heart -> heart.placed.size()).sum();
	}

	/** Hearts breathing now, for tests. */
	public static int hearts() {
		return HEARTS.size();
	}

	/** Big hearts (three or more catalysts) breathing now, for tests. */
	public static int bigHearts() {
		return (int) HEARTS.values().stream().filter(Heart::big).count();
	}
}
