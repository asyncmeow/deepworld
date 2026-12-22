package dev.deepworld.worldgen;

import com.mojang.math.Transformation;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Brightness;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import dev.deepworld.content.DeepContent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/**
 * {@code deepworld:stopped_time}: caverns frozen mid-moment ({@link CavernZones#STOPPED_TIME}). Once per chunk,
 * first of all features: hollows the chunk's part of each cavern above a flat floor (filling gaps below it), then
 * builds what's in it. Blocks: waterfalls of light blue stained glass from the ceiling to a frozen splash pool on
 * the floor. Entities (each spawned by the chunk holding its anchor point, so once): sand and gravel hanging
 * mid-fall as block displays with a pile below, glass spray hanging round each splash, dust in the air, and scenes
 * of mobs stopped mid-action (a zombie chasing a villager, a skeleton shooting at a creeper with the arrow halfway,
 * a chicken mid-flap). The mobs have no AI and can't be hurt, so they stay as they are. Invisible light blocks
 * light it softly.
 */
public record StoppedTimeFeature() implements Feature {
	public static final MapCodec<StoppedTimeFeature> CODEC = MapCodec.unit(StoppedTimeFeature::new);
	/** The floor: this share of the way from the middle to the bottom. */
	private static final double FLOOR = 0.6;
	private static final int FALLS = 5;
	private static final int SAND = 9;
	private static final int DUST = 50;

	@Override
	public MapCodec<StoppedTimeFeature> codec() {
		return CODEC;
	}

