package dev.deepworld.content;

import dev.deepworld.DeepWorld;
import eu.pb4.polymer.core.api.item.SimplePolymerItem;
import eu.pb4.polymer.core.api.item.PolymerItemUtils;
import eu.pb4.polymer.core.api.other.PolymerComponent;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.item.v1.EnchantmentEvents;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The updraft drill: a diamond pickaxe that breaks a 3x3 (5x5 with Breadth, a book the miner librarians sell) facing
 * the player for each block mined. It has no durability: what limits it is updraft. A shard is {@link #SWINGS_PER_SHARD}
 * swings, so digging a hole with it finds a little more updraft than it burns. Shards go in as items go
 * in a bundle, by clicking one onto the other in an inventory: clients are told it is a bundle holding shards (with a
 * pickaxe's mining), so they show and guess the clicks as they do a bundle's. Out of updraft, it's an ordinary pickaxe. Sneaking mines one block at a time, for free.
 * Players drilling near each other all drill faster.
 */
public final class UpdraftDrill extends SimplePolymerItem {
	/**
	 * A hole's layer is about 30 swings, so 100 layers cost a bit over 1 shard. Counted in generated rock, 100 layers of a hole hold
	 * about 1.7 shards above -700, 3.3 down to -1400 and 2.3 below (without Fortune), so drilling always finds more than it burns.
	 */
	public static final int SWINGS_PER_SHARD = 2500;
	/** What a new one holds: the shards it's made from. */
	private static final int NEW_SHARDS = 4;
	private static final int MOST_SHARDS = 64;
	/** Swings left in the drill; a drill without it is new. */
	private static final DataComponentType<Integer> CHARGE = DataComponentType.<Integer>builder()
		.persistent(ExtraCodecs.NON_NEGATIVE_INT).build();
	public static final ResourceKey<Enchantment> BREADTH = ResourceKey.create(Registries.ENCHANTMENT, DeepWorld.id("breadth"));
	/** Neighbours harder than this are left (obsidian, ancient debris). */
	private static final float HARDEST = 5.0F;
	private static final double TOGETHER_RANGE = 10.0;
	private static final double TOGETHER_BONUS = 0.15;
	private static final int TOGETHER_MOST = 3;
	private static final Identifier TOGETHER = DeepWorld.id("drilling_together");

	private record Struck(BlockPos pos, Direction face) {
	}

	/** The block face each player last started mining, for which way the 3x3 lies. */
	private static final Map<UUID, Struck> STRUCK = new HashMap<>();
	/** Who had a drill in hand last tick, to show its charge when it's taken out. */
	private static final Set<UUID> HOLDING = new HashSet<>();
	private static boolean drilling;

	public UpdraftDrill(Properties properties) {
		super(properties, Items.BUNDLE);
	}

	@Override
	public Identifier getPolymerItemModel(ItemStack stack, PacketContext context, HolderLookup.Provider lookup) {
		Identifier model = UpdraftItems.model(stack, context);
		return model == null ? Identifier.withDefaultNamespace("diamond_pickaxe") : model;
	}

	/**
	 * What clients have is made from a copy with the started shard rounded down to a whole percent. An item that changes
	 * while they're mining makes them start the block again, and Polymer puts all of the real item's data in theirs.
	 */
	@Override
	public ItemStack getPolymerItemStack(ItemStack stack, TooltipFlag flag, PacketContext context, HolderLookup.Provider lookup) {
		int charge = charge(stack);
		int uses = charge % SWINGS_PER_SHARD;
		ItemStack rounded = stack.copy();
		if (uses > 0) {
			rounded.set(CHARGE, charge - uses + Math.max(1, uses - uses % (SWINGS_PER_SHARD / 100)));
		}
		return super.getPolymerItemStack(rounded, flag, context, lookup);
	}

	/** The shards not yet started on, as a bundle's contents. A bundle holds 64 of them, as the drill does. */
	@Override
	public void modifyBasePolymerItemStack(ItemStack out, ItemStack stack, PacketContext context, HolderLookup.Provider lookup) {
		int whole = wholeShards(charge(stack));
		if (whole > 0) {
			ItemStack shards = PolymerItemUtils.getPolymerItemStack(new ItemStack(DeepContent.UPDRAFT_SHARD, whole), context, lookup);
			out.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(ItemStackTemplate.fromNonEmptyStack(shards))));
		} else {
			// An empty bundle's tooltip says what bundles are for.
			out.set(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
			out.set(DataComponents.TOOLTIP_DISPLAY, out.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT)
				.withHidden(DataComponents.BUNDLE_CONTENTS, true));
		}
	}

	/** Swings left in it. */
	public static int charge(ItemStack stack) {
		return stack.getOrDefault(CHARGE, SWINGS_PER_SHARD * NEW_SHARDS);
	}

	/** Shards it holds that aren't started on. */
	private static int wholeShards(int charge) {
		return charge / SWINGS_PER_SHARD;
	}

	private static String shardsText(int shards) {
		return shards + (shards == 1 ? " shard" : " shards");
	}

	/** The action bar's line about the charge. */
	private static Component status(ItemStack stack) {
		int charge = charge(stack);
		if (charge == 0) {
			return Component.literal("Out of updraft: click the drill with shards in your inventory").withStyle(ChatFormatting.RED);
		}
		MutableComponent text = Component.literal(shardsText(wholeShards(charge))).withStyle(ChatFormatting.AQUA);
		int uses = charge % SWINGS_PER_SHARD;
		if (uses > 0) {
			text.append(Component.literal(" | ").withStyle(ChatFormatting.DARK_GRAY))
				.append(Component.literal(uses + (uses == 1 ? " use" : " uses")).withStyle(ChatFormatting.YELLOW));
		}
		return text;
	}

	/** The started shard is a percentage here, not a count, so clients' items don't change with each use. */
	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
		int charge = charge(stack);
		if (charge == 0) {
			lines.accept(Component.literal("Click it with updraft shards to charge it").withStyle(ChatFormatting.GRAY));
			return;
		}
		lines.accept(Component.literal("Charge: " + shardsText(wholeShards(charge))).withStyle(ChatFormatting.AQUA));
		int uses = charge % SWINGS_PER_SHARD;
		if (uses > 0) {
			lines.accept(Component.literal("Current: " + Math.ceilDiv(uses * 100, SWINGS_PER_SHARD) + "%").withStyle(ChatFormatting.YELLOW));
		}
	}

	/** Moves shards from a stack into the drill, as many as fit. */
	private static void load(Player player, ItemStack drill, ItemStack shards) {
		int count = Math.min(shards.getCount(), MOST_SHARDS - wholeShards(charge(drill)));
		if (count > 0) {
			shards.shrink(count);
			drill.set(CHARGE, charge(drill) + count * SWINGS_PER_SHARD);
			sound(player, SoundEvents.BREEZE_INHALE);
		}
	}

	/** Takes the shards not started on back out. */
	private static ItemStack unload(Player player, ItemStack drill) {
		int count = wholeShards(charge(drill));
		if (count == 0) {
			return ItemStack.EMPTY;
		}
		drill.set(CHARGE, charge(drill) - count * SWINGS_PER_SHARD);
		sound(player, SoundEvents.BREEZE_DEFLECT);
		return new ItemStack(DeepContent.UPDRAFT_SHARD, count);
	}

	private static void sound(Player player, SoundEvent sound) {
		if (player.level() instanceof ServerLevel level) {
			level.playSound(null, player.getX(), player.getY(), player.getZ(), sound, SoundSource.PLAYERS, 0.5F, 1.4F);
		}
	}

	// These follow BundleItem's clicks, which clients guess with: left-click puts in, right-click with nothing takes out.

	@Override
	public boolean overrideOtherStackedOnMe(ItemStack drill, ItemStack held, Slot slot, ClickAction click, Player player, SlotAccess cursor) {
		if (click == ClickAction.PRIMARY && !held.isEmpty()) {
			if (held.is(DeepContent.UPDRAFT_SHARD) && slot.allowModification(player)) {
				load(player, drill, held);
			}
			return true;
		}
		if (click == ClickAction.SECONDARY && held.isEmpty()) {
			if (slot.allowModification(player)) {
				ItemStack shards = unload(player, drill);
				if (!shards.isEmpty()) {
					cursor.set(shards);
				}
			}
			return true;
		}
		return false;
	}

	@Override
	public boolean overrideStackedOnOther(ItemStack drill, Slot slot, ClickAction click, Player player) {
		ItemStack other = slot.getItem();
		if (click == ClickAction.PRIMARY && !other.isEmpty()) {
			if (other.is(DeepContent.UPDRAFT_SHARD) && slot.allowModification(player)) {
				load(player, drill, other);
				slot.setChanged();
			}
			return true;
		}
		if (click == ClickAction.SECONDARY && other.isEmpty()) {
			ItemStack left = slot.safeInsert(unload(player, drill));
			if (!left.isEmpty()) {
				load(player, drill, left);
			}
			return true;
		}
		return false;
	}

	/**
	 * Does nothing but say the charge. Clients think using a bundle throws its contents out, so what they have is put
	 * right while they hold the button and when they let go.
	 */
	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (player instanceof ServerPlayer serverPlayer) {
			serverPlayer.sendOverlayMessage(status(player.getItemInHand(hand)));
		}
		player.startUsingItem(hand);
		return InteractionResult.CONSUME;
	}

	@Override
	public int getUseDuration(ItemStack stack, LivingEntity user) {
		return 200;
	}

	@Override
	public void onUseTick(Level level, LivingEntity user, ItemStack stack, int left) {
		if (left % 10 == 0) {
			resend(user);
		}
	}

	@Override
	public boolean releaseUsing(ItemStack stack, Level level, LivingEntity user, int left) {
		resend(user);
		return false;
	}

	/**
	 * Sends the player's drills again. Only those slots, never the cursor: in creative the server doesn't know what's on
	 * it, and sending it empty deleted a drill the player had just picked up.
	 */
	private static void resend(LivingEntity user) {
		if (user instanceof ServerPlayer player) {
			Inventory inventory = player.getInventory();
			for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
				if (inventory.getItem(slot).is(DeepContent.UPDRAFT_DRILL)) {
					player.connection.send(inventory.createInventoryUpdatePacket(slot));
				}
			}
		}
	}

	public static void register() {
		Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, DeepWorld.id("drill_charge"), CHARGE);
		// Clients don't know the component, so it isn't sent.
		PolymerComponent.registerDataComponent(CHARGE);
		AttackBlockCallback.EVENT.register((player, level, hand, pos, face) -> {
			if (player instanceof ServerPlayer && player.getMainHandItem().is(DeepContent.UPDRAFT_DRILL)) {
				STRUCK.put(player.getUUID(), new Struck(pos.immutable(), face));
			}
			return InteractionResult.PASS;
		});
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
			if (!drilling && level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer
				&& player.getMainHandItem().is(DeepContent.UPDRAFT_DRILL)) {
				drill(server, serverPlayer, pos, state);
			}
		});
		// The enchantment itself lists no items (clients are sent it, and don't know the drill), so it's allowed here.
		EnchantmentEvents.ALLOW_ENCHANTING.register((enchantment, target, context) ->
			enchantment.is(BREADTH) && target.is(DeepContent.UPDRAFT_DRILL) ? TriState.TRUE : TriState.DEFAULT);
	}

	private static boolean breadth(ServerLevel level, ItemStack stack) {
		return level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(BREADTH)
			.map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, stack) > 0).orElse(false);
	}

	private static boolean drillable(BlockState state) {
		return state.is(BlockTags.MINEABLE_WITH_PICKAXE) || state.is(BlockTags.MINEABLE_WITH_SHOVEL);
	}

	/** Breaks the rest of the 3x3 or 5x5 round a block the player just mined. */
	private static void drill(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState mined) {
		ItemStack stack = player.getMainHandItem();
		if (player.isShiftKeyDown() || !drillable(mined)) {
			return;
		}
		boolean creative = player.getAbilities().instabuild;
		if (!creative && charge(stack) == 0) {
			player.sendOverlayMessage(status(stack));
			return;
		}
		Struck struck = STRUCK.get(player.getUUID());
		Direction face = struck != null && struck.pos().equals(pos) ? struck.face()
			: Direction.getApproximateNearest(player.getLookAngle()).getOpposite();
		int low = breadth(level, stack) ? -2 : -1;
		int high = -low;
		// Digging sideways, a 5x5 sits one higher, so mining at eye height leaves the floor alone, as a 3x3 does.
		int lift = low == -2 && face.getAxis().isHorizontal() ? 1 : 0;
		int broken = 0;
		drilling = true;
		try {
			for (int a = low; a <= high; a++) {
				for (int b = low; b <= high; b++) {
					BlockPos at = switch (face.getAxis()) {
						case Y -> pos.offset(a, 0, b);
						case X -> pos.offset(0, a + lift, b);
						case Z -> pos.offset(b, a + lift, 0);
					};
					// (Spawn protection and the world border: the game only checks the block that was hit.)
					if (at.equals(pos) || !level.isLoaded(at) || !level.mayInteract(player, at)) {
						continue;
					}
					BlockState state = level.getBlockState(at);
					float hardness = state.getDestroySpeed(level, at);
					if (state.isAir() || !drillable(state) || hardness < 0.0F || hardness > HARDEST || state.hasBlockEntity()) {
						continue;
					}
					if (player.gameMode.destroyBlock(at)) {
						broken++;
					}
				}
			}
		} finally {
			drilling = false;
		}
		if (broken == 0) {
			return;
		}
		if (!creative) {
			stack.set(CHARGE, charge(stack) - 1);
			player.sendOverlayMessage(status(stack));
		}
		level.sendParticles(ParticleTypes.SMALL_GUST, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 3, 0.8, 0.8, 0.8, 0.0);
		level.playSound(null, pos, SoundEvents.BREEZE_LAND, SoundSource.BLOCKS, 0.35F, 1.3F + level.getRandom().nextFloat() * 0.3F);
	}

	/** Drills near each other work faster: 15% for each other player drilling close by, up to 45%. */
	public static void tick(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!holds(player)) {
				if (HOLDING.remove(player.getUUID())) {
					// They may have switched away from it with the button held.
					resend(player);
				}
			} else if (HOLDING.add(player.getUUID())) {
				player.sendOverlayMessage(status(player.getMainHandItem()));
			}
		}
		if (server.getTickCount() % 20 != 0) {
			return;
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			int others = 0;
			if (holds(player)) {
				for (ServerPlayer other : server.getPlayerList().getPlayers()) {
					if (other != player && other.level() == player.level() && holds(other) && other.distanceToSqr(player) < TOGETHER_RANGE * TOGETHER_RANGE) {
						others++;
					}
				}
			}
			AttributeInstance speed = player.getAttribute(Attributes.BLOCK_BREAK_SPEED);
			if (speed == null) {
				continue;
			}
			double bonus = Math.min(TOGETHER_MOST, others) * TOGETHER_BONUS;
			AttributeModifier current = speed.getModifier(TOGETHER);
			if ((current == null ? 0.0 : current.amount()) == bonus) {
				continue;
			}
			speed.removeModifier(TOGETHER);
			if (bonus > 0.0) {
				speed.addTransientModifier(new AttributeModifier(TOGETHER, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
			}
		}
	}

	private static boolean holds(ServerPlayer player) {
		return !player.isSpectator() && player.getMainHandItem().is(DeepContent.UPDRAFT_DRILL);
	}

	public static void onLeave(ServerPlayer player) {
		STRUCK.remove(player.getUUID());
		HOLDING.remove(player.getUUID());
	}
}
