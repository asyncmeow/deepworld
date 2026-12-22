package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.concurrent.atomic.AtomicBoolean;

/** Places the Last Village on demand in the shadow dimension before fill. */
public final class AnchorManager {
	/** Floor of the village room: 8 blocks above the solid bottom layers, so its tunnel meets the hole near the bottom. */
	private static final int LAST_VILLAGE_Y = -2016;
	/** Village centre, out from the hole centre (64 = 4 chunks; the room is 21 across). */
	private static final int DISTANCE = 64;
	private static final AtomicBoolean PLACING = new AtomicBoolean();

	private AnchorManager() {
	}

	public static void tick(ServerLevel level) {
		if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD
			|| level.getGameTime() % 20L != 0L
			|| PLACING.get()) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isLastVillagePlaced()) {
			return;
		}

		ServerPlayer trigger = null;
		for (ServerPlayer player : level.players()) {
			if (player.getBlockY() <= -1700) {
				trigger = player;
				break;
			}
		}
		if (trigger == null) {
			return;
		}

		placeLastVillage(level, trigger.chunkPosition());
	}

	public static void debugPlace(ServerLevel level, BlockPos pos) {
		placeLastVillage(level, ChunkPos.containing(pos));
	}

	/** Starts placing the Last Village beside the hole. Returns its centre, or null if it can't now. */
	public static BlockPos placeLastVillage(ServerLevel level, ChunkPos holeChunk) {
		if (PLACING.get()) {
			return null;
		}
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isLastVillagePlaced()) {
			return null;
		}

		ChunkPos target = null;
		net.minecraft.core.Direction side = null;
		// Sides facing away from the hole's showcase first, so the village stays in rock.
		Showcase showcase = Showcase.of(holeChunk);
		double awayX = holeChunk.getMiddleBlockX() - showcase.centreX();
		double awayZ = holeChunk.getMiddleBlockZ() - showcase.centreZ();
		java.util.List<net.minecraft.core.Direction> sides = new java.util.ArrayList<>(java.util.List.of(HoleWallTunnel.SIDES));
		sides.sort(java.util.Comparator.comparingDouble(candidate -> -(candidate.getStepX() * awayX + candidate.getStepZ() * awayZ)));
		for (net.minecraft.core.Direction candidateSide : sides) {
			BlockPos centre = HoleWallTunnel.out(holeChunk, candidateSide, DISTANCE, LAST_VILLAGE_Y);
			BlockPos near = HoleWallTunnel.out(holeChunk, candidateSide, 8, LAST_VILLAGE_Y);
			if (!AnchorSystem.anyFilled(level,
				Math.min(centre.getX(), near.getX()) - 11, LAST_VILLAGE_Y, Math.min(centre.getZ(), near.getZ()) - 11,
				Math.max(centre.getX(), near.getX()) + 11, LAST_VILLAGE_Y + 12, Math.max(centre.getZ(), near.getZ()) + 11)) {
				target = ChunkPos.containing(centre);
				side = candidateSide;
				break;
			}
		}
		boolean refill = target == null;
		if (refill) {
			side = sides.getFirst();
			target = ChunkPos.containing(HoleWallTunnel.out(holeChunk, side, DISTANCE, LAST_VILLAGE_Y));
		}

		PLACING.set(true);
		ChunkPos finalTarget = target;
		net.minecraft.core.Direction finalSide = side;
		BlockPos centre = HoleWallTunnel.out(holeChunk, side, DISTANCE, LAST_VILLAGE_Y);
		FillManager.withShadowChunkForAnchor(level, target, shadow -> {
			try {
				FillManager.runUntracked(() -> stampLastVillage(shadow, centre, holeChunk, finalSide));
				state.setLastVillage(centre);
				if (refill) {
					BlockPos near = HoleWallTunnel.out(holeChunk, finalSide, 8, LAST_VILLAGE_Y);
					FillManager.refill(level, Math.min(centre.getX(), near.getX()) - 11, LAST_VILLAGE_Y, Math.min(centre.getZ(), near.getZ()) - 11,
						Math.max(centre.getX(), near.getX()) + 11, LAST_VILLAGE_Y + 12, Math.max(centre.getZ(), near.getZ()) + 11);
				}
			} finally {
				PLACING.set(false);
			}
		});
		return centre;
	}

	private static void stampLastVillage(LevelChunk shadow, BlockPos centre, ChunkPos holeChunk, net.minecraft.core.Direction side) {
		ServerLevel level = (ServerLevel) shadow.getLevel();
		int cx = centre.getX();
		int cz = centre.getZ();
		int floorY = LAST_VILLAGE_Y;

		for (int x = -10; x <= 10; x++) {
			for (int z = -10; z <= 10; z++) {
				for (int y = 0; y <= 11; y++) {
					BlockPos pos = new BlockPos(cx + x, floorY + y, cz + z);
					boolean wall = Math.abs(x) == 10 || Math.abs(z) == 10;
					boolean floor = y == 0;
					boolean roof = y == 11;
					if (floor || roof || (wall && y <= 10)) {
						level.setBlock(pos, Blocks.DEEPSLATE_BRICKS.defaultBlockState(), 2);
					} else {
						level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
		}

		// Ceiling lamps in a sun-like disc, powered by hidden redstone blocks.
		for (int x = -6; x <= 6; x++) {
			for (int z = -6; z <= 6; z++) {
				if (x * x + z * z <= 36 && (x + z) % 2 == 0) {
					level.setBlock(new BlockPos(cx + x, floorY + 10, cz + z), Blocks.REDSTONE_BLOCK.defaultBlockState(), 2);
					level.setBlock(new BlockPos(cx + x, floorY + 9, cz + z), Blocks.REDSTONE_LAMP.defaultBlockState(), 2);
				}
			}
		}

		// Small wall houses and a lit central path.
		for (int[] corner : new int[][]{{-7, -7}, {7, -7}, {-7, 7}, {7, 7}}) {
			buildHut(level, cx + corner[0], floorY, cz + corner[1]);
		}
		for (int step = -8; step <= 8; step++) {
			level.setBlock(new BlockPos(cx + step, floorY + 1, cz), Blocks.LANTERN.defaultBlockState(), 2);
		}

		// Wheat and mushroom farms.
		for (int x = -6; x <= -3; x++) {
			for (int z = 3; z <= 6; z++) {
				BlockPos soil = new BlockPos(cx + x, floorY + 1, cz + z);
				level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 2);
				level.setBlock(soil.above(), Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7), 2);
			}
		}
		for (int x = 3; x <= 6; x++) {
			for (int z = 3; z <= 6; z++) {
				BlockPos soil = new BlockPos(cx + x, floorY + 1, cz + z);
				level.setBlock(soil, Blocks.MYCELIUM.defaultBlockState(), 2);
				level.setBlock(soil.above(), Blocks.RED_MUSHROOM.defaultBlockState(), 2);
			}
		}

		// A cave passage to the hole wall.
		HoleWallTunnel.carve(level, holeChunk, side, HoleWallTunnel.out(holeChunk, side, DISTANCE - 10, floorY), floorY);

		for (int i = 0; i < 6; i++) {
			Villager villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE);
			if (villager != null) {
				villager.snapTo(cx + 0.5 + (i % 3), floorY + 1, cz + 0.5 + (i / 3), 0.0F, 0.0F);
				villager.setVillagerData(villager.getVillagerData().withProfession(level.registryAccess(), VillagerProfession.CARTOGRAPHER));
				level.addFreshEntity(villager);
			}
		}
	}

	private static void buildHut(ServerLevel level, int cx, int floorY, int cz) {
		for (int x = -2; x <= 2; x++) {
			for (int z = -2; z <= 2; z++) {
				for (int y = 1; y <= 4; y++) {
					boolean wall = Math.abs(x) == 2 || Math.abs(z) == 2;
					BlockPos pos = new BlockPos(cx + x, floorY + y, cz + z);
					level.setBlock(pos, wall ? Blocks.OAK_PLANKS.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
				}
			}
		}
		level.setBlock(new BlockPos(cx, floorY + 3, cz), Blocks.LANTERN.defaultBlockState(), 2);
	}
}