	public static int floorY(CavernZones.Zone zone) {
		return zone.cy() - (int) (zone.down() * FLOOR);
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int maxX = minX + 15;
		int maxZ = minZ + 15;
		List<CavernZones.Zone> zones = CavernZones.STOPPED_TIME.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		if (zones.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		for (CavernZones.Zone zone : zones) {
			int floor = floorY(zone);
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= zone.maxY(); y++) {
						if (zone.distance(x, y, z) >= 1.0) {
							continue;
						}
						if (y > floor) {
							level.setBlock(pos.set(x, y, z), air, 2);
						} else {
							BlockState state = level.getBlockState(pos.set(x, y, z));
							if (y == floor) {
								double roll = Hashing.unit(Hashing.hash(zone.hash() ^ 0xF100, x, y, z));
								level.setBlock(pos, (roll < 0.75 ? Blocks.POLISHED_TUFF : Blocks.TUFF_BRICKS).defaultBlockState(), 2);
							} else if (state.isAir() || !state.getFluidState().isEmpty()) {
								level.setBlock(pos, Blocks.TUFF.defaultBlockState(), 2);
							}
						}
					}
				}
			}
		}
		for (CavernZones.Zone zone : zones) {
			lights(level, zone, minX, minZ, maxX, maxZ, pos);
			waterfalls(level, zone, minX, minZ, maxX, maxZ, pos);
			hangingSand(level, zone, minX, minZ, maxX, maxZ, pos);
			dust(level, zone, minX, minZ, maxX, maxZ);
			scenes(level, zone, minX, minZ, maxX, maxZ);
		}
		return true;
	}

	/** Invisible light blocks hanging in the air every 8 blocks, so the scene is softly lit (and nothing spawns). */
	private static void lights(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		BlockState light = Blocks.LIGHT.defaultBlockState().setValue(net.minecraft.world.level.block.LightBlock.LEVEL, 11);
		int floor = floorY(zone);
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				if (Math.floorMod(x - zone.cx(), 8) != 0 || Math.floorMod(z - zone.cz(), 8) != 0) {
					continue;
				}
				for (int y = floor + 4; y < ceiling(zone, x, z) - 1; y += 8) {
					if (level.getBlockState(pos.set(x, y, z)).isAir()) {
						level.setBlock(pos, light, 2);
					}
				}
			}
		}
	}

	/** A point on the floor at a hashed angle, {@code from..to} of the way out. */
	private static int[] spot(CavernZones.Zone zone, long hash, double from, double to) {
		double angle = CavernZones.unit(hash, 11) * Math.PI * 2.0;
		double out = from + CavernZones.unit(hash, 12) * (to - from);
		return new int[] {zone.cx() + (int) Math.round(Math.cos(angle) * out * zone.rx()), floorY(zone),
			zone.cz() + (int) Math.round(Math.sin(angle) * out * zone.rz())};
	}

	/** The highest open block over a column (the ceiling is just above it). */
	private static int ceiling(CavernZones.Zone zone, int x, int z) {
		for (int y = zone.cy() + zone.up() + 4; y > floorY(zone); y--) {
			if (zone.distance(x, y, z) < 1.0) {
				return y;
			}
		}
		return floorY(zone);
	}

	private static boolean in(int x, int z, int minX, int minZ, int maxX, int maxZ) {
		return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
	}

	private static void waterfalls(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		BlockState glass = Blocks.STAINED_GLASS.pick(DyeColor.LIGHT_BLUE).defaultBlockState();
		BlockState streak = Blocks.STAINED_GLASS.pick(DyeColor.WHITE).defaultBlockState();
		// The water is drawn by item displays (frozen water with the pack, light blue glass without); invisible
		// barriers make it solid where it stands.
		BlockState solid = Blocks.BARRIER.defaultBlockState();
		for (int i = 0; i < FALLS; i++) {
			long hash = Hashing.hash(zone.hash(), i, 0xFA11, 0);
			int[] at = spot(zone, hash, 0.25, 0.7);
			int width = 2 + (int) (CavernZones.unit(hash, 3) * 2.0);
			// The frozen splash pool: a disc of water in the floor, a frozen ripple standing a little proud of it.
			for (int x = at[0] - 4; x <= at[0] + 4; x++) {
				for (int z = at[2] - 4; z <= at[2] + 4; z++) {
					double d = Math.sqrt((x - at[0]) * (x - at[0]) + (z - at[2]) * (z - at[2]));
					if (d <= 3.8 && in(x, z, minX, minZ, maxX, maxZ) && zone.distance(x, at[1] + 1, z) < 1.0) {
						level.setBlock(pos.set(x, at[1], z), solid, 2);
						// Its surface (with the pack), or a light blue glass block (without).
						face(level, DeepContent.FROZEN_WATER, x + 0.5, at[1] + 0.5, z + 0.5, 0.0F);
						glass(level, glass, x, at[1], z, 1);
					}
				}
			}
			// The fall itself, from the ceiling down to the pool: one display per column, stretched to its height
			// (so its streaks run the length of the fall).
			for (int x = at[0]; x < at[0] + width; x++) {
				for (int z = at[2]; z < at[2] + width; z++) {
					if (!in(x, z, minX, minZ, maxX, maxZ)) {
						continue;
					}
					int top = ceiling(zone, x, z) + 1;
					for (int y = at[1] + 1; y <= top; y++) {
						level.setBlock(pos.set(x, y, z), solid, 2);
					}
					// Its outer sides (as water draws only faces that meet air), in 3-block pieces.
					for (Direction side : Direction.Plane.HORIZONTAL) {
						int nx = x + side.getStepX();
						int nz = z + side.getStepZ();
						if (nx >= at[0] && nx < at[0] + width && nz >= at[2] && nz < at[2] + width) {
							continue;
						}
						float yaw = side == Direction.NORTH ? 0.0F : side == Direction.EAST ? -90.0F : side == Direction.SOUTH ? 180.0F : 90.0F;
						int y = at[1] + 1;
						for (; y + 2 <= top; y += 3) {
							face(level, DeepContent.FROZEN_WATERFALL_TALL, x + 0.5, y + 1.5, z + 0.5, yaw);
						}
						for (; y <= top; y++) {
							face(level, DeepContent.FROZEN_WATERFALL, x + 0.5, y + 0.5, z + 0.5, yaw);
						}
					}
					glass(level, glass, x, at[1] + 1, z, top - at[1]);
				}
			}
			// Spray hanging round the splash, spawned by the chunk holding the fall: vanilla's splash particles (with the
			// pack), small glass cubes (without), and drops hanging beside the fall's sides.
			if (in(at[0], at[2], minX, minZ, maxX, maxZ)) {
				double mx = at[0] + width / 2.0;
				double mz = at[2] + width / 2.0;
				for (int s = 0; s < 40; s++) {
					long sh = Hashing.hash(hash, s, 0x5B, 0);
					double angle = CavernZones.unit(sh, 1) * Math.PI * 2.0;
					double out = width / 2.0 + 0.2 + CavernZones.unit(sh, 2) * 3.0;
					double x = mx + Math.cos(angle) * out;
					double z = mz + Math.sin(angle) * out;
					double y = at[1] + 1.0 + CavernZones.unit(sh, 3) * 2.2 * (1.0 - (out - width / 2.0) / 3.4);
					sprite(level, DeepContent.FROZEN_SPLASH[(int) (CavernZones.unit(sh, 7) * 4.0)], x, y, z, 0.3F + (float) CavernZones.unit(sh, 4) * 0.2F);
					if (s % 3 == 0) {
						float size = 0.1F + (float) CavernZones.unit(sh, 4) * 0.12F;
						block(level, x, y, z, CavernZones.unit(sh, 5) < 0.5 ? glass : streak, size, (float) CavernZones.unit(sh, 6) * 90.0F, true);
					}
				}
				int top = ceiling(zone, at[0], at[2]);
				for (int s = 0; s < 24; s++) {
					long sh = Hashing.hash(hash, s, 0xD509, 0);
					double angle = CavernZones.unit(sh, 1) * Math.PI * 2.0;
					double out = width / 2.0 + 0.1 + CavernZones.unit(sh, 2) * 0.5;
					double y = at[1] + 1.5 + CavernZones.unit(sh, 3) * Math.max(1.0, top - at[1] - 2.0);
					sprite(level, DeepContent.FROZEN_DROP, mx + Math.cos(angle) * out, y, mz + Math.sin(angle) * out, 0.35F);
				}
			}
		}
	}

	/** Sand and gravel hanging mid-fall low over the floor, with what already landed piled below. */
	private static void hangingSand(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		for (int i = 0; i < SAND; i++) {
			long hash = Hashing.hash(zone.hash(), i, 0x5A4D, 1);
			int[] at = spot(zone, hash, 0.1, 0.75);
			if (!in(at[0], at[2], minX, minZ, maxX, maxZ)) {
				continue;
			}
			if (nearFall(zone, at, 7)) {
				continue;
			}
			Block kind = CavernZones.unit(hash, 3) < 0.6 ? Blocks.SAND : CavernZones.unit(hash, 3) < 0.85 ? Blocks.GRAVEL : Blocks.RED_SAND;
			// Low down, so it's easy to see: the lowest block 1.5-3 over the pile, the rest stacked above with gaps.
			int top = ceiling(zone, at[0], at[2]);
			int count = 3 + (int) (CavernZones.unit(hash, 4) * 3.0);
			double y = at[1] + 2.5 + CavernZones.unit(hash, 5) * 1.5;
			for (int n = 0; n < count && y < top - 1.0; n++) {
				block(level, at[0] + 0.5, y, at[2] + 0.5, kind.defaultBlockState(), 1.0F, 0.0F);
				y += 1.4 + CavernZones.unit(hash, 20 + n) * 1.6;
			}
			// The pile: what has already landed.
			for (int x = at[0] - 1; x <= at[0] + 1; x++) {
				for (int z = at[2] - 1; z <= at[2] + 1; z++) {
					if (in(x, z, minX, minZ, maxX, maxZ) && (x == at[0] && z == at[2] || Hashing.unit(Hashing.hash(hash, x, 3, z)) < 0.4)
						&& level.getBlockState(pos.set(x, at[1] + 1, z)).isAir()) {
						level.setBlock(pos, kind.defaultBlockState(), 2);
					}
				}
			}
		}
	}

	/** Whether a spot is within {@code distance} blocks (across) of a waterfall's spot. */
	private static boolean nearFall(CavernZones.Zone zone, int[] at, int distance) {
		for (int i = 0; i < FALLS; i++) {
			int[] fall = spot(zone, Hashing.hash(zone.hash(), i, 0xFA11, 0), 0.25, 0.7);
			if (Math.abs(fall[0] - at[0]) <= distance && Math.abs(fall[2] - at[2]) <= distance) {
				return true;
			}
		}
		return false;
	}

	/** Dust hanging in the air: tiny pale cubes, each spawned by the chunk it's in. */
	private static void dust(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ) {
		BlockState mote = Blocks.STAINED_GLASS.pick(DyeColor.WHITE).defaultBlockState();
		for (int i = 0; i < DUST; i++) {
			long hash = Hashing.hash(zone.hash(), i, 0xD057, 2);
			int[] at = spot(zone, hash, 0.0, 0.85);
			if (!in(at[0], at[2], minX, minZ, maxX, maxZ)) {
				continue;
			}
			int top = ceiling(zone, at[0], at[2]);
			double y = at[1] + 1.5 + CavernZones.unit(hash, 5) * Math.max(1, top - at[1] - 2);
			block(level, at[0] + CavernZones.unit(hash, 6), y, at[2] + CavernZones.unit(hash, 7), mote, 0.06F, (float) CavernZones.unit(hash, 8) * 90.0F);
		}
	}

	private static void scenes(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ) {
		// A zombie chasing a villager.
		long hash = Hashing.hash(zone.hash(), 0, 0x5CE, 0);
		int[] at = spot(zone, hash, 0.15, 0.5);
		if (in(at[0], at[2], minX, minZ, maxX, maxZ)) {
			float yaw = (float) (CavernZones.unit(hash, 3) * 360.0);
			double dx = -Mth.sin(yaw * Mth.DEG_TO_RAD);
			double dz = Mth.cos(yaw * Mth.DEG_TO_RAD);
			mob(level, EntityTypes.VILLAGER, at[0] + 0.5 + dx * 2.5, at[1] + 1, at[2] + 0.5 + dz * 2.5, yaw, false);
			mob(level, EntityTypes.ZOMBIE, at[0] + 0.5 - dx * 1.5, at[1] + 1, at[2] + 0.5 - dz * 1.5, yaw, false);
		}
		// A skeleton shooting at a creeper, the arrow halfway.
		hash = Hashing.hash(zone.hash(), 1, 0x5CE, 0);
		at = spot(zone, hash, 0.15, 0.5);
		if (in(at[0], at[2], minX, minZ, maxX, maxZ)) {
			float yaw = (float) (CavernZones.unit(hash, 3) * 360.0);
			double dx = -Mth.sin(yaw * Mth.DEG_TO_RAD);
			double dz = Mth.cos(yaw * Mth.DEG_TO_RAD);
			// Aiming, its bow drawn (AIMING: FrozenMobMixin keeps it so, as neither is saved).
			mob(level, EntityTypes.SKELETON, at[0] + 0.5 - dx * 4.0, at[1] + 1, at[2] + 0.5 - dz * 4.0, yaw, false, true, skeleton -> {
				skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
				skeleton.setDropChance(EquipmentSlot.MAINHAND, 0.0F);
				skeleton.addTag(AIMING);
			});
			mob(level, EntityTypes.CREEPER, at[0] + 0.5 + dx * 4.0, at[1] + 1, at[2] + 0.5 + dz * 4.0, yaw + 180.0F, false);
			arrow(level, at[0] + 0.5 - dx * 0.5, at[1] + 2.4, at[2] + 0.5 - dz * 0.5, yaw);
		}
		// A chicken mid-flap, a few feathers round it.
		hash = Hashing.hash(zone.hash(), 2, 0x5CE, 0);
		at = spot(zone, hash, 0.15, 0.6);
		if (in(at[0], at[2], minX, minZ, maxX, maxZ)) {
			// Hanging mid-hop among its feathers, but marked as on the ground: a chicken the client thinks is in the air
			// flaps its wings (FrozenMobMixin keeps telling the client so).
			Mob chicken = mob(level, EntityTypes.CHICKEN, at[0] + 0.5, at[1] + 2.6, at[2] + 0.5, (float) (CavernZones.unit(hash, 3) * 360.0), true, true, null);
			if (chicken != null) {
				for (int i = 0; i < 4; i++) {
					item(level, new ItemStack(Items.FEATHER), at[0] + 0.5 + CavernZones.unit(hash, 10 + i) * 1.6 - 0.8,
						at[1] + 1.8 + CavernZones.unit(hash, 20 + i) * 1.5, at[2] + 0.5 + CavernZones.unit(hash, 30 + i) * 1.6 - 0.8,
						(float) (CavernZones.unit(hash, 40 + i) * 360.0), (float) (CavernZones.unit(hash, 50 + i) * 90.0), 0.4F);
				}
			}
		}
	}

	/** The entity tag on the frozen mobs: they can't be hurt, pushed or used (FrozenMobMixin). */
	public static final String FROZEN = "deepworld_frozen";

	/** The entity tag on the frozen skeleton: kept aiming with its bow drawn (FrozenMobMixin). */
	public static final String AIMING = "deepworld_aiming";
	/** Frozen mobs drawn standing (see {@code mob}). */
	public static final String GROUNDED = "deepworld_grounded";

	private static Mob mob(WorldGenLevel level, EntityType<? extends Mob> type, double x, double y, double z, float yaw, boolean floating) {
		return mob(level, type, x, y, z, yaw, floating, !floating, null);
	}

	/**
	 * A frozen mob. Anything about it ({@code setup}) has to be set before it's added: in worldgen the entity is saved
	 * into the chunk as it's added, so later changes are lost.
	 */
	private static Mob mob(WorldGenLevel level, EntityType<? extends Mob> type, double x, double y, double z, float yaw, boolean floating,
		boolean onGround, java.util.function.Consumer<Mob> setup) {
		Mob mob = type.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (mob == null) {
			return null;
		}
		mob.snapTo(x, y, z, yaw, 0.0F);
		mob.setYHeadRot(yaw);
		mob.setYBodyRot(yaw);
		mob.setNoAi(true);
		mob.setSilent(true);
		mob.setPermanentlyInvulnerable(true);
		mob.addTag(FROZEN);
		mob.setPersistenceRequired();
		mob.setNoGravity(floating);
		// A mob without AI never works out whether it's standing on anything, and a client that's told it isn't
		// draws it falling (a chicken flaps its wings). Set on its first tick (FrozenMobMixin), not here:
		// setOnGround looks up the block underneath through the real level, and doing that from a worldgen thread
		// deadlocks the server (the main thread waits on this chunk while this waits on the main thread).
		if (onGround) {
			mob.addTag(GROUNDED);
		}
		if (setup != null) {
			setup.accept(mob);
		}
		level.addFreshEntity(mob);
		return mob;
	}

	/**
	 * A particle hanging still, for players with the pack: an item display of a particle sprite item, always facing
	 * the viewer as particles do, {@code size} blocks across.
	 */
	private static void sprite(WorldGenLevel level, net.minecraft.world.item.Item item, double x, double y, double z, float size) {
		Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (display == null) {
			return;
		}
		display.snapTo(x, y, z, 0.0F, 0.0F);
		display.setItemStack(new ItemStack(item));
		display.setItemTransform(ItemDisplayContext.NONE);
		display.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(size, size, size), new Quaternionf()));
		display.setViewRange(0.5F);
		display.addTag(dev.deepworld.world.DeepPack.PACK_ONLY_TAG);
		level.addFreshEntity(display);
	}

	/** A block display: a cube of the given size centred on the point, turned about its upright axis. */
	private static void block(WorldGenLevel level, double x, double y, double z, BlockState state, float size, float turn) {
		block(level, x, y, z, state, size, turn, false);
	}

	/** The same, shown only to players without the pack if {@code noPackOnly} (the glass spray, standing in for particles). */
	private static void block(WorldGenLevel level, double x, double y, double z, BlockState state, float size, float turn, boolean noPackOnly) {
		Display.BlockDisplay display = EntityTypes.BLOCK_DISPLAY.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (display == null) {
			return;
		}
		display.snapTo(x, y, z, turn, 0.0F);
		display.setBlockState(state);
		display.setTransformation(new Transformation(new Vector3f(-size / 2.0F, -size / 2.0F, -size / 2.0F), new Quaternionf(),
			new Vector3f(size, size, size), new Quaternionf()));
		display.setViewRange(size < 0.5F ? 0.6F : 1.0F);
		if (noPackOnly) {
			display.addTag(dev.deepworld.world.DeepPack.NO_PACK_TAG);
		}
		level.addFreshEntity(display);
	}

	/**
	 * A face of frozen water, for players with the pack: an item display of {@code item} (a face model, facing north
	 * at yaw 0) centred on the block at the point, turned to face {@code yaw}.
	 */
	private static void face(WorldGenLevel level, net.minecraft.world.item.Item item, double x, double y, double z, float yaw) {
		Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (display == null) {
			return;
		}
		display.snapTo(x, y, z, 0.0F, 0.0F);
		display.setItemStack(new ItemStack(item));
		display.setItemTransform(ItemDisplayContext.NONE);
		display.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateY((yaw + 180.0F) * Mth.DEG_TO_RAD), new Vector3f(1.0F, 1.0F, 1.0F),
			new Quaternionf()));
		// The client turns item displays half round (ItemDisplayRenderer rotates by pi about Y), hence the + 180: without
		// it each face lands on the opposite edge of its block, inside the fall.
		// Lit by the world, as real water is (no brightness override).
		display.setViewRange(1.5F);
		display.addTag(dev.deepworld.world.DeepPack.PACK_ONLY_TAG);
		level.addFreshEntity(display);
	}

	/**
	 * Frozen water for players without the pack: a block display of light blue glass over {@code height} blocks from
	 * the block at the point up (its culling box covering all of it).
	 */
	private static void glass(WorldGenLevel level, BlockState glass, int x, int y, int z, int height) {
		Display.BlockDisplay display = EntityTypes.BLOCK_DISPLAY.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (display == null) {
			return;
		}
		display.snapTo(x, y, z, 0.0F, 0.0F);
		display.setBlockState(glass);
		display.setTransformation(new Transformation(new Vector3f(-0.001F, -0.001F, -0.001F), new Quaternionf(),
			new Vector3f(1.002F, height + 0.002F, 1.002F), new Quaternionf()));
		display.setWidth(1.0F);
		display.setHeight(height);
		display.setViewRange(1.5F);
		display.addTag(dev.deepworld.world.DeepPack.NO_PACK_TAG);
		level.addFreshEntity(display);
	}

	/** An arrow hanging in the air, pointing along {@code yaw}. */
	private static void arrow(WorldGenLevel level, double x, double y, double z, float yaw) {
		// The arrow item points up and to the right; turned -45 degrees about Z it points along +X, then turned a
		// further 90 about Y it points along the entity's yaw (away from the skeleton, at the creeper).
		item(level, new ItemStack(Items.ARROW), x, y, z, yaw + 90.0F, -45.0F, 0.9F);
	}

	private static void item(WorldGenLevel level, ItemStack stack, double x, double y, double z, float yaw, float roll, float size) {
		Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
		if (display == null) {
			return;
		}
		display.snapTo(x, y, z, yaw, 0.0F);
		display.setItemStack(stack);
		display.setItemTransform(ItemDisplayContext.FIXED);
		display.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateZ(roll * Mth.DEG_TO_RAD),
			new Vector3f(size, size, size), new Quaternionf()));
		display.setBrightnessOverride(new Brightness(12, 0));
		level.addFreshEntity(display);
	}
}
