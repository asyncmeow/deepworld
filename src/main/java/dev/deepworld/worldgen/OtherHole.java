package dev.deepworld.worldgen;

import com.mojang.math.Transformation;
import dev.deepworld.mixin.BlockDisplayAccessor;
import dev.deepworld.mixin.DisplayAccessor;
import dev.deepworld.mixin.ItemDisplayAccessor;
import dev.deepworld.world.DeepPack;
import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Other Holes (Strange zone, two beside every hole): someone else's holes. Each is a
 * chunk-wide shaft at about 38 degrees, dug by an Engine that broke down, that switches back
 * once: both of its passes cut into the players' hole wall (on opposite sides), with a flat
 * landing at the turn. The first crosses around -740 and -850, the second around -980 and
 * -1090, heading off in a different direction.
 *
 * <p>At the bottom of each: a beacon pyramid built square to the tilted shaft (half the blocks
 * the wrong metal, so it can never light), a chest of abandoned tools (the deeper one also
 * holds the log), and survey-marker signs along the shaft whose numbers don't add up. At
 * runtime: a beam from the beacon up the whole shaft, each beacon cycling through its own
 * set of broken behaviours a few seconds at a time; off-pitch beacon sounds; odd particles
 * nearby; and negative effects only inside the shafts.
 */
public final class OtherHole implements AnchorSystem.Anchored {
	private static final String ID = "other_hole";
	/** Where each shaft's first pass goes by the hole. */
	private static final int[] CROSSING_Y = {-740, -980};
	private static final double SLOPE = Math.tan(Math.toRadians(38));
	private static final int PASSES = 2;
	/** The first pass runs this far either side of the hole (along its axis) before turning. */
	private static final int HALF_PASS = 70;
	/** The last pass runs on this far past the hole, to the beacon. */
	private static final int LAST_END = 110;
	/** Pass centrelines go by this far to the side of the hole centre: their 16-wide body cuts 4 into the hole. */
	private static final double SIDE_OFFSET = 12.0;
	private static final int HALF_WIDTH = 8;
	private static final int HALF_HEIGHT = 6;
	/** The pyramid sits this far back from the end of the last pass. */
	private static final double PYRAMID_BACK = 10.0;

	private static final DyeColor[] BEAM_DYES = {DyeColor.WHITE, DyeColor.LIGHT_BLUE, DyeColor.CYAN, DyeColor.PURPLE, DyeColor.MAGENTA, DyeColor.RED};
	private static final BlockState[] BEAM_GLASS = java.util.Arrays.stream(BEAM_DYES)
		.map(color -> Blocks.STAINED_GLASS.pick(color).defaultBlockState()).toArray(BlockState[]::new);
	/** Tints for the pack beam, matching BEAM_GLASS. */
	private static final int[] BEAM_COLOURS = {0xFFFFFF, 0x9AD8FF, 0x5FF0E8, 0xB27CFF, 0xFF7CE6, 0xFF5A5A};

	/** One shaft's geometry, from the hole and the world seed. */
	public record Layout(int index, double holeX, double holeZ, double dirX, double dirZ, double sideX, double sideZ, int crossingY) {
		/** Pass direction along the axis: +1, -1. */
		static int sign(int pass) {
			return pass % 2 == 0 ? 1 : -1;
		}

		static double uStart(int pass) {
			return -sign(pass) * HALF_PASS;
		}

		static double uEnd(int pass) {
			return sign(pass) * (pass == PASSES - 1 ? LAST_END : HALF_PASS);
		}

		static double offset(int pass) {
			return SIDE_OFFSET * sign(pass);
		}

		/** Centre of the shaft (midway between floor and ceiling) in pass {@code pass}, at axis coordinate {@code u}. */
		public double y(int pass, double u) {
			return this.crossingY - SLOPE * (2.0 * pass * HALF_PASS + sign(pass) * u);
		}

		public Vec3 axis(int pass, double u) {
			double lateral = offset(pass);
			return new Vec3(this.holeX + this.sideX * lateral + this.dirX * u, this.y(pass, u), this.holeZ + this.sideZ * lateral + this.dirZ * u);
		}

		Vec3 point(double u, double lateral, double y) {
			return new Vec3(this.holeX + this.sideX * lateral + this.dirX * u, y, this.holeZ + this.sideZ * lateral + this.dirZ * u);
		}

		/** Down the last pass, as a unit vector. */
		Vec3 down() {
			int s = sign(PASSES - 1);
			return new Vec3(this.dirX * s, -SLOPE, this.dirZ * s).normalize();
		}

		/** Square to the tilted floor, pointing up out of it. */
		Vec3 floorNormal() {
			Vec3 side = new Vec3(this.sideX, 0, this.sideZ);
			Vec3 normal = side.cross(this.down());
			return normal.y < 0 ? normal.scale(-1) : normal;
		}

