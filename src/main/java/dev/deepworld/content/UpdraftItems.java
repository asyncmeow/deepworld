package dev.deepworld.content;

import eu.pb4.polymer.core.api.item.SimplePolymerItem;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The updraft items. */
public final class UpdraftItems {
	private UpdraftItems() {
	}

	/**
	 * The item model clients are told to use: Deep World's own (from its resource pack) for
	 * players with the pack, otherwise none (they see the vanilla stand-in item).
	 */
	static net.minecraft.resources.Identifier model(ItemStack stack, net.fabricmc.fabric.api.networking.v1.context.PacketContext context) {
		return eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.hasMainPack(context)
			? stack.get(net.minecraft.core.component.DataComponents.ITEM_MODEL) : null;
	}

	/**
	 * Scenery drawn by item displays (the stopped-time cavern's frozen water): its own model for players with the
	 * pack, light blue stained glass for everyone else. Never given to players.
	 */
	public static final class Scenery extends SimplePolymerItem {
		@Override
		public net.minecraft.resources.Identifier getPolymerItemModel(ItemStack stack, net.fabricmc.fabric.api.networking.v1.context.PacketContext context,
			net.minecraft.core.HolderLookup.Provider lookup) {
			return model(stack, context);
		}

		public Scenery(Properties properties) {
			super(properties, Items.STAINED_GLASS.pick(net.minecraft.world.item.DyeColor.LIGHT_BLUE));
		}
	}

	/** An updraft shard: the fuel. Used while gliding, a firework-style boost. */
	public static final class Shard extends SimplePolymerItem {
		@Override
		public net.minecraft.resources.Identifier getPolymerItemModel(ItemStack stack, net.fabricmc.fabric.api.networking.v1.context.PacketContext context,
			net.minecraft.core.HolderLookup.Provider lookup) {
			return model(stack, context);
		}

		public Shard(Properties properties) {
			super(properties, Items.AMETHYST_SHARD);
		}

		@Override
		public InteractionResult use(Level level, Player player, InteractionHand hand) {
			if (!player.isFallFlying()) {
				return InteractionResult.PASS;
			}
			if (level instanceof ServerLevel server) {
				server.addFreshEntity(new FireworkRocketEntity(level, new ItemStack(Items.FIREWORK_ROCKET), player));
				player.getItemInHand(hand).consume(1, player);
				server.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.WIND_CHARGE_THROW.value(), SoundSource.PLAYERS, 1.0F, 0.8F);
			}
			return InteractionResult.SUCCESS;
		}
	}

	/** The updraft glider: an elytra-like chest item; its lift is handled in {@link Updraft}. */
	public static final class Glider extends SimplePolymerItem {
		@Override
		public net.minecraft.resources.Identifier getPolymerItemModel(ItemStack stack, net.fabricmc.fabric.api.networking.v1.context.PacketContext context,
			net.minecraft.core.HolderLookup.Provider lookup) {
			return model(stack, context);
		}

		public Glider(Properties properties) {
			super(properties, Items.ELYTRA);
		}
	}

	/** The grappling hook: while it's held, pulls you to the block you look at ({@link Updraft#reel}), up to {@link #RANGE} away. */
	public static final class Hook extends SimplePolymerItem {
		@Override
		public net.minecraft.resources.Identifier getPolymerItemModel(ItemStack stack, net.fabricmc.fabric.api.networking.v1.context.PacketContext context,
			net.minecraft.core.HolderLookup.Provider lookup) {
			return model(stack, context);
		}

		public static final double RANGE = 64.0;
		private static final int COOLDOWN_TICKS = 15;

		public Hook(Properties properties) {
			super(properties, Items.TRIPWIRE_HOOK);
		}

		@Override
		public InteractionResult use(Level level, Player player, InteractionHand hand) {
			if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel server)) {
				return InteractionResult.SUCCESS;
			}
			HitResult hit = player.pick(RANGE, 0.0F, false);
			if (hit.getType() != HitResult.Type.BLOCK || !(hit instanceof BlockHitResult block)) {
				GrapplingHook.letGo(serverPlayer);
				return InteractionResult.FAIL;
			}
			if (!Updraft.spend(serverPlayer, Updraft.HOOK_COST)) {
				serverPlayer.sendOverlayMessage(Component.literal("Out of updraft"));
				return InteractionResult.FAIL;
			}
			Vec3 eye = player.getEyePosition();
			GrapplingHook.reel(serverPlayer, block);
			// Until they let go ({@link Updraft} stops the pull when they're no longer using it, unless it was only a click).
			player.startUsingItem(hand);
			player.getCooldowns().addCooldown(player.getItemInHand(hand), COOLDOWN_TICKS);
			player.resetFallDistance();
			Updraft.trail(server, eye, hit.getLocation());
			server.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 0.7F, 1.6F);
			return InteractionResult.CONSUME;
		}
	}

}
