package dev.deepworld.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;

/**
 * Natural spawning below Y -64, after the reveal. Vanilla's own spawner is clamped to
 * -64 and up (NaturalSpawnerMixin) so surface spawn rates stay vanilla; this runs extra
 * attempts near players who are down there, only in sections already filled from the
 * shadow dimension. Mob choice, spawn rules, light and player distance are vanilla's
 * (NaturalSpawner.spawnCategoryForPosition with the deep biome's spawn list).
 */
public final class DeepSpawner {
	/** Only players at or below this Y get deep spawn attempts. */
	private static final int ACTIVE_BELOW_Y = -40;
	private static final int ATTEMPTS_PER_PLAYER = 3;
	private static final int CHUNK_RADIUS = 6;
	private static final int VERTICAL_RANGE = 48;
	private static final int MONSTER_CAP = 30;
	private static final int AMBIENT_CAP = 3;
	/** Bats are tried for once in this many attempts. */
	private static final int AMBIENT_EVERY = 10;
	private static final double CAP_RADIUS = 96.0;

	private DeepSpawner() {
	}

	public static void tick(ServerLevel level) {
		if (level.getGameTime() % 2L != 0L || !level.getGameRules().get(GameRules.SPAWN_MOBS)) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		if (!state.isRevealed()) {
			return;
		}
		boolean monsters = level.getDifficulty() != Difficulty.PEACEFUL && level.getGameRules().get(GameRules.SPAWN_MONSTERS);
		RandomSource random = level.getRandom();
		for (ServerPlayer player : level.players()) {
			if (player.isSpectator() || player.getBlockY() > ACTIVE_BELOW_Y) {
				continue;
			}
			AABB box = player.getBoundingBox().inflate(CAP_RADIUS, VERTICAL_RANGE * 2.0, CAP_RADIUS);
			boolean monsterRoom = monsters && count(level, box, MobCategory.MONSTER) < MONSTER_CAP;
			boolean ambientRoom = count(level, box, MobCategory.AMBIENT) < AMBIENT_CAP;
			if (!monsterRoom && !ambientRoom) {
				continue;
			}
			for (int attempt = 0; attempt < ATTEMPTS_PER_PLAYER; attempt++) {
				BlockPos pos = randomPosition(level, state, player, random);
				if (pos == null) {
					continue;
				}
				if (monsterRoom) {
					NaturalSpawner.spawnCategoryForPosition(MobCategory.MONSTER, level, pos);
				}
				// Bats are rarer per attempt, as in vanilla (they spawn far less often). They come in groups, so count again.
				if (ambientRoom && random.nextInt(AMBIENT_EVERY) == 0) {
					NaturalSpawner.spawnCategoryForPosition(MobCategory.AMBIENT, level, pos);
					ambientRoom = count(level, box, MobCategory.AMBIENT) < AMBIENT_CAP;
				}
			}
		}
	}

	private static BlockPos randomPosition(ServerLevel level, DeepWorldState state, ServerPlayer player, RandomSource random) {
		ChunkPos center = player.chunkPosition();
		ChunkPos chunkPos = new ChunkPos(
			center.x() + random.nextInt(CHUNK_RADIUS * 2 + 1) - CHUNK_RADIUS,
			center.z() + random.nextInt(CHUNK_RADIUS * 2 + 1) - CHUNK_RADIUS
		);
		if (!level.canSpawnEntitiesInChunk(chunkPos)) {
			return null;
		}
		int y = player.getBlockY() + random.nextInt(VERTICAL_RANGE * 2 + 1) - VERTICAL_RANGE;
		y = Math.clamp(y, level.getMinY() + 1, -65);
		if (!state.isFilled(DeepWorldState.sectionKey(chunkPos.x(), SectionPos.blockToSectionCoord(y), chunkPos.z()))) {
			return null;
		}
		BlockPos pos = new BlockPos(chunkPos.getMinBlockX() + random.nextInt(16), y, chunkPos.getMinBlockZ() + random.nextInt(16));
		return level.getBlockState(pos).isAir() ? pos : null;
	}

	private static int count(ServerLevel level, AABB box, MobCategory category) {
		return level.getEntitiesOfClass(Entity.class, box, entity -> entity.getType().getCategory() == category).size();
	}
}