		/** Centre of the pyramid's base, on the floor of the last pass. */
		Vec3 pyramidBase() {
			double u = uEnd(PASSES - 1) - sign(PASSES - 1) * PYRAMID_BACK;
			Vec3 centre = this.axis(PASSES - 1, u);
			// The floor at this point is the vertical drop to the shaft's floor, then out along the normal.
			return new Vec3(centre.x, centre.y - HALF_HEIGHT, centre.z);
		}

		public BlockPos beacon() {
			return BlockPos.containing(this.pyramidBase().add(this.floorNormal().scale(2.5)));
		}

		/** Whether a pass or the landing comes within {@code across} (sideways) and {@code upDown} of a point. */
		boolean near(double x, double y, double z, double across, double upDown) {
			double rx = x - this.holeX;
			double rz = z - this.holeZ;
			double u = rx * this.dirX + rz * this.dirZ;
			double lateral = rx * this.sideX + rz * this.sideZ;
			for (int pass = 0; pass < PASSES; pass++) {
				double lo = Math.min(uStart(pass), uEnd(pass)) - HALF_WIDTH - across;
				double hi = Math.max(uStart(pass), uEnd(pass)) + HALF_WIDTH + across;
				if (u < lo || u > hi) {
					continue;
				}
				// The shaft slopes, so reaching along it reaches up and down it too.
				boolean level = Math.abs(y - this.y(pass, u)) <= HALF_HEIGHT + upDown + SLOPE * across;
				boolean landing = pass < PASSES - 1 && Math.abs(u - uEnd(pass)) <= HALF_WIDTH + across
					&& Math.abs(lateral) <= SIDE_OFFSET + HALF_WIDTH + across;
				if (level && (landing || Math.abs(lateral - offset(pass)) <= HALF_WIDTH + across)) {
					return true;
				}
			}
			return false;
		}

		/** Inside a pass or the landing. */
		boolean contains(Vec3 pos) {
			double rx = pos.x - this.holeX;
			double rz = pos.z - this.holeZ;
			double u = rx * this.dirX + rz * this.dirZ;
			double lateral = rx * this.sideX + rz * this.sideZ;
			for (int pass = 0; pass < PASSES; pass++) {
				double lo = Math.min(uStart(pass), uEnd(pass)) - 0.5;
				double hi = Math.max(uStart(pass), uEnd(pass)) + 0.5;
				if (u >= lo && u <= hi && Math.abs(lateral - offset(pass)) <= HALF_WIDTH + 0.5
					&& Math.abs(pos.y - this.y(pass, u)) <= HALF_HEIGHT + 0.5) {
					return true;
				}
				if (pass < PASSES - 1) {
					double turn = uEnd(pass);
					if (Math.abs(u - turn) <= HALF_WIDTH + 0.5 && Math.abs(lateral) <= SIDE_OFFSET + HALF_WIDTH + 0.5
						&& Math.abs(pos.y - this.y(pass, turn)) <= HALF_HEIGHT + 0.5) {
						return true;
					}
				}
			}
			return false;
		}
	}

	public static int passes() {
		return PASSES;
	}

	/** Both shafts beside a hole. The second heads off at roughly a right angle to the first. */
	public static List<Layout> layouts(ChunkPos hole, long seed) {
		double first = Hashing.unit(Hashing.hash(seed, hole.x(), 77, hole.z())) * Math.PI * 2.0;
		double second = first + Math.PI * (0.4 + 0.2 * Hashing.unit(Hashing.hash(seed, hole.x(), 78, hole.z())));
		List<Layout> layouts = new ArrayList<>();
		double[] angles = {first, second};
		for (int i = 0; i < angles.length; i++) {
			double dirX = Math.cos(angles[i]);
			double dirZ = Math.sin(angles[i]);
			layouts.add(new Layout(i, hole.getMiddleBlockX() + 0.5, hole.getMiddleBlockZ() + 0.5, dirX, dirZ, -dirZ, dirX, CROSSING_Y[i]));
		}
		return layouts;
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return CROSSING_Y[0];
	}

