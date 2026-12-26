package dev.deepworld.content;

import dev.deepworld.mixin.ItemDisplayAccessor;
import dev.deepworld.worldgen.ProtectedAreas;
import eu.pb4.polymer.core.api.item.SimplePolymerItem;
import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The updraft charge: spiked into a block's face, charged by anyone with updraft shards, and set off with a bare hand
 * or a tool. It cracks the rock apart ({@link RockBlast}), further the more shards it holds and the softer the rock.
 *
 * <p>In the world it's two vanilla entities, so vanilla clients can see and click it: an item display for the look and an
 * {@link Interaction} for the clicks. The charge and the face it's on are the interaction's tags, so they're saved with it.
 * A charge that can't move anything (bedrock, or a protected structure) lets its air out instead and drops from the rock,
 * its shards lost.
 */
public final class UpdraftCharge extends SimplePolymerItem {
	public static final int MOST_SHARDS = 3;
	private static final String TAG = "deepworld_charge";
	private static final String DISPLAY_TAG = "deepworld_charge_display";
	private static final String SHARDS = "deepworld_charge_shards:";
	private static final String FACE = "deepworld_charge_face:";
	private static final int FUSE_TICKS = 40;
	private static final int LEAK_TICKS = 70;
	private static final float SIZE = 0.7F;

	/** Charges going off or leaking, by their interaction entity. */
	private static final Map<UUID, Fuse> FUSES = new HashMap<>();
	private static final List<RockBlast> BLASTS = new ArrayList<>();
	private static final int LEAST_PER_BLAST = 30;

	private static final class Fuse {
		private final ServerLevel level;
		private final Interaction entity;
		/** The blast it will set off, or null when there's nothing it can move (it leaks). */
		private final RockBlast blast;
		private int age;

		private Fuse(ServerLevel level, Interaction entity, RockBlast blast) {
			this.level = level;
			this.entity = entity;
			this.blast = blast;
		}
	}

	public UpdraftCharge(Properties properties) {
		super(properties, Items.BREEZE_ROD);
	}

	@Override
	public Identifier getPolymerItemModel(ItemStack stack, PacketContext context, HolderLookup.Provider lookup) {
		return UpdraftItems.model(stack, context);
	}

