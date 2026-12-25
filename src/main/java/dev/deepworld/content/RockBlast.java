package dev.deepworld.content;

import dev.deepworld.world.DeepConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Properties;
import java.util.function.Predicate;

/**
 * An updraft charge going off. The crack spreads outward from the block it's in, slower through harder rock (obsidian
 * all but stops it), until its energy is spent on the hardness of what it broke, a few hundred blocks a tick. Most
 * blocks drop as items; a few dozen are flung out whole. Blocks with something in them, protected blocks and bedrock are
 * left alone and shield what's behind them. Fluids aren't touched, so they pour in.
 */
public final class RockBlast {
	/** Total hardness a shard breaks: about 400 blocks of deepslate. The owner's values, tuned in-game. */
	public static final double DEFAULT_ENERGY = 1200.0;
	/** Softer rock takes this much too, or a charge in netherrack (0.4) would reach twice as far as one in deepslate (3). */
	public static final double DEFAULT_LEAST_HARDNESS = 2.0;
	/** What mostly sets the size of a full charge. */
	public static final int DEFAULT_REACH = 8;
	public static final double LEAST_ENERGY = 10.0;
	public static final double MOST_ENERGY = 20000.0;
	public static final double SOFTEST_LEAST = 0.1;
	public static final double SOFTEST_MOST = 50.0;
	public static final int LONGEST_REACH = 24;

	// From config/deepworld.properties; /deepworld charge changes and saves them.
	private static double energyPerShard = DEFAULT_ENERGY;
	private static double leastHardness = DEFAULT_LEAST_HARDNESS;
	/** No block further from the charge than this breaks, whatever the rock. */
	private static int mostReach = DEFAULT_REACH;

	public static double energyPerShard() {
		return energyPerShard;
	}

	public static double leastHardness() {
		return leastHardness;
	}

	public static int mostReach() {
		return mostReach;
	}

	/** Takes the strength from the config. */
	public static void loadStrength() {
		Properties config = DeepConfig.load();
		energyPerShard = DeepConfig.number(config, "charge_energy", DEFAULT_ENERGY, LEAST_ENERGY, MOST_ENERGY);
		leastHardness = DeepConfig.number(config, "charge_softest", DEFAULT_LEAST_HARDNESS, SOFTEST_LEAST, SOFTEST_MOST);
		mostReach = (int) DeepConfig.number(config, "charge_reach", DEFAULT_REACH, 1, LONGEST_REACH);
	}

	/** Saves values to the config ({@code ""} for the default) and uses it. False if the file couldn't be written. */
	public static boolean saveStrength(Map<String, String> values) {
		boolean saved = DeepConfig.save(values);
		loadStrength();
		return saved;
	}

	/** For all the blasts going on together. */
	static final int BLOCKS_PER_TICK = 450;
	/** Everything looked at in a tick, air included. */
	private static final int STEPS_PER_TICK = 1500;
	private static final int MOST_FLUNG = 60;
	private static final double HURT_RANGE = 5.0;

	private record Step(BlockPos pos, double cost) {
	}

	private record Flung(BlockPos pos, BlockState state) {
	}

	private final ServerLevel level;
	private final BlockPos rock;
	private final Vec3 centre;
	private final Vec3 out;
	private final Predicate<BlockPos> isProtected;
	private final PriorityQueue<Step> front = new PriorityQueue<>((a, b) -> Double.compare(a.cost, b.cost));
	private final Long2DoubleOpenHashMap costs = new Long2DoubleOpenHashMap();
	private final RandomSource random;
	private final int shards;
	private final int reach = mostReach;
	private double energy;
	private int broken;
	private final List<ItemStack> drops = new ArrayList<>();
	private final List<Flung> flung = new ArrayList<>();
	private int flingable;

	RockBlast(ServerLevel level, BlockPos rock, Vec3 centre, Direction face, int shards, Predicate<BlockPos> isProtected) {
		this.level = level;
		this.rock = rock;
		this.centre = centre;
		this.out = Vec3.atLowerCornerOf(face.getUnitVec3i());
		this.isProtected = isProtected;
		this.shards = shards;
		this.energy = energyPerShard * shards;
		this.random = level.getRandom();
		this.costs.defaultReturnValue(Double.MAX_VALUE);
		this.costs.put(rock.asLong(), 0.0);
		this.front.add(new Step(rock, 0.0));
	}