	@Override
	public int triggerAbove() {
		return 600;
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
		for (long packed : state.anchorPlacements(ID)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= 16 && Math.abs((pos.getZ() >> 4) - hole.z()) <= 16) {
				return true;
			}
		}
		return false;
	}

	/** Every chunk either shaft (with its landing and pyramid) passes through. */
	@Override
	public java.util.Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		java.util.Set<Long> chunks = new java.util.LinkedHashSet<>();
		for (Layout layout : layouts(hole, overworld.getSeed())) {
			for (int pass = 0; pass < PASSES; pass++) {
				double from = Layout.uStart(pass) - Layout.sign(pass) * HALF_WIDTH;
				double to = Layout.uEnd(pass) + Layout.sign(pass) * HALF_WIDTH;
				for (double u = Math.min(from, to); u <= Math.max(from, to); u += 4.0) {
					for (double w = -SIDE_OFFSET - HALF_WIDTH - 2; w <= SIDE_OFFSET + HALF_WIDTH + 2; w += 4.0) {
						Vec3 point = layout.point(u, w, 0);
						chunks.add(ChunkPos.pack((int) Math.floor(point.x) >> 4, (int) Math.floor(point.z) >> 4));
					}
				}
			}
		}
		return chunks;
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		List<Layout> layouts = layouts(hole, overworld.getSeed());
		DeepWorldState state = DeepWorldState.get(overworld);
		for (Layout layout : layouts) {
			FillManager.runUntracked(() -> {
				for (int pass = 0; pass < PASSES; pass++) {
					carvePass(shadow, layout, pass, random);
					if (pass < PASSES - 1) {
						carveLanding(shadow, layout, pass, random);
					}
				}
				buildPyramid(shadow, layout, random);
				placeSurveyMarkers(shadow, layout, random);
			});
			// Anything already copied into the overworld along it is copied again (players' changes are kept).
			for (int pass = 0; pass < PASSES; pass++) {
				Vec3 a = layout.axis(pass, Layout.uStart(pass));
				Vec3 b = layout.axis(pass, Layout.uEnd(pass));
				int reach = (int) (SIDE_OFFSET + HALF_WIDTH) + 2;
				FillManager.refill(overworld, (int) Math.min(a.x, b.x) - reach, (int) Math.min(a.y, b.y) - HALF_HEIGHT - 2,
					(int) Math.min(a.z, b.z) - reach, (int) Math.max(a.x, b.x) + reach, (int) Math.max(a.y, b.y) + HALF_HEIGHT + 2,
					(int) Math.max(a.z, b.z) + reach);
			}
			if (layout.index() > 0) {
				// The anchor system saves the first; save the rest here.
				state.addAnchorPlacement(ID, layout.beacon().asLong());
			}
		}
		return layouts.getFirst().beacon();
	}

	private static void carvePass(ServerLevel shadow, Layout layout, int pass, RandomSource random) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		double from = Layout.uStart(pass);
		double to = Layout.uEnd(pass);
		int sign = Layout.sign(pass);
		int index = 0;
		// Half-block steps so a diagonal shaft leaves no stray blocks between samples.
		for (double u = from; (to - u) * sign >= 0; u += 0.5 * sign, index++) {
			double centreY = layout.y(pass, u);
			for (double w = -HALF_WIDTH; w <= HALF_WIDTH; w += 0.5) {
				Vec3 column = layout.point(u, Layout.offset(pass) + w, centreY);
				carveColumn(shadow, pos, column, (int) Math.floor(centreY), random);
			}
			// Dead lamps along the ceiling every so often.
			if (index % 32 == 0) {
				Vec3 centre = layout.axis(pass, u);
				pos.set((int) Math.floor(centre.x), (int) Math.floor(centre.y) + HALF_HEIGHT + 1, (int) Math.floor(centre.z));
				shadow.setBlock(pos, Blocks.REDSTONE_LAMP.defaultBlockState(), 2);
			}
		}
	}

	/** The flat turn between a pass and the next, spanning both passes' widths. */
	private static void carveLanding(ServerLevel shadow, Layout layout, int pass, RandomSource random) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		double turn = Layout.uEnd(pass);
		double centreY = layout.y(pass, turn);
		for (double u = turn - HALF_WIDTH; u <= turn + HALF_WIDTH; u += 0.5) {
			for (double w = -SIDE_OFFSET - HALF_WIDTH; w <= SIDE_OFFSET + HALF_WIDTH; w += 0.5) {
				carveColumn(shadow, pos, layout.point(u, w, centreY), (int) Math.floor(centreY), random);
			}
		}
	}

	private static void carveColumn(ServerLevel shadow, BlockPos.MutableBlockPos pos, Vec3 column, int centreY, RandomSource random) {
		int x = (int) Math.floor(column.x);
		int z = (int) Math.floor(column.z);
		for (int h = -HALF_HEIGHT; h <= HALF_HEIGHT; h++) {
			pos.set(x, centreY + h, z);
			if (pos.getY() > -64 || pos.getY() < shadow.getMinY() + 8) {
				continue;
			}
			BlockState state = shadow.getBlockState(pos);
			// The floor is a rough stair of the Engine's cuts; scrap and rails left behind.
			if (h == -HALF_HEIGHT) {
				if (!state.isAir() && !state.is(Blocks.IRON_BARS) && !state.is(Blocks.RAIL) && random.nextInt(160) == 0) {
					shadow.setBlock(pos, random.nextBoolean() ? Blocks.IRON_BARS.defaultBlockState() : Blocks.RAIL.defaultBlockState(), 2);
					continue;
				}
				if (state.is(Blocks.IRON_BARS) || state.is(Blocks.RAIL)) {
					continue;
				}
			}
			if (!state.isAir()) {
				shadow.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
			}
		}
	}

	/**
	 * A 5x5 / 3x3 beacon pyramid built square to the tilted floor (so it leans with the shaft),
	 * about half of it the wrong metal, the beacon on top. A chest of tools beside it.
	 */
	private static void buildPyramid(ServerLevel shadow, Layout layout, RandomSource random) {
		Vec3 base = layout.pyramidBase();
		Vec3 along = layout.down();
		Vec3 side = new Vec3(layout.sideX(), 0, layout.sideZ());
		Vec3 normal = layout.floorNormal();
		Block[] right = {Blocks.IRON_BLOCK, Blocks.GOLD_BLOCK, Blocks.IRON_BLOCK, Blocks.DIAMOND_BLOCK};
		Block[] wrong = {Blocks.RAW_IRON_BLOCK, Blocks.COPPER_BLOCK.asList().get(0), Blocks.COPPER_BLOCK.asList().get(2),
			Blocks.RAW_GOLD_BLOCK, Blocks.RAW_COPPER_BLOCK};
		Map<BlockPos, BlockState> blocks = new HashMap<>();
		for (int layer = 0; layer < 2; layer++) {
			int half = 2 - layer;
			// Half-block sampling so the tilted layers come out solid.
			for (double a = -half - 0.5; a <= half + 0.5; a += 0.5) {
				for (double w = -half - 0.5; w <= half + 0.5; w += 0.5) {
					for (double n = 0.0; n < 1.0; n += 0.5) {
						Vec3 point = base.add(along.scale(a)).add(side.scale(w)).add(normal.scale(layer + n));
						BlockPos pos = BlockPos.containing(point);
						if (!blocks.containsKey(pos)) {
							int cell = Math.floorMod((int) Math.floor(a + half + 0.5) * 7 + (int) Math.floor(w + half + 0.5) * 3 + layer, 5);
							boolean bad = cell < 2 || random.nextInt(4) == 0;
							Block block = bad ? wrong[random.nextInt(wrong.length)] : right[random.nextInt(right.length)];
							blocks.put(pos, block.defaultBlockState());
						}
					}
				}
			}
		}
		blocks.forEach((pos, state) -> shadow.setBlock(pos, state, 2));
		BlockPos beacon = layout.beacon();
		shadow.setBlock(beacon, Blocks.BEACON.defaultBlockState(), 2);
		// Something solid under the beacon, whatever the rounding did.
		if (!shadow.getBlockState(beacon.below()).isSolid()) {
			shadow.setBlock(beacon.below(), Blocks.IRON_BLOCK.defaultBlockState(), 2);
		}

		// Abandoned tools (and in the deeper one, the log), on the floor beside the pyramid.
		BlockPos chestPos = BlockPos.containing(base.add(side.scale(5.0)).add(normal.scale(0.5)));
		while (!shadow.getBlockState(chestPos.below()).isSolid() && chestPos.getY() > shadow.getMinY() + 8) {
			chestPos = chestPos.below();
		}
		shadow.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 2);
		if (shadow.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
			ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
			pickaxe.setDamageValue(pickaxe.getMaxDamage() - 3);
			ItemStack shovel = new ItemStack(Items.IRON_SHOVEL);
			shovel.setDamageValue(shovel.getMaxDamage() - 1);
			chest.setItem(0, pickaxe);
			chest.setItem(4, shovel);
			chest.setItem(9, new ItemStack(Items.TORCH, 3));
			chest.setItem(22, new ItemStack(Items.REDSTONE, 7));
			if (layout.index() == 1) {
				chest.setItem(13, dev.deepworld.world.DeepBooks.load(shadow.getServer(), "other_hole_log"));
			}
		}
	}

	/** Lines for survey-marker signs: station numbers out of order, bearings into rock, depths that don't match. */
	private static final String[][] SURVEY_LINES = {
		{"SURVEY MK %d", "STN %d of %d", "BRG %d°", "LEVEL"},
		{"STATION %d", "DEPTH +%d", "(CHECKED)", "do not dig"},
		{"MARK %d", "SURFACE %dm", "BRG %d°", "--------"},
		{"STN %d", "SEE STN %d", "RETURN", "BRG %d°"},
		{"DATUM", "%d", "%d", "%d"},
	};

	/** A few standing signs along the floor of each shaft, facing up it, with survey notes that don't add up. */
	private static void placeSurveyMarkers(ServerLevel shadow, Layout layout, RandomSource random) {
		int count = 3 + random.nextInt(2);
		for (int i = 0; i < count; i++) {
			int pass = random.nextInt(PASSES);
			double from = Layout.uStart(pass);
			double to = Layout.uEnd(pass);
			double u = from + (to - from) * (0.15 + 0.7 * random.nextDouble());
			double w = Layout.offset(pass) + (random.nextBoolean() ? 1 : -1) * (HALF_WIDTH - 2);
			double floorY = layout.y(pass, u) - HALF_HEIGHT;
			BlockPos pos = BlockPos.containing(layout.point(u, w, floorY));
			// Settle onto the floor.
			for (int step = 0; step < 3 && shadow.getBlockState(pos.below()).isAir(); step++) {
				pos = pos.below();
			}
			if (!shadow.getBlockState(pos).isAir() || !shadow.getBlockState(pos.below()).isSolid()) {
				continue;
			}
			// Facing up the shaft (towards someone coming down).
			int s = Layout.sign(pass);
			float yaw = (float) Math.toDegrees(Math.atan2(-layout.dirX() * -s, layout.dirZ() * -s));
			BlockState sign = Blocks.SPRUCE_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, Mth.floor(yaw * 16.0F / 360.0F + 0.5F) & 15);
			shadow.setBlock(pos, sign, 2);
			if (shadow.getBlockEntity(pos) instanceof SignBlockEntity entity) {
				String[] template = SURVEY_LINES[random.nextInt(SURVEY_LINES.length)];
				List<Component> lines = new ArrayList<>();
				for (String line : template) {
					lines.add(Component.literal(String.format(line, 1 + random.nextInt(40), random.nextInt(400), random.nextInt(360))));
				}
				entity.setText(new SignText(lines, lines, DyeColor.BLACK, false), SignTextSlot.FRONT);
				entity.setWaxed(true);
				entity.setChanged();
			}
		}
	}

	// Runtime effects -------------------------------------------------------------------------

	private static final String OLD_BEAM_TAG = "deepworld_other_hole_beam";
	private static final String BEAM_TAG = "deepworld_ohbeam_";
	private static final String PACK_BEAM_TAG = "deepworld_ohmodel_";
	private static final Identifier BEAM_MODEL = dev.deepworld.DeepWorld.id("beacon_beam");
	/** Players this close to any part of a beam's path keep it going. */
	private static final double BEAM_ACTIVE_DISTANCE = 192.0;
	/** Beam pieces are at most this long, so one is always near enough to a player to be sent to them. */
	private static final double BEAM_PIECE = 16.0;

	/** Ways a broken beacon's beam misbehaves. Each beacon cycles through its own selection. */
	private enum Mode {
		/** Colours flicker, brightness jumps. */
		FLICKER,
		/** On and off in irregular bursts. */
		STUTTER,
		/** Slowly swelling and shrinking. */
		PULSE,
		/** Pieces missing here and there, the gaps moving. */
		BROKEN,
		/** A band of colour crawling up the beam. */
		CRAWL,
		/** Almost out: thin, dim, steady. */
		DIM,
		/** Almost working: steady white. Then not. */
		STEADY
	}

	private static final Map<Long, Layout> LAYOUTS = new HashMap<>();
	private static final Map<BlockPos, List<Vec3[]>> SEGMENTS = new HashMap<>();
	/** No part of the beam is further than this from the beacon. */
	private static final double BEAM_LONGEST = 400.0;
	private static final Map<String, UUID> DISPLAY_IDS = new HashMap<>();

	public static void tickEffects(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD || level.getGameTime() % 4L != 0L) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		List<Long> placements = state.anchorPlacements(ID);
		if (placements.isEmpty() || !state.isRevealed()) {
			return;
		}
		if (level.getGameTime() % 200L == 0L) {
			removeOldBeams(level);
		}
		for (long packed : placements) {
			Layout layout = LAYOUTS.computeIfAbsent(packed, key -> layoutFor(state, BlockPos.of(key), level.getSeed()));
			if (layout != null) {
				tickBeacon(level, layout);
			}
		}
	}

	/** Whether a point is inside one of the shafts built so far. */
	static boolean isInside(ServerLevel level, Vec3 pos) {
		DeepWorldState state = DeepWorldState.get(level);
		for (long packed : state.anchorPlacements(ID)) {
			Layout layout = LAYOUTS.computeIfAbsent(packed, key -> layoutFor(state, BlockPos.of(key), level.getSeed()));
			if (layout != null && layout.contains(pos)) {
				return true;
			}
		}
		return false;
	}

	private static void tickBeacon(ServerLevel level, Layout layout) {
		BlockPos beacon = layout.beacon();
		Vec3 beaconCentre = Vec3.atCenterOf(beacon);
		double nearestDistance = Double.MAX_VALUE;
		for (ServerPlayer player : level.players()) {
			double distance = player.position().distanceTo(beaconCentre);
			nearestDistance = Math.min(nearestDistance, distance);
			// Negative effects only inside the shafts; odd particles in a wider radius of the beacon.
			if (layout.contains(player.position())) {
				player.addEffect(new MobEffectInstance(MobEffects.MINING_FATIGUE, 60, 0, true, false));
				if (level.getRandom().nextInt(60) == 0) {
					player.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 50, 0, true, false));
				}
			} else if (distance < 64 && level.getRandom().nextInt(6) == 0) {
				level.sendParticles(player, ParticleTypes.ENCHANT, false, false,
					player.getX(), player.getY() + 1.2, player.getZ(), 4, 1.2, 0.8, 1.2, 0.4);
			}
		}
		if (nearestDistance > BEAM_ACTIVE_DISTANCE + BEAM_LONGEST) {
			return;
		}
		List<Vec3[]> segments = SEGMENTS.computeIfAbsent(layout.beacon(), key -> beamSegments(layout));
		double pathDistance = Double.MAX_VALUE;
		for (ServerPlayer player : level.players()) {
			for (Vec3[] segment : segments) {
				pathDistance = Math.min(pathDistance, player.position().distanceTo(segment[0].add(segment[1]).scale(0.5)));
			}
		}
		if (pathDistance > BEAM_ACTIVE_DISTANCE) {
			return;
		}

		long time = level.getGameTime();
		Mode mode = modeAt(layout, time);
		RandomSource random = level.getRandom();
		double closeness = Math.clamp(1.0 - nearestDistance / 160.0, 0.0, 1.0);
		int baseColour = random.nextDouble() < 0.1 + 0.3 * closeness ? random.nextInt(BEAM_DYES.length) : 0;
		for (int i = 0; i < segments.size(); i++) {
			Look look = look(mode, layout, i, segments.size(), time, random, closeness, baseColour);
			Display.BlockDisplay glass = blockBeam(level, layout, segments.get(i), i);
			if (glass != null) {
				((BlockDisplayAccessor) glass).deepworld$setBlockState(BEAM_GLASS[look.colour()]);
				((DisplayAccessor) glass).deepworld$setBrightnessOverride(new Brightness(look.light(), look.light()));
				((DisplayAccessor) glass).deepworld$setTransformation(beamTransformation(segments.get(i), look.width()));
				((DisplayAccessor) glass).deepworld$setInterpolationDelay(0);
				((DisplayAccessor) glass).deepworld$setInterpolationDuration(3);
			}
			Display.ItemDisplay model = modelBeam(level, layout, segments.get(i), i);
			if (model != null) {
				((ItemDisplayAccessor) model).deepworld$setItemStack(beamItem(BEAM_COLOURS[look.colour()]));
				int light = Math.max(look.light(), look.width() > 0.01F ? 6 : 0);
				((DisplayAccessor) model).deepworld$setBrightnessOverride(new Brightness(light, light));
				((DisplayAccessor) model).deepworld$setTransformation(modelTransformation(segments.get(i), look.width() * 2.2F));
				((DisplayAccessor) model).deepworld$setInterpolationDelay(0);
				((DisplayAccessor) model).deepworld$setInterpolationDuration(3);
			}
		}
		if (random.nextInt(20) == 0 && level.isLoaded(beacon)) {
			float pitch = mode == Mode.STEADY ? 0.9F : 0.5F + random.nextFloat() * 0.15F;
			level.playSound(null, beacon, SoundEvents.BEACON_AMBIENT, SoundSource.BLOCKS, 1.0F, pitch);
		}
		if (mode == Mode.STUTTER && random.nextInt(12) == 0 && level.isLoaded(beacon)) {
			level.playSound(null, beacon, SoundEvents.BEACON_DEACTIVATE, SoundSource.BLOCKS, 0.6F, 0.6F + random.nextFloat() * 0.3F);
		}
	}

	/** This beacon's modes: 4 of the 7, in its own order, each for 3 to 6 seconds. */
	private static Mode modeAt(Layout layout, long time) {
		long seed = Hashing.hash(0x0BEAC04L, (int) layout.holeX(), layout.index(), (int) layout.holeZ());
		List<Mode> mine = new ArrayList<>(List.of(Mode.values()));
		RandomSource pick = RandomSource.create(seed);
		while (mine.size() > 4) {
			mine.remove(pick.nextInt(mine.size()));
		}
		// 6-second slots, each split at 3 to 6 seconds into two modes.
		long slot = time / 120L;
		long into = time % 120L;
		long split = 60L + Math.floorMod(Hashing.hash(seed, (int) slot, 0, 0), 61L);
		int part = into < split ? 0 : 1;
		return mine.get(Math.floorMod(Hashing.hash(seed, (int) slot, part, 1), mine.size()));
	}

	private record Look(int colour, int light, float width) {
	}

	private static Look look(Mode mode, Layout layout, int piece, int pieces, long time, RandomSource random, double closeness, int baseColour) {
		float base = 0.35F + 0.25F * (float) closeness;
		switch (mode) {
			case FLICKER -> {
				int colour = random.nextDouble() < 0.4 + 0.4 * closeness ? random.nextInt(BEAM_DYES.length) : baseColour;
				return new Look(colour, Math.clamp((int) Math.round(15 - random.nextDouble() * 12), 0, 15), base * (0.7F + random.nextFloat() * 0.6F));
			}
			case STUTTER -> {
				boolean on = Hashing.unit(Hashing.hash(layout.index(), (int) (time / 6), 3, 0)) < 0.55;
				return new Look(baseColour, on ? 15 : 0, on ? base : 0.0F);
			}
			case PULSE -> {
				float phase = (float) Math.sin(time / 12.0);
				return new Look(baseColour, 10 + Math.round(5 * phase), base * (0.6F + 0.4F * phase));
			}
			case BROKEN -> {
				boolean gap = Hashing.unit(Hashing.hash(layout.index(), piece, (int) (time / 10), 7)) < 0.3;
				return new Look(baseColour, gap ? 0 : 13, gap ? 0.0F : base);
			}
			case CRAWL -> {
				int band = (int) ((time / 2) % (pieces + 8));
				boolean lit = piece >= band - 4 && piece <= band;
				return new Look(lit ? 4 : baseColour, lit ? 15 : 7, lit ? base * 1.4F : base * 0.8F);
			}
			case DIM -> {
				return new Look(1, 3, base * 0.4F);
			}
			default -> {
				return new Look(0, 15, base);
			}
		}
	}

	private static Layout layoutFor(DeepWorldState state, BlockPos beacon, long seed) {
		for (long key : state.holeChunkKeys()) {
			for (Layout layout : layouts(ChunkPos.unpack(key), seed)) {
				if (layout.beacon().equals(beacon)) {
					return layout;
				}
			}
		}
		// Placed beside a player rather than a hole: search chunks around the beacon.
		ChunkPos around = ChunkPos.containing(beacon);
		for (int dx = -20; dx <= 20; dx++) {
			for (int dz = -20; dz <= 20; dz++) {
				for (Layout layout : layouts(new ChunkPos(around.x() + dx, around.z() + dz), seed)) {
					if (layout.beacon().equals(beacon)) {
						return layout;
					}
				}
			}
		}
		return null;
	}

	/**
	 * The beam's path from the beacon up the last pass, across the landing and up the first pass,
	 * cut into short pieces: {from, to} pairs, lowest first. Each piece is its own display entity,
	 * positioned at its own start, so clients get the pieces near them wherever they are.
	 */
	private static List<Vec3[]> beamSegments(Layout layout) {
		double yOff = -HALF_HEIGHT + 2.5;
		List<Vec3> points = new ArrayList<>();
		points.add(Vec3.atCenterOf(layout.beacon()).add(0, 0.5, 0));
		for (int pass = PASSES - 1; pass >= 0; pass--) {
			points.add(layout.axis(pass, Layout.uStart(pass)).add(0, yOff, 0));
			if (pass > 0) {
				points.add(layout.axis(pass - 1, Layout.uEnd(pass - 1)).add(0, yOff, 0));
			}
		}
		List<Vec3[]> segments = new ArrayList<>();
		for (int i = 0; i + 1 < points.size(); i++) {
			Vec3 a = points.get(i);
			Vec3 b = points.get(i + 1);
			int pieces = Math.max(1, (int) Math.ceil(a.distanceTo(b) / BEAM_PIECE));
			for (int p = 0; p < pieces; p++) {
				segments.add(new Vec3[]{a.lerp(b, (double) p / pieces), a.lerp(b, (double) (p + 1) / pieces)});
			}
		}
		return segments;
	}

	private static ItemStack beamItem(int colour) {
		ItemStack stack = new ItemStack(Items.GLASS);
		stack.set(DataComponents.ITEM_MODEL, BEAM_MODEL);
		stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(), List.of(), List.of(), List.of(colour)));
		return stack;
	}

	/** Vanilla fallback piece (stained glass), for players without the pack. */
	private static Display.BlockDisplay blockBeam(ServerLevel level, Layout layout, Vec3[] segment, int index) {
		String tag = BEAM_TAG + layout.index() + "_" + index;
		if (cached(level, layout, tag) instanceof Display.BlockDisplay existing) {
			return existing;
		}
		Vec3 from = segment[0];
		if (!level.isLoaded(BlockPos.containing(from))) {
			return null;
		}
		Display.BlockDisplay found = find(level, Display.BlockDisplay.class, from, tag);
		if (found == null) {
			found = EntityTypes.BLOCK_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
			if (found == null) {
				return null;
			}
			found.snapTo(from.x, from.y, from.z, 0.0F, 0.0F);
			found.addTag(tag);
			found.addTag(DeepPack.NO_PACK_TAG);
			found.addTag(DeepPack.VISUAL_TAG);
			((BlockDisplayAccessor) found).deepworld$setBlockState(BEAM_GLASS[0]);
			((DisplayAccessor) found).deepworld$setViewRange(8.0F);
			((DisplayAccessor) found).deepworld$setTransformation(beamTransformation(segment, 0.35F));
			level.addFreshEntity(found);
		}
		DISPLAY_IDS.put(displayKey(layout, tag), found.getUUID());
		return found;
	}

	/** Resource-pack piece (the beam model), for players with the pack. */
	private static Display.ItemDisplay modelBeam(ServerLevel level, Layout layout, Vec3[] segment, int index) {
		String tag = PACK_BEAM_TAG + layout.index() + "_" + index;
		if (cached(level, layout, tag) instanceof Display.ItemDisplay existing) {
			return existing;
		}
		Vec3 from = segment[0];
		if (!level.isLoaded(BlockPos.containing(from))) {
			return null;
		}
		Display.ItemDisplay found = find(level, Display.ItemDisplay.class, from, tag);
		if (found == null) {
			found = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
			if (found == null) {
				return null;
			}
			found.snapTo(from.x, from.y, from.z, 0.0F, 0.0F);
			found.addTag(tag);
			found.addTag(DeepPack.PACK_ONLY_TAG);
			found.addTag(DeepPack.VISUAL_TAG);
			((ItemDisplayAccessor) found).deepworld$setItemStack(beamItem(0xFFFFFF));
			((DisplayAccessor) found).deepworld$setViewRange(8.0F);
			((DisplayAccessor) found).deepworld$setTransformation(modelTransformation(segment, 0.8F));
			level.addFreshEntity(found);
		}
		DISPLAY_IDS.put(displayKey(layout, tag), found.getUUID());
		return found;
	}

	/** Each hole has its own: the tags alone are the same at all of them. */
	private static String displayKey(Layout layout, String tag) {
		return layout.beacon().asLong() + tag;
	}

	private static Entity cached(ServerLevel level, Layout layout, String tag) {
		UUID id = DISPLAY_IDS.get(displayKey(layout, tag));
		if (id == null) {
			return null;
		}
		Entity entity = level.getEntity(id);
		return entity != null && !entity.isRemoved() ? entity : null;
	}

	private static <T extends Display> T find(ServerLevel level, Class<T> type, Vec3 at, String tag) {
		List<T> found = level.getEntitiesOfClass(type, new AABB(at, at).inflate(2), display -> display.entityTags().contains(tag));
		return found.isEmpty() ? null : found.getFirst();
	}

	/** Removes beam displays from earlier versions. */
	private static void removeOldBeams(ServerLevel level) {
		List<Entity> old = new ArrayList<>();
		for (Entity entity : level.getAllEntities()) {
			for (String tag : entity.entityTags()) {
				if (tag.startsWith(OLD_BEAM_TAG)) {
					old.add(entity);
					break;
				}
			}
		}
		old.forEach(Entity::discard);
	}

	/** A thin column from the segment's start (the entity's position) to its end. */
	private static Transformation beamTransformation(Vec3[] segment, float width) {
		Vec3 delta = segment[1].subtract(segment[0]);
		Vector3f direction = new Vector3f((float) delta.x, (float) delta.y, (float) delta.z);
		float length = direction.length();
		Quaternionf rotation = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), direction.normalize());
		return new Transformation(new Vector3f(-width / 2, 0, -width / 2), rotation, new Vector3f(width, length, width), null);
	}

	/** The beam model (centred on the entity, one block tall) stretched from the segment's start to its end. */
	private static Transformation modelTransformation(Vec3[] segment, float width) {
		Vec3 delta = segment[1].subtract(segment[0]);
		Vector3f direction = new Vector3f((float) delta.x, (float) delta.y, (float) delta.z);
		float length = direction.length();
		Vector3f unit = new Vector3f(direction).normalize();
		Quaternionf rotation = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), unit);
		Vector3f middle = new Vector3f(unit).mul(length / 2.0F);
		return new Transformation(middle, rotation, new Vector3f(width, length, width), null);
	}
}