	/** Spikes the charge into the clicked face. */
	@Override
	public InteractionResult useOn(UseOnContext context) {
		if (!(context.getLevel() instanceof ServerLevel level)) {
			return InteractionResult.SUCCESS;
		}
		BlockPos pos = context.getClickedPos();
		Direction face = context.getClickedFace();
		if (level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.BARRIER)) {
			// The frozen water in stopped time: drawn over invisible barriers, which nothing can break.
			return InteractionResult.FAIL;
		}
		if (!level.getBlockState(pos).isFaceSturdy(level, pos, face) || !level.getBlockState(pos.relative(face)).getCollisionShape(level, pos.relative(face)).isEmpty()) {
			return InteractionResult.FAIL;
		}
		if (!level.getEntitiesOfClass(Interaction.class, new AABB(pos.relative(face)), UpdraftCharge::isCharge).isEmpty()) {
			return InteractionResult.FAIL;
		}
		if (spike(level, pos, face, 0) == null) {
			return InteractionResult.FAIL;
		}
		context.getItemInHand().consume(1, context.getPlayer());
		return InteractionResult.SUCCESS;
	}

	/** Puts a charge holding this many shards on a block's face. */
	public static Interaction spike(ServerLevel level, BlockPos pos, Direction face, int shards) {
		Interaction interaction = EntityTypes.INTERACTION.create(level, EntitySpawnReason.TRIGGERED);
		Display.ItemDisplay display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
		if (interaction == null || display == null) {
			return null;
		}
		Vec3 out = Vec3.atLowerCornerOf(face.getUnitVec3i());
		// The model is a block tall with its spike at the bottom; a third of that is in the rock.
		Vec3 centre = Vec3.atCenterOf(pos).add(out.scale(0.5 + SIZE * 0.2));
		interaction.snapTo(centre.x, centre.y - SIZE / 2.0, centre.z, 0.0F, 0.0F);
		interaction.setWidth(SIZE);
		interaction.setHeight(SIZE);
		// The client swings the arm on a click.
		interaction.setResponse(true);
		interaction.addTag(TAG);
		interaction.addTag(FACE + face.getSerializedName());
		interaction.addTag(SHARDS + shards);
		display.snapTo(centre.x, centre.y, centre.z, 0.0F, 0.0F);
		((ItemDisplayAccessor) display).deepworld$setItemStack(new ItemStack(DeepContent.UPDRAFT_CHARGE));
		display.setTransformation(new Transformation(new Vector3f(),
			new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, (float) out.x, (float) out.y, (float) out.z),
			new Vector3f(SIZE, SIZE, SIZE), new Quaternionf()));
		display.addTag(DISPLAY_TAG);
		level.addFreshEntity(display);
		level.addFreshEntity(interaction);
		glow(level, interaction, shards / (float) MOST_SHARDS);
		level.playSound(null, pos, SoundEvents.TRIDENT_HIT_GROUND, SoundSource.BLOCKS, 0.9F, 0.7F);
		return interaction;
	}

	private static boolean isCharge(Entity entity) {
		return entity.entityTags().contains(TAG);
	}

	private static String tag(Entity entity, String prefix) {
		for (String tag : entity.entityTags()) {
			if (tag.startsWith(prefix)) {
				return tag.substring(prefix.length());
			}
		}
		return "";
	}

	private static int shards(Entity charge) {
		String value = tag(charge, SHARDS);
		return value.isEmpty() ? 0 : Integer.parseInt(value);
	}

	private static Direction face(Entity charge) {
		Direction face = Direction.byName(tag(charge, FACE));
		return face == null ? Direction.UP : face;
	}

	private static Vec3 centre(Entity charge) {
		return charge.position().add(0.0, SIZE / 2.0, 0.0);
	}

	/** The block it's stuck in. */
	private static BlockPos rock(Entity charge) {
		return BlockPos.containing(centre(charge).subtract(Vec3.atLowerCornerOf(face(charge).getUnitVec3i()).scale(0.5)));
	}

	private static List<Display.ItemDisplay> displays(ServerLevel level, Entity charge) {
		return level.getEntitiesOfClass(Display.ItemDisplay.class, new AABB(centre(charge), centre(charge)).inflate(0.1),
			entity -> entity.entityTags().contains(DISPLAY_TAG));
	}

	/** Lights the charge itself, from the light round it (0) to full (1). */
	private static void glow(ServerLevel level, Entity charge, float share) {
		int light = Math.round(Math.clamp(share, 0.0F, 1.0F) * 15.0F);
		for (Display.ItemDisplay display : displays(level, charge)) {
			display.setBrightnessOverride(light == 0 ? null : new Brightness(light, 0));
		}
	}

	private static void remove(ServerLevel level, Entity charge) {
		displays(level, charge).forEach(Entity::discard);
		charge.discard();
	}

	public static void register() {
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (!isCharge(entity) || !(entity instanceof Interaction charge)) {
				return InteractionResult.PASS;
			}
			// Only what's in the main hand counts.
			if (hand == InteractionHand.MAIN_HAND && !player.isSpectator() && level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer) {
				click(server, serverPlayer, charge);
			}
			return InteractionResult.SUCCESS;
		});
		// Hitting one takes it back out, shards included.
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (!isCharge(entity) || !(entity instanceof Interaction charge)) {
				return InteractionResult.PASS;
			}
			if (!player.isSpectator() && level instanceof ServerLevel server && !FUSES.containsKey(charge.getUUID())) {
				popOff(server, charge, shards(charge));
			}
			return InteractionResult.SUCCESS;
		});
	}

	private static void click(ServerLevel level, ServerPlayer player, Interaction charge) {
		if (FUSES.containsKey(charge.getUUID())) {
			return;
		}
		ItemStack held = player.getMainHandItem();
		int shards = shards(charge);
		if (held.is(DeepContent.UPDRAFT_SHARD)) {
			if (shards >= MOST_SHARDS) {
				player.sendOverlayMessage(Component.literal("The charge is full"));
				return;
			}
			charge.removeTag(SHARDS + shards);
			shards++;
			charge.addTag(SHARDS + shards);
			held.consume(1, player);
			glow(level, charge, shards / (float) MOST_SHARDS);
			Vec3 at = centre(charge);
			level.sendParticles(ParticleTypes.SMALL_GUST, at.x, at.y, at.z, 4, 0.3, 0.3, 0.3, 0.0);
			level.playSound(null, at.x, at.y, at.z, SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.BLOCKS, 0.8F, 0.8F + 0.1F * shards);
			player.sendOverlayMessage(Component.literal("Updraft charge: " + shards + " of " + MOST_SHARDS + " shards"));
			return;
		}
		if (!held.isEmpty() && !held.has(DataComponents.TOOL) && !held.has(DataComponents.WEAPON)) {
			return;
		}
		if (shards == 0) {
			player.sendOverlayMessage(Component.literal("Charge it with updraft shards first"));
			level.playSound(null, charge.blockPosition(), SoundEvents.BREEZE_DEFLECT, SoundSource.BLOCKS, 0.5F, 0.6F);
			return;
		}
		light(level, charge);
	}

	/** Starts the charge going off, or leaking if there's nothing round it that it may move. */
	public static void light(ServerLevel level, Interaction charge) {
		RockBlast blast = new RockBlast(level, rock(charge), centre(charge), face(charge), shards(charge),
			ProtectedAreas.around(level, rock(charge), RockBlast.mostReach()));
		FUSES.put(charge.getUUID(), new Fuse(level, charge, blast.canMoveAnything() ? blast : null));
	}

	/** Drops the charge as an item, with this many of its shards. */
	private static void popOff(ServerLevel level, Entity charge, int shards) {
		BlockPos at = charge.blockPosition();
		remove(level, charge);
		Block.popResource(level, at, new ItemStack(DeepContent.UPDRAFT_CHARGE));
		if (shards > 0) {
			Block.popResource(level, at, new ItemStack(DeepContent.UPDRAFT_SHARD, shards));
		}
	}

	// Ticking -----------------------------------------------------------------------------------

	public static void tick(MinecraftServer server) {
		Iterator<Fuse> fuses = FUSES.values().iterator();
		List<Fuse> done = new ArrayList<>();
		while (fuses.hasNext()) {
			Fuse fuse = fuses.next();
			if (fuse.entity.isRemoved() || burn(fuse)) {
				fuses.remove();
				done.add(fuse);
			}
		}
		for (Fuse fuse : done) {
			if (!fuse.entity.isRemoved()) {
				if (fuse.blast == null) {
					// The shards went with the air.
					popOff(fuse.level, fuse.entity, 0);
				} else {
					dev.deepworld.audio.DeepAudio.event("updraft_charge", fuse.level, centre(fuse.entity));
					remove(fuse.level, fuse.entity);
					fuse.blast.start();
					BLASTS.add(fuse.blast);
				}
			}
		}
		if (!BLASTS.isEmpty()) {
			// They share what may break in a tick, so many at once spread more slowly instead of stalling the server.
			int most = Math.max(LEAST_PER_BLAST, RockBlast.BLOCKS_PER_TICK / BLASTS.size());
			BLASTS.removeIf(blast -> blast.tick(most));
		}
		if (server.getTickCount() % 10 == 0) {
			// Each charge once, however many players stand round it.
			Set<Interaction> charges = new HashSet<>();
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				charges.addAll(player.level().getEntitiesOfClass(Interaction.class, player.getBoundingBox().inflate(24.0), UpdraftCharge::isCharge));
			}
			for (Interaction charge : charges) {
				idle((ServerLevel) charge.level(), charge);
			}
		}
	}

	/** Blasts and fuses are over when the server stops: a lit charge is saved unlit. */
	public static void clear() {
		FUSES.clear();
		BLASTS.forEach(RockBlast::finish);
		BLASTS.clear();
	}

	private static void idle(ServerLevel level, Interaction charge) {
		if (FUSES.containsKey(charge.getUUID())) {
			return;
		}
		BlockPos rock = rock(charge);
		if (level.isLoaded(rock) && level.getBlockState(rock).getCollisionShape(level, rock).isEmpty()) {
			popOff(level, charge, shards(charge));
			return;
		}
		int shards = shards(charge);
		if (shards > 0 && level.getRandom().nextInt(MOST_SHARDS) < shards) {
			Vec3 at = centre(charge);
			level.sendParticles(ParticleTypes.WHITE_ASH, at.x, at.y, at.z, 2 + shards / 2, 0.3, 0.3, 0.3, 0.02);
		}
	}

	/** One tick of a lit charge. True when it's done. */
	private static boolean burn(Fuse fuse) {
		int age = fuse.age++;
		ServerLevel level = fuse.level;
		Vec3 at = centre(fuse.entity);
		if (fuse.blast != null) {
			float share = age / (float) FUSE_TICKS;
			if (age % 5 == 0) {
				level.playSound(null, at.x, at.y, at.z, SoundEvents.BREEZE_WHIRL, SoundSource.BLOCKS, 0.6F + share, 0.6F + share * 1.2F);
				glow(level, fuse.entity, age % 10 == 0 ? 1.0F : 0.4F);
			}
			level.sendParticles(ParticleTypes.SMALL_GUST, at.x, at.y, at.z, 1 + (int) (share * 3), 0.5 * share, 0.5 * share, 0.5 * share, 0.0);
			return age >= FUSE_TICKS;
		}
		// Nothing to break: a jet of air out of the charge, dying away.
		float left = 1.0F - age / (float) LEAK_TICKS;
		Vec3 out = Vec3.atLowerCornerOf(face(fuse.entity).getUnitVec3i());
		if (level.getRandom().nextFloat() < left + 0.15F) {
			level.sendParticles(ParticleTypes.CLOUD, at.x + out.x * 0.3, at.y + out.y * 0.3, at.z + out.z * 0.3, 0,
				out.x + level.getRandom().nextGaussian() * 0.12, out.y + level.getRandom().nextGaussian() * 0.12, out.z + level.getRandom().nextGaussian() * 0.12,
				0.15 + 0.45 * left);
		}
		if (age % 8 == 0) {
			level.playSound(null, at.x, at.y, at.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.15F + 0.45F * left, 0.5F + 0.5F * left);
			glow(level, fuse.entity, left * shards(fuse.entity) / MOST_SHARDS);
		}
		return age >= LEAK_TICKS;
	}
}
