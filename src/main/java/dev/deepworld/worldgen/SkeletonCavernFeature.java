package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code deepworld:skeleton_cavern}: the open cavern of fossils beside each scale field ({@link CavernZones#SKELETONS}).
 * Once per chunk, first of all features: hollows the chunk's part of each zone down to a floor of mud, dripstone and
 * calcite, with gentle rises and dips, silt banked against the walls and the big skeletons, and shallow dry channels (level
 * with the scale field's floor where it opens into it; {@link #floorY}), lights the ceiling, and lays the chunk's part of its
 * skeletons: one huge one across the middle, one reaching through the opening, and smaller ones round them. Everything is a
 * function of position, so each chunk builds its own part and a skeleton can be any size.
 */
public record SkeletonCavernFeature() implements Feature {
	public static final MapCodec<SkeletonCavernFeature> CODEC = MapCodec.unit(SkeletonCavernFeature::new);
	/** The smaller skeletons: tries, and how many blocks of clear floor each keeps round it. */
	private static final int TRIES = 60;
	private static final int MOST = 9;
	private static final double APART = 3.0;
	/** Water and lava are walled off out to this zone distance. */
	static final double SEALED = 1.08;

	/** A skeleton: its middle, the way it faces (radians), its length from tail to snout, and its own random seed. */
	record Skeleton(double x, double z, double angle, double length, long hash) {
		double reach() {
			return this.length * 0.5 + 3.0;
		}
	}

	/** The height the bones lie at. */
	private interface Ground {
		double at(double x, double z);
	}

	private interface Setter {
		void set(int x, int y, int z, BlockState state);
	}

	@Override
	public MapCodec<SkeletonCavernFeature> codec() {
		return CODEC;
	}

	/** Whether a column where the two caverns meet is this one's: whichever's middle it's nearer, for their sizes, with a ragged line between. */
	static boolean owns(CavernZones.Zone zone, CavernZones.Zone field, int x, int z) {
		double here = ScaleFieldsFeature.across(zone, x, z);
		if (here > 1.15) {
			return false;
		}
		return here + (ShardZones.wobble(x, zone.cy(), z)) * 0.06 < ScaleFieldsFeature.across(field, x, z);
	}

	/** How far the floor rises and dips, how deep the channels are, and how high silt lies against the walls and round bones. */
	private static final double ROLL = 6.5;
	private static final double CHANNEL = 2.6;
	private static final double BANK = 5.0;
	private static final double SILT = 1.6;

	/** The top of the floor in a column, before rounding, without the silt round the skeletons. */
	private static double bed(CavernZones.Zone zone, CavernZones.Zone field, double x, double z) {
		// Broad noise: the walls' own, stretched to about 40 blocks, with a little at half that.
		double broad = noise(zone, x / 3.4, z / 3.4, 300);
		double fine = noise(zone, x / 1.5, z / 1.5, 700);
		double height = broad * ROLL + fine * 1.3;
		// Channels wander where another noise crosses zero.
		double bed = Math.abs(noise(zone, x / 3.8, z / 3.8, 1100));
		if (bed < 0.13) {
			height -= CHANNEL * smooth(1.0 - bed / 0.13);
		}
		double dx = (x - zone.cx()) / zone.rx();
		double dz = (z - zone.cz()) / zone.rz();
		double here = Math.sqrt(dx * dx + dz * dz);
		height += BANK * smooth(Math.clamp((here - 0.62) / 0.28, 0.0, 1.0));
		if (field != null) {
			// Down to the scale field's level where the two meet.
			double fx = (x - field.cx()) / field.rx();
			double fz = (z - field.cz()) / field.rz();
			height *= smooth(Math.clamp((Math.sqrt(fx * fx + fz * fz) - here - 0.02) / 0.4, 0.0, 1.0));
		}
		return ScaleFieldsFeature.floorY(zone) + height;
	}

	/** Noise in -1..1 at a fractional position, smooth between whole blocks. */
	private static double noise(CavernZones.Zone zone, double x, double z, int layer) {
		int x0 = (int) Math.floor(x);
		int z0 = (int) Math.floor(z);
		double fx = x - x0;
		double fz = z - z0;
		int y = zone.cy() + layer;
		return Mth.lerp2(fx, fz, ShardZones.wobble(x0, y, z0), ShardZones.wobble(x0 + 1, y, z0), ShardZones.wobble(x0, y, z0 + 1), ShardZones.wobble(x0 + 1, y, z0 + 1));
	}

	/** The top block of the floor in a column. */
	static int floorY(CavernZones.Zone zone, CavernZones.Zone field, int x, int z) {
		return floorY(zone, field, skeletons(zone, field), x, z);
	}

	private static int floorY(CavernZones.Zone zone, CavernZones.Zone field, List<Skeleton> skeletons, int x, int z) {
		double height = bed(zone, field, x + 0.5, z + 0.5);
		double silt = 0.0;
		for (Skeleton skeleton : skeletons) {
			if (skeleton.length < 24.0) {
				continue;
			}
			// How far from its line, for its width.
			double dx = x + 0.5 - skeleton.x;
			double dz = z + 0.5 - skeleton.z;
			double along = Math.clamp(dx * Math.cos(skeleton.angle) + dz * Math.sin(skeleton.angle), -skeleton.length * 0.4, skeleton.length * 0.4);
			double off = Math.hypot(dx - Math.cos(skeleton.angle) * along, dz - Math.sin(skeleton.angle) * along) / (width(skeleton.length) * 1.7);
			if (off < 1.0) {
				silt = Math.max(silt, SILT * smooth(1.0 - off));
			}
		}
		if (field != null && silt > 0.0) {
			silt *= smooth(Math.clamp((ScaleFieldsFeature.across(field, x, z) - ScaleFieldsFeature.across(zone, x, z)) / 0.3, 0.0, 1.0));
		}
		return (int) Math.round(height + silt);
	}

	private static CavernZones.Zone host(CavernZones.Zone zone) {
		for (CavernZones.Zone field : CavernZones.SCALE_FIELDS.near(zone.cx() - zone.rx() - 10, zone.minY(), zone.cz() - zone.rz() - 10,
			zone.cx() + zone.rx() + 10, zone.maxY(), zone.cz() + zone.rz() + 10)) {
			if (zone.equals(CavernZones.SKELETONS.beside(field))) {
				return field;
			}
		}
		return null;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int maxX = minX + 15;
		int maxZ = minZ + 15;
		List<CavernZones.Zone> zones = CavernZones.SKELETONS.near(minX, level.getMinY(), minZ, maxX, level.getMaxY(), maxZ);
		if (zones.isEmpty()) {
			return false;
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState air = Blocks.AIR.defaultBlockState();
		for (CavernZones.Zone zone : zones) {
			CavernZones.Zone field = host(zone);
			List<Skeleton> skeletons = skeletons(zone, field);
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					if (field != null && !owns(zone, field, x, z)) {
						continue;
					}
					int floor = floorY(zone, field, skeletons, x, z);
					boolean any = false;
					int top = Integer.MIN_VALUE;
					for (int y = Math.max(zone.minY(), level.getMinY() + 1); y <= Math.max(zone.maxY(), field == null ? 0 : field.maxY()); y++) {
						// The scale field's own open space on this side of the line is this cavern's to hollow too.
						if (zone.distance(x, y, z) < 1.0 || field != null && field.distance(x, y, z) < 1.0) {
							level.setBlock(pos.set(x, y, z), y <= floor ? ground(zone, x, y, z, floor) : air, 2);
							any = true;
							top = y;
						}
					}
					if (!any) {
						continue;
					}
					if (zone.distance(x, floor + 1, z) < 1.0) {
						for (int y = floor; y > floor - 3; y--) {
							if (!level.getBlockState(pos.set(x, y, z)).isSolid()) {
								level.setBlock(pos, ground(zone, x, y, z, floor), 2);
							}
						}
					}
					if (top > floor + 3) {
						ceiling(level, zone, x, top, z, pos);
					}
				}
			}
			seal(level, zone, minX, minZ, maxX, maxZ, pos);
			lay(level, zone, field, minX, minZ, maxX, maxZ);
		}
		return true;
	}

	/** Rock in place of water or lava just behind the walls and roof, which would run in. */
	private static void seal(WorldGenLevel level, CavernZones.Zone zone, int minX, int minZ, int maxX, int maxZ, BlockPos.MutableBlockPos pos) {
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				for (int y = zone.minY() - 3; y <= zone.maxY() + 3; y++) {
					double distance = zone.distance(x, y, z);
					if (distance >= 1.0 && distance < SEALED && !level.getFluidState(pos.set(x, y, z)).isEmpty()) {
						level.setBlock(pos, Blocks.DEEPSLATE.defaultBlockState(), 2);
					}
				}
			}
		}
	}

	/** Lays the chunk's part of the skeletons. The scale field calls this too, for the one with its head in there. */
	static void lay(WorldGenLevel level, CavernZones.Zone zone, CavernZones.Zone field, int minX, int minZ, int maxX, int maxZ) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (Skeleton skeleton : skeletons(zone, field)) {
			double reach = skeleton.reach();
			if (skeleton.x() + reach < minX || skeleton.x() - reach > maxX + 1 || skeleton.z() + reach < minZ || skeleton.z() - reach > maxZ + 1) {
				continue;
			}
			// Some of the smaller ones have half sunk into it.
			double sunk = skeleton.length < 30.0 && CavernZones.unit(skeleton.hash, 9) < 0.4 ? width(skeleton.length) * 0.55 : 0.0;
			build(skeleton, (x, z) -> bed(zone, field, x, z) + 1.0 - sunk, (x, y, z, state) -> {
				if (x < minX || x > maxX || z < minZ || z > maxZ) {
					return;
				}
				BlockState there = level.getBlockState(pos.set(x, y, z));
				if (state.isAir() ? there.is(Blocks.BONE_BLOCK) : !there.is(Blocks.BEDROCK) && there.getFluidState().isEmpty()) {
					level.setBlock(pos, state, 2);
				}
			});
		}
	}

	private static BlockState ground(CavernZones.Zone zone, int x, int y, int z, int floor) {
		double roll = Hashing.unit(Hashing.hash(zone.hash() ^ 0x6B0D, x, y, z));
		if (y < floor - 2) {
			return (roll < 0.6 ? Blocks.DEEPSLATE : Blocks.TUFF).defaultBlockState();
		}
		// Bands of colour across the floor, like old river mud.
		double band = ShardZones.wobble(x * 2 / 3, zone.cy() + 40, z * 2 / 3) + (roll - 0.5) * 0.35;
		Block block = band < -0.35 ? Blocks.CALCITE : band < -0.05 ? Blocks.DRIPSTONE_BLOCK : band < 0.4 ? Blocks.PACKED_MUD : Blocks.COARSE_DIRT;
		return (roll > 0.985 && y == floor ? Blocks.BONE_BLOCK : block).defaultBlockState();
	}

	/** Amber froglights set into the ceiling, and dripstone hanging from it. */
	private static void ceiling(WorldGenLevel level, CavernZones.Zone zone, int x, int top, int z, BlockPos.MutableBlockPos pos) {
		if (!level.getBlockState(pos.set(x, top + 1, z)).isSolid()) {
			return;
		}
		double roll = Hashing.unit(Hashing.hash(zone.hash() ^ 0xCE12, x, 0, z));
		if (roll < 0.014) {
			level.setBlock(pos, Blocks.OCHRE_FROGLIGHT.defaultBlockState(), 2);
		} else if (roll < 0.05) {
			level.setBlock(pos, Blocks.DRIPSTONE_BLOCK.defaultBlockState(), 2);
			boolean two = roll < 0.03;
			BlockState down = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION, Direction.DOWN);
			if (two) {
				level.setBlock(pos.set(x, top, z), down.setValue(SpeleothemBlock.THICKNESS, SpeleothemThickness.FRUSTUM), 2);
			}
			level.setBlock(pos.set(x, two ? top - 1 : top, z), down.setValue(SpeleothemBlock.THICKNESS, SpeleothemThickness.TIP), 2);
		}
	}

	/** The cavern's skeletons: the same list for every chunk. */
	static List<Skeleton> skeletons(CavernZones.Zone zone, CavernZones.Zone field) {
		List<Skeleton> result = new ArrayList<>();
		double radius = zone.rx() * 0.8;
		// The opening's side, from the middle.
		double way = field == null ? 0.0 : Math.atan2(field.cz() - zone.cz(), field.cx() - zone.cx());
		long hash = zone.hash() ^ 0x5CE1;
		// The huge one: across the cavern, side on to the opening, a little beyond the middle.
		double length = radius * (0.95 + CavernZones.unit(hash, 1) * 0.15);
		double turn = (CavernZones.unit(hash, 2) - 0.5) * 0.5 + (CavernZones.unit(hash, 3) < 0.5 ? Math.PI : 0.0);
		result.add(new Skeleton(zone.cx() - Math.cos(way) * radius * 0.25, zone.cz() - Math.sin(way) * radius * 0.25, way + Math.PI / 2.0 + turn,
			length, Hashing.hash(hash, 0, 1, 0)));
		// One lying through the opening, its head in the scale field.
		if (field != null) {
			double aside = (CavernZones.unit(hash, 4) < 0.5 ? -1.0 : 1.0) * (10.0 + CavernZones.unit(hash, 5) * 8.0);
			double out = radius * 0.95;
			result.add(new Skeleton(zone.cx() + Math.cos(way) * out - Math.sin(way) * aside, zone.cz() + Math.sin(way) * out + Math.cos(way) * aside,
				way + (CavernZones.unit(hash, 6) - 0.5) * 0.5, 34.0 + CavernZones.unit(hash, 7) * 8.0, Hashing.hash(hash, 0, 2, 0)));
		}
		for (int i = 0; i < TRIES && result.size() < MOST; i++) {
			long own = Hashing.hash(hash, i, 3, 0);
			double angle = CavernZones.unit(own, 1) * Math.PI * 2.0;
			double out = Math.sqrt(CavernZones.unit(own, 2)) * radius;
			// Mostly small, now and then a big one.
			double size = CavernZones.unit(own, 3);
			Skeleton next = new Skeleton(zone.cx() + Math.cos(angle) * out, zone.cz() + Math.sin(angle) * out,
				CavernZones.unit(own, 4) * Math.PI * 2.0, 14.0 + size * size * 26.0, own);
			if (out + next.length * 0.35 < radius && result.stream().allMatch(other -> apart(next, other))) {
				result.add(next);
			}
		}
		return result;
	}

	/** Whether two skeletons, as thick lines, keep clear of each other. */
	private static boolean apart(Skeleton a, Skeleton b) {
		double room = width(a.length) + width(b.length) + APART;
		for (double s = -0.5; s <= 0.5; s += 0.1) {
			double ax = a.x + Math.cos(a.angle) * a.length * s;
			double az = a.z + Math.sin(a.angle) * a.length * s;
			for (double t = -0.5; t <= 0.5; t += 0.1) {
				if (Math.hypot(ax - b.x - Math.cos(b.angle) * b.length * t, az - b.z - Math.sin(b.angle) * b.length * t) < room) {
					return false;
				}
			}
		}
		return true;
	}

	/** How far the ribs spread to each side, and (a little more) how high the back is. */
	private static double width(double length) {
		return Math.max(2.5, length * 0.15);
	}

	/**
	 * One skeleton lying on the floor: a spine from the tail on the ground up over the ribcage and down the neck, with a
	 * slight bend; ribs in pairs down to the floor; two pairs of limbs folded beside it; and a long skull with eye sockets
	 * and an open jaw. Thicker bones the bigger it is.
	 */
	private static void build(Skeleton skeleton, Ground ground, Setter out) {
		double length = skeleton.length;
		double dirX = Math.cos(skeleton.angle);
		double dirZ = Math.sin(skeleton.angle);
		double ribWidth = width(length);
		double back = ribWidth * 1.25 + 0.5;
		double thick = Math.max(0.55, length / 46.0);
		double bend = (CavernZones.unit(skeleton.hash, 1) - 0.5) * length * 0.16;
		double skull = Math.max(3.5, length * 0.17);
		double body = length - skull;
		// Points along the spine: t from the tail (0) to the neck (1).
		int steps = (int) Math.ceil(body);
		double[] last = null;
		double nextRib = 0.34 * body;
		double ribGap = Math.max(2.0, thick * 3.2);
		for (int i = 0; i <= steps; i++) {
			double t = i / (double) steps;
			double[] at = spine(skeleton, t, body, bend, back, ground, dirX, dirZ);
			if (last != null) {
				double taper = t < 0.35 ? 0.45 + 0.55 * t / 0.35 : 1.0;
				line(last, at, Math.max(0.5, thick * taper), out);
			}
			last = at;
			// A knob on each vertebra along the back.
			if (i % Math.max(2, (int) Math.round(thick * 2.5)) == 0 && t > 0.2 && t < 0.9) {
				line(at, new double[]{at[0], at[1] + thick + 0.8, at[2]}, 0.5, out);
			}
			if (t * body >= nextRib && t < 0.78) {
				nextRib += ribGap;
				double full = Math.sin(Math.PI * Math.clamp((t - 0.28) / 0.56, 0.0, 1.0));
				ribs(at, dirX, dirZ, ribWidth * (0.45 + 0.55 * full), ground.at(at[0], at[2]), Math.max(0.5, thick * 0.62), skeleton.hash + i, out);
			}
		}
		limbs(skeleton, 0.74, body, bend, back, ground, dirX, dirZ, ribWidth, thick, out);
		limbs(skeleton, 0.33, body, bend, back, ground, dirX, dirZ, ribWidth, thick, out);
		double[] neck = spine(skeleton, 1.0, body, bend, back, ground, dirX, dirZ);
		skull(neck, dirX, dirZ, skull, ground.at(neck[0] + dirX * skull * 0.5, neck[2] + dirZ * skull * 0.5), out);
	}

	private static double[] spine(Skeleton skeleton, double t, double body, double bend, double back, Ground ground, double dirX, double dirZ) {
		double along = -skeleton.length * 0.5 + t * body;
		double side = Math.sin(t * Math.PI * 1.6) * bend;
		// Tail on the ground, highest over the ribs, then down to the head.
		double rise = t < 0.12 ? 0.0 : t < 0.55 ? smooth((t - 0.12) / 0.43) : 1.0 - 0.62 * smooth((t - 0.55) / 0.45);
		double x = skeleton.x + dirX * along - dirZ * side;
		double z = skeleton.z + dirZ * along + dirX * side;
		return new double[]{x, ground.at(x, z) + 0.4 + rise * back, z};
	}

	private static void ribs(double[] top, double dirX, double dirZ, double width, double ground, double thick, long hash, Setter out) {
		for (int side = -1; side <= 1; side += 2) {
			// Now and then one has broken off short.
			double end = CavernZones.unit(hash, side + 2) < 0.12 ? 0.55 : 1.0;
			double[] last = top;
			for (int step = 1; step <= 10 * end; step++) {
				// Out from the spine, down, and curling back in under.
				double a = step / 10.0 * Math.PI * 0.86;
				double sideways = Math.sin(a) * width * side;
				double y = ground + (top[1] - ground) * (0.5 + 0.5 * Math.cos(a / 0.86));
				double[] at = {top[0] - dirZ * sideways, y, top[2] + dirX * sideways};
				line(last, at, thick, out);
				last = at;
			}
		}
	}

	private static void limbs(Skeleton skeleton, double t, double body, double bend, double back, Ground bed, double dirX, double dirZ,
		double width, double thick, Setter out) {
		double[] hip = spine(skeleton, t, body, bend, back, bed, dirX, dirZ);
		double ground = bed.at(hip[0], hip[2]);
		double reach = skeleton.length * 0.13;
		double bone = Math.max(0.5, thick * 0.8);
		for (int side = -1; side <= 1; side += 2) {
			double spread = width * (t > 0.5 ? 1.15 : 0.85) * side;
			double[] shoulder = {hip[0] - dirZ * spread * 0.45, hip[1] - 0.5, hip[2] + dirX * spread * 0.45};
			double[] knee = {hip[0] - dirZ * spread * 1.35 - dirX * reach * 0.5, ground + (hip[1] - ground) * 0.45, hip[2] + dirX * spread * 1.35 - dirZ * reach * 0.5};
			double[] foot = {hip[0] - dirZ * spread * 1.5 + dirX * reach * 0.7, ground, hip[2] + dirX * spread * 1.5 + dirZ * reach * 0.7};
			line(hip, shoulder, bone, out);
			line(shoulder, knee, bone, out);
			line(knee, foot, bone, out);
			for (int toe = -1; toe <= 1; toe++) {
				line(foot, new double[]{foot[0] + dirX * reach * 0.45 - dirZ * toe * reach * 0.25, ground, foot[2] + dirZ * reach * 0.45 + dirX * toe * reach * 0.25}, 0.5, out);
			}
		}
	}

	/** A long skull: a round braincase narrowing to a snout, sockets either side, and the lower jaw hanging open on the floor. */
	private static void skull(double[] neck, double dirX, double dirZ, double size, double ground, Setter out) {
		double high = size * 0.24;
		double wide = size * 0.3;
		double middle = Math.max(ground + high + size * 0.16, neck[1]);
		int r = (int) Math.ceil(size) + 2;
		BlockState bone = bone(dirX, 0.0, dirZ);
		BlockState air = Blocks.AIR.defaultBlockState();
		List<int[]> holes = new ArrayList<>();
		for (int x = (int) Math.floor(neck[0]) - r; x <= neck[0] + r; x++) {
			for (int z = (int) Math.floor(neck[2]) - r; z <= neck[2] + r; z++) {
				double px = x + 0.5 - neck[0];
				double pz = z + 0.5 - neck[2];
				double along = (px * dirX + pz * dirZ) / size;
				double side = (-px * dirZ + pz * dirX) / wide;
				if (along < -0.1 || along > 1.0) {
					continue;
				}
				// Full behind the eyes, narrowing to about half at the snout.
				double narrow = along < 0.4 ? Math.sqrt(Math.max(0.0, 1.0 - Math.pow((along - 0.28) / 0.4, 2.0) * 0.6)) : 0.94 - (along - 0.4) * 0.75;
				double s = Math.abs(side) / narrow;
				if (s > 1.0) {
					continue;
				}
				double tall = high * (along < 0.4 ? 1.0 : 1.0 - (along - 0.4) * 0.9);
				for (int y = (int) Math.floor(middle - tall); y <= middle + tall * Math.sqrt(1.0 - s * s * 0.8); y++) {
					out.set(x, y, z, bone);
					double socket = Math.hypot((along - 0.42) * size, (y + 0.5 - middle - high * 0.3) * 1.1);
					if (s > 0.35 && socket < Math.max(0.75, size * 0.1)) {
						holes.add(new int[]{x, y, z});
					}
				}
				// The jaw: two sides meeting at the chin.
				if (along > 0.05 && (s > 0.62 || along > 0.88) && middle - tall > ground + 1.0) {
					out.set(x, (int) Math.floor(ground), z, bone);
				}
			}
		}
		for (int[] hole : holes) {
			out.set(hole[0], hole[1], hole[2], air);
		}
	}

	/** A round bone from one point to another. */
	private static void line(double[] from, double[] to, double radius, Setter out) {
		double dx = to[0] - from[0];
		double dy = to[1] - from[1];
		double dz = to[2] - from[2];
		BlockState bone = bone(dx, dy, dz);
		double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (radius <= 0.75) {
			// One block thick, with no gaps.
			int steps = Math.max(1, (int) Math.ceil(length * 1.8));
			for (int i = 0; i <= steps; i++) {
				double t = i / (double) steps;
				out.set((int) Math.floor(from[0] + dx * t), (int) Math.floor(from[1] + dy * t), (int) Math.floor(from[2] + dz * t), bone);
			}
			return;
		}
		double square = Math.max(1.0E-6, length * length);
		for (int x = (int) Math.floor(Math.min(from[0], to[0]) - radius); x <= Math.max(from[0], to[0]) + radius; x++) {
			for (int y = (int) Math.floor(Math.min(from[1], to[1]) - radius); y <= Math.max(from[1], to[1]) + radius; y++) {
				for (int z = (int) Math.floor(Math.min(from[2], to[2]) - radius); z <= Math.max(from[2], to[2]) + radius; z++) {
					double px = x + 0.5 - from[0];
					double py = y + 0.5 - from[1];
					double pz = z + 0.5 - from[2];
					double t = Math.clamp((px * dx + py * dy + pz * dz) / square, 0.0, 1.0);
					double ox = px - dx * t;
					double oy = py - dy * t;
					double oz = pz - dz * t;
					if (ox * ox + oy * oy + oz * oz <= radius * radius) {
						out.set(x, y, z, bone);
					}
				}
			}
		}
	}

	private static BlockState bone(double dx, double dy, double dz) {
		double ax = Math.abs(dx);
		double ay = Math.abs(dy);
		double az = Math.abs(dz);
		Direction.Axis axis = ay >= ax && ay >= az ? Direction.Axis.Y : ax >= az ? Direction.Axis.X : Direction.Axis.Z;
		return Blocks.BONE_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
	}

	private static double smooth(double t) {
		double c = Math.clamp(t, 0.0, 1.0);
		return c * c * (3.0 - 2.0 * c);
	}
}