	/** True if the block could be broken by a blast at all. */
	private boolean movable(BlockPos pos, BlockState state) {
		return !state.isAir() && state.getFluidState().isEmpty() && state.getDestroySpeed(this.level, pos) >= 0.0F
			&& !state.hasBlockEntity() && !this.isProtected.test(pos);
	}

	/** False if the block it's stuck in is protected or can't be broken: the crack starts there, so it would go nowhere. */
	boolean canMoveAnything() {
		return this.movable(this.rock, this.level.getBlockState(this.rock));
	}

	/** The bang: hurts whoever is close, and flings those further off. */
	void start() {
		this.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, this.centre.x, this.centre.y, this.centre.z, 1, 0, 0, 0, 0);
		this.level.sendParticles(ParticleTypes.GUST_EMITTER_LARGE, this.centre.x, this.centre.y, this.centre.z, 1, 0, 0, 0, 0);
		this.level.playSound(null, this.centre.x, this.centre.y, this.centre.z, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 6.0F, 0.55F);
		this.level.playSound(null, this.centre.x, this.centre.y, this.centre.z, SoundEvents.WIND_CHARGE_BURST, SoundSource.BLOCKS, 4.0F, 0.5F);
		double reach = HURT_RANGE + 4.0 + 1.5 * Math.cbrt(this.shards * 200.0);
		for (LivingEntity entity : this.level.getEntitiesOfClass(LivingEntity.class, new AABB(this.centre, this.centre).inflate(reach))) {
			if (entity.isSpectator()) {
				continue;
			}
			Vec3 away = entity.getBoundingBox().getCenter().subtract(this.centre);
			double distance = away.length();
			if (distance >= reach) {
				continue;
			}
			if (distance < HURT_RANGE) {
				entity.hurtServer(this.level, this.level.damageSources().explosion((net.minecraft.world.entity.Entity) null, null),
					(float) (4.0 + 18.0 * (1.0 - distance / HURT_RANGE)));
			}
			if (entity instanceof Player player && player.getAbilities().flying) {
				continue;
			}
			double strength = 1.8 * (1.0 - distance / reach) + 0.3;
			Vec3 push = (distance < 0.1 ? this.out : away.scale(1.0 / distance)).scale(strength);
			Updraft.push(entity, Updraft.motion(entity).add(push.x, Math.max(0.0, push.y) + 0.25 * strength, push.z));
		}
	}

	/** Spreads the crack a little further, breaking {@code most} blocks at most. True when it's over. */
	boolean tick(int most) {
		int steps = 0;
		int now = 0;
		while (!this.front.isEmpty() && this.energy > 0.0 && steps++ < STEPS_PER_TICK && now < most) {
			Step step = this.front.poll();
			if (step.cost > this.costs.get(step.pos.asLong()) || !this.level.isLoaded(step.pos)) {
				continue;
			}
			BlockState state = this.level.getBlockState(step.pos);
			double slow;
			if (state.isAir() || !state.getFluidState().isEmpty()) {
				// Open space lets the push out, so it doesn't travel far through it.
				slow = 2.5;
			} else if (this.movable(step.pos, state)) {
				double hardness = state.getDestroySpeed(this.level, step.pos);
				this.energy -= Math.max(leastHardness, hardness);
				if (this.energy <= 0.0 && this.broken > 0) {
					break;
				}
				this.crack(step.pos, state);
				now++;
				slow = 0.7 + 0.1 * hardness;
			} else {
				continue;
			}
			this.spread(step, slow);
		}
		if (now > 0 && this.random.nextInt(3) == 0) {
			this.level.playSound(null, this.rock, SoundEvents.MACE_SMASH_GROUND_HEAVY, SoundSource.BLOCKS, 2.0F, 0.5F + this.random.nextFloat() * 0.2F);
		}
		if (this.front.isEmpty() || this.energy <= 0.0) {
			this.finish();
			return true;
		}
		return false;
	}

	private void spread(Step step, double slow) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dy == 0 && dz == 0) {
						continue;
					}
					BlockPos next = step.pos.offset(dx, dy, dz);
					if (!next.closerThan(this.rock, this.reach) || this.level.isOutsideBuildHeight(next)) {
						continue;
					}
					// A ragged edge: each step costs a bit more or less.
					double cost = step.cost + Math.sqrt(dx * dx + dy * dy + dz * dz) * slow * (0.75 + 0.5 * this.random.nextDouble());
					if (cost < this.costs.get(next.asLong())) {
						this.costs.put(next.asLong(), cost);
						this.front.add(new Step(next, cost));
					}
				}
			}
		}
	}

	private void crack(BlockPos pos, BlockState state) {
		this.broken++;
		// Keep an even sample of the whole blocks to fling at the end, when there's room for them to fly.
		boolean whole = state.isCollisionShapeFullBlock(this.level, pos)
			&& BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft");
		Flung out = null;
		if (whole) {
			this.flingable++;
			if (this.flung.size() < MOST_FLUNG && this.random.nextInt(4) == 0) {
				this.flung.add(new Flung(pos, state));
			} else if (this.flung.size() == MOST_FLUNG && this.random.nextInt(this.flingable) < MOST_FLUNG / 4) {
				out = this.flung.set(this.random.nextInt(MOST_FLUNG), new Flung(pos, state));
			} else {
				out = new Flung(pos, state);
			}
		} else {
			out = new Flung(pos, state);
		}
		if (out != null) {
			this.dropsOf(out);
		}
		this.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
		if (this.broken % 12 == 0) {
			this.level.sendParticles(ParticleTypes.EXPLOSION, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 1, 0.3, 0.3, 0.3, 0.0);
		}
	}

	private void dropsOf(Flung block) {
		for (ItemStack drop : Block.getDrops(block.state, this.level, block.pos, null, null, new ItemStack(Items.DIAMOND_PICKAXE))) {
			this.drop(drop);
		}
	}

	private void drop(ItemStack drop) {
		for (ItemStack have : this.drops) {
			if (ItemStack.isSameItemSameComponents(have, drop) && have.getCount() < have.getMaxStackSize()) {
				int moved = Math.min(drop.getCount(), have.getMaxStackSize() - have.getCount());
				have.grow(moved);
				drop.shrink(moved);
				if (drop.isEmpty()) {
					return;
				}
			}
		}
		this.drops.add(drop.copy());
	}

	/** Drops what broke, in stacks round the charge, and flings the whole blocks. */
	void finish() {
		BlockPos at = BlockPos.containing(this.centre);
		// Where something has got in since (water, lava), a block can't fly out: it drops with the rest instead.
		this.flung.removeIf(block -> {
			if (this.level.isLoaded(block.pos) && this.level.getBlockState(block.pos).isAir()) {
				return false;
			}
			this.dropsOf(block);
			return true;
		});
		for (ItemStack stack : this.drops) {
			Block.popResource(this.level, at.offset(this.random.nextInt(3) - 1, 0, this.random.nextInt(3) - 1), stack);
		}
		this.drops.clear();
		for (Flung block : this.flung) {
			FallingBlockEntity falling = FallingBlockEntity.fall(this.level, block.pos, block.state);
			Vec3 away = Vec3.atCenterOf(block.pos).subtract(this.centre);
			Vec3 side = away.subtract(this.out.scale(away.dot(this.out)));
			// Out the way the charge faces, spreading.
			double speed = 0.5 + this.random.nextDouble() * 0.6;
			falling.setDeltaMovement(this.out.scale(speed).add(side.scale(0.06)).add(
				this.random.nextGaussian() * 0.15, 0.25 + this.random.nextDouble() * 0.25, this.random.nextGaussian() * 0.15));
			falling.needsSync = true;
		}
		this.flung.clear();
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: an updraft charge at {} broke {} blocks", this.rock.toShortString(), this.broken);
	}
}
