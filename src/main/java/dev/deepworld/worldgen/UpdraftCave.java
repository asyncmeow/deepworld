package dev.deepworld.worldgen;

import dev.deepworld.content.DeepContent;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * A small cave beside every hole, just under the scorched band (around Y -160), with updraft
 * ore in its walls about as dense as iron: {@link #ORE} blocks in all, enough for columns
 * from the surface to a little below the cave, not much more. Its near side reaches a few
 * blocks into the hole's footprint, so digging the hole opens a wide side of it. Wind drifts
 * through it (pale ash, small gusts, a breeze now and then) while someone is near. The shell
 * is deepslate, so the ore sits in the rock it's drawn on.
 */
public final class UpdraftCave implements AnchorSystem.Anchored {
	public static final String ID = "updraft_cave";
	static final int DEPTH = -162;
	private static final double RADIUS_X = 15.0;
	private static final double RADIUS_Z = 10.0;
	private static final double RADIUS_UP = 6.0;
	private static final double RADIUS_DOWN = 3.0;
	/** How far the cave's near edge reaches into the hole's footprint (so digging the hole opens a wide side into it). */
	private static final int OVERLAP = 6;
	private static final int ORE = 9;

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return DEPTH;
	}

	@Override
	public int triggerAbove() {
		// Someone just under the band.
		return 100;
	}

	@Override
	public boolean requiresHole() {
		return true;
	}

	@Override
	public boolean isPlaced(DeepWorldState state) {
		return false;
	}

	@Override
	public boolean isPlacedFor(DeepWorldState state, ChunkPos hole) {
		return near(state, hole) != null;
	}

	/** The placed cave's middle for this hole, or null. */
	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		for (long packed : state.anchorPlacements(ID)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= 2 && Math.abs((pos.getZ() >> 4) - hole.z()) <= 2) {
				return pos;
			}
		}
		return null;
	}

	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		return AnchorSystem.squareAround(hole, 3);
	}

	/** The cave's long axis runs along the hole wall, so its near edge faces the hole. */
	private static CavernField.Cavern cavern(ChunkPos hole, Direction side, int cy) {
		boolean alongZ = side.getAxis() == Direction.Axis.X;
		double rx = alongZ ? RADIUS_Z : RADIUS_X;
		double rz = alongZ ? RADIUS_X : RADIUS_Z;
		BlockPos centre = HoleWallTunnel.out(hole, side, 8 - OVERLAP + (int) RADIUS_Z, cy);
		int pad = (int) Math.ceil(RADIUS_X * 1.4);
		return new CavernField.Cavern(centre.getX(), cy, centre.getZ(), rx, RADIUS_UP, RADIUS_DOWN, rz,
			null, Integer.MIN_VALUE, 0.0,
			centre.getX() - pad, centre.getX() + pad, cy - (int) Math.ceil(RADIUS_DOWN * 1.6) - 2, cy + (int) Math.ceil(RADIUS_UP * 1.5),
			centre.getZ() - pad, centre.getZ() + pad);
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		CavernField field = CavernField.current();
		if (field == null) {
			return null;
		}
		int cy = DEPTH + random.nextInt(9) - 4;
		// A side whose space isn't copied into the overworld yet, if there is one.
		Direction side = null;
		List<Direction> sides = new ArrayList<>(List.of(HoleWallTunnel.SIDES));
		java.util.Collections.shuffle(sides, new java.util.Random(random.nextLong()));
		for (Direction candidate : sides) {
			CavernField.Cavern cavern = cavern(hole, candidate, cy);
			if (!AnchorSystem.anyFilled(overworld, cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ())) {
				side = candidate;
				break;
			}
		}
		boolean refill = side == null;
		if (refill) {
			side = sides.getFirst();
		}
		CavernField.Cavern cavern = cavern(hole, side, cy);
		long seed = Hashing.hash(overworld.getSeed(), cavern.cx(), cavern.cy(), cavern.cz());
		FillManager.runUntracked(() -> build(shadow, field, cavern, hole, seed));
		// Always: copies of this area may already be on their way from before the cave existed.
		FillManager.refill(overworld, cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ());
		return new BlockPos(cavern.cx(), cavern.cy(), cavern.cz());
	}

	/** Carves the cave and puts the ore in. */
	private static void build(ServerLevel shadow, CavernField field, CavernField.Cavern cavern, ChunkPos hole, long seed) {
		BlockState rock = Blocks.DEEPSLATE.defaultBlockState();
		BlockState air = Blocks.AIR.defaultBlockState();
		int quiet = net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		List<BlockPos> walls = new ArrayList<>();
		BoundingBox dungeon = HoleDungeon.kept(shadow);
		for (int x = cavern.minX(); x <= cavern.maxX(); x++) {
			for (int z = cavern.minZ(); z <= cavern.maxZ(); z++) {
				for (int y = cavern.minY(); y <= cavern.maxY(); y++) {
					double distance = field.distance(cavern, x, y, z);
					pos.set(x, y, z);
					if (dungeon != null && dungeon.isInside(pos)) {
						continue;
					}
					if (distance < 1.0) {
						shadow.setBlock(pos, air, quiet);
					} else if (distance < 1.35) {
						// A deepslate shell, whatever the band's rock is here.
						shadow.setBlock(pos, rock, quiet);
						// Ore only outside the hole (digging the hole would take it away).
						boolean inHole = (x >> 4) == hole.x() && (z >> 4) == hole.z();
						if (distance < 1.12 && !inHole) {
							walls.add(pos.immutable());
						}
					}
				}
			}
		}
		// Ore: small veins (1 to 3 blocks) at wall spots facing the open cave.
		RandomSource random = RandomSource.create(seed);
		int placed = 0;
		for (int tries = 0; tries < 400 && placed < ORE && !walls.isEmpty(); tries++) {
			BlockPos at = walls.get(random.nextInt(walls.size()));
			if (!exposed(shadow, at)) {
				continue;
			}
			int vein = Math.min(ORE - placed, 1 + random.nextInt(3));
			BlockPos cursor = at;
			for (int i = 0; i < vein; i++) {
				if (shadow.getBlockState(cursor).is(Blocks.DEEPSLATE)) {
					shadow.setBlock(cursor, DeepContent.UPDRAFT_ORE.defaultBlockState(), quiet);
					placed++;
				}
				cursor = cursor.relative(Direction.getRandom(random));
			}
		}
	}

	private static boolean exposed(ServerLevel level, BlockPos pos) {
		for (Direction direction : Direction.values()) {
			if (level.getBlockState(pos.relative(direction)).isAir()) {
				return true;
			}
		}
		return false;
	}

	// The breeze -------------------------------------------------------------------------------

	/**
	 * Wind drifting through each placed cave (pale ash and small gusts in its open air, and a
	 * breeze now and then), while a player is within 32 blocks of it and the cave is copied
	 * into the overworld.
	 */
	public static void tick(ServerLevel overworld) {
		if (overworld.getGameTime() % 10L != 0L) {
			return;
		}
		List<Long> caves = DeepWorldState.get(overworld).anchorPlacements(ID);
		RandomSource random = overworld.getRandom();
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (long packed : caves) {
			BlockPos centre = BlockPos.of(packed);
			boolean near = false;
			for (ServerPlayer player : overworld.players()) {
				if (player.blockPosition().distSqr(centre) < 32 * 32) {
					near = true;
					break;
				}
			}
			if (!near || !overworld.isLoaded(centre)) {
				continue;
			}
			int shown = 0;
			for (int tries = 0; tries < 24 && shown < 4; tries++) {
				at.set(centre.getX() + random.nextInt(29) - 14, centre.getY() + random.nextInt(8) - 3, centre.getZ() + random.nextInt(29) - 14);
				if (!overworld.isLoaded(at) || !overworld.getBlockState(at).isAir()) {
					continue;
				}
				shown++;
				if (random.nextInt(4) == 0) {
					overworld.sendParticles(ParticleTypes.SMALL_GUST, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, 1, 0.3, 0.3, 0.3, 0.0);
				} else {
					overworld.sendParticles(ParticleTypes.WHITE_ASH, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, 6, 1.5, 0.8, 1.5, 0.02);
				}
			}
			if (shown > 0 && random.nextInt(8) == 0) {
				overworld.playSound(null, centre, SoundEvents.BREEZE_IDLE_AIR, SoundSource.AMBIENT, 0.6F, 0.6F + random.nextFloat() * 0.2F);
			}
		}
	}
}
