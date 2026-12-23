package dev.deepworld.content;

import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.item.component.Consumable;
import dev.deepworld.DeepWorld;
import eu.pb4.polymer.core.api.item.PolymerBlockItem;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

import java.util.function.Function;

/**
 * Deep World's own blocks and items (server-side, through Polymer): the updraft set.
 *
 * <ul>
 * <li>Updraft ore: only below the band, more of it deeper; drops updraft shards.</li>
 * <li>Updraft shard: the fuel for the glider and the hook; used while gliding, a boost.</li>
 * <li>Updraft glider: an elytra that climbs toward where you look while it has updraft.</li>
 * <li>Grappling hook: held, pulls you to the block you look at, up to 64 blocks away, and holds you there.</li>
 * <li>Updraft cushion: no fall damage; long falls onto it bounce you up a little.</li>
 * <li>Updraft column: placed up a shaft, at most 16 apart; jump to ride up, sneak to go down.</li>
 * <li>Updraft drill: a pickaxe that mines 3x3 while it has charge ({@link UpdraftDrill}).</li>
 * <li>Updraft charge: spiked into rock and charged with shards, breaks it apart ({@link UpdraftCharge}).</li>
 * </ul>
 * And nether coal ore, for the nether-like bands.
 */
public final class DeepContent {
	public static Block UPDRAFT_ORE;
	public static Block NETHER_COAL_ORE;
	public static Block UPDRAFT_CUSHION;
	public static Block UPDRAFT_COLUMN;
	public static Item UPDRAFT_SHARD;
	public static Item UPDRAFT_GLIDER;
	public static Item GRAPPLING_HOOK;
	public static Item UPDRAFT_DRILL;
	public static Item UPDRAFT_CHARGE;
	/** Display-only (never given to players): frozen water in the stopped-time cavern, light blue glass without the pack. */
	public static Item FROZEN_WATER;
	public static Item FROZEN_WATERFALL;
	public static Item FROZEN_WATERFALL_TALL;
	/** Spray hanging round the frozen falls: vanilla's splash particle sprites (four) and a water drop. Display only. */
	public static final Item[] FROZEN_SPLASH = new Item[4];
	public static Item FROZEN_DROP;

	private DeepContent() {
	}

	public static void register() {
		UPDRAFT_ORE = block("updraft_ore", "Updraft Ore", Items.DEEPSLATE_EMERALD_ORE,
			BlockBehaviour.Properties.of().mapColor(MapColor.DEEPSLATE).strength(4.5F, 3.0F).requiresCorrectToolForDrops().sound(BlockSoundSets.DEEPSLATE),
			properties -> new TexturedBlock(properties, "updraft_ore", Blocks.DEEPSLATE_EMERALD_ORE.defaultBlockState()));
		// Coal ore's hardness, since that's what players without the pack see (and mine).
		NETHER_COAL_ORE = block("nether_coal_ore", "Nether Coal Ore", Items.COAL_ORE,
			BlockBehaviour.Properties.of().mapColor(MapColor.NETHER).strength(3.0F, 3.0F).requiresCorrectToolForDrops().sound(BlockSoundSets.NETHER_ORE),
			NetherCoalOre::new);
		UPDRAFT_CUSHION = block("updraft_cushion", "Updraft Cushion", Items.WOOL.pick(net.minecraft.world.item.DyeColor.LIGHT_BLUE),
			BlockBehaviour.Properties.of().mapColor(MapColor.SNOW).strength(0.8F).sound(BlockSoundSets.WOOL),
			properties -> new CushionBlock(properties, Blocks.WOOL.pick(net.minecraft.world.item.DyeColor.LIGHT_BLUE).defaultBlockState()));
		// The same hardness as its stand-in, so the client's mining matches. Teal like the block itself, to stand out in deepslate.
		UPDRAFT_COLUMN = block("updraft_column", "Updraft Column", Items.CHISELED_COPPER.waxed().oxidized(),
			BlockBehaviour.Properties.of().mapColor(MapColor.DEEPSLATE).strength(3.0F, 6.0F).requiresCorrectToolForDrops().sound(BlockSoundSets.COPPER),
			properties -> new ColumnBlock(properties, Blocks.CHISELED_COPPER.waxed().oxidized().defaultBlockState()));

		UPDRAFT_SHARD = item("updraft_shard", "Updraft Shard", UpdraftItems.Shard::new, new Item.Properties());
		UPDRAFT_GLIDER = item("updraft_glider", "Updraft Glider", UpdraftItems.Glider::new, new Item.Properties()
			.durability(432)
			.rarity(Rarity.UNCOMMON)
			.component(DataComponents.GLIDER, Unit.INSTANCE)
			.component(DataComponents.EQUIPPABLE, Equippable.builder(EquipmentSlot.CHEST)
				.setEquipSound(SoundEvents.ARMOR_EQUIP_ELYTRA).setAsset(EquipmentAssets.ELYTRA).setDamageOnHurt(false).build()));
		// No repair material: Polymer copies the repairable component to clients, and a vanilla
		// client can't read one naming a Deep World item. Two gliders combine, and Mending works.
		FROZEN_WATER = item("frozen_water", "Frozen Water", UpdraftItems.Scenery::new, new Item.Properties());
		FROZEN_WATERFALL = item("frozen_waterfall", "Frozen Waterfall", UpdraftItems.Scenery::new, new Item.Properties());
		FROZEN_WATERFALL_TALL = item("frozen_waterfall_tall", "Frozen Waterfall", UpdraftItems.Scenery::new, new Item.Properties());
		for (int i = 0; i < FROZEN_SPLASH.length; i++) {
			FROZEN_SPLASH[i] = item("frozen_splash_" + i, "Frozen Splash", UpdraftItems.Scenery::new, new Item.Properties());
		}
		FROZEN_DROP = item("frozen_drop", "Frozen Drop", UpdraftItems.Scenery::new, new Item.Properties());
		GRAPPLING_HOOK = item("grappling_hook", "Grappling Hook", UpdraftItems.Hook::new, new Item.Properties()
			.stacksTo(1)
			.useCooldown(0.75F)
			// Held to stay on the line: "eaten" for up to an hour, without the eating (no animation, crumbs, sound or
			// slow walk). That's how a vanilla client says it's still held.
			.component(DataComponents.CONSUMABLE, new Consumable(3600.0F, ItemUseAnimation.NONE, java.util.Optional.empty(), false, java.util.List.of()))
			.component(DataComponents.USE_EFFECTS, new UseEffects(true, false, 1.0F)));
		UPDRAFT_DRILL = item("updraft_drill", "Updraft Drill", UpdraftDrill::new, new Item.Properties()
			.pickaxe(ToolMaterial.DIAMOND, 1.0F, -2.8F)
			.rarity(Rarity.UNCOMMON));
		// Updraft is what limits it, so it doesn't wear out.
		net.fabricmc.fabric.api.item.v1.DefaultItemComponentEvents.MODIFY.register(context -> context.modify(UPDRAFT_DRILL, builder ->
			builder.set(DataComponents.MAX_DAMAGE, null).set(DataComponents.DAMAGE, null)
				.set(DataComponents.WEAPON, null).set(DataComponents.REPAIRABLE, null)));
		UPDRAFT_CHARGE = item("updraft_charge", "Updraft Charge", UpdraftCharge::new, new Item.Properties().stacksTo(16));
		UpdraftDrill.register();
		UpdraftCharge.register();
		DeepWorld.LOGGER.info("Deep World: registered the updraft blocks and items");
	}

	private static Block block(String name, String displayName, Item clientItem, BlockBehaviour.Properties properties,
		Function<BlockBehaviour.Properties, Block> factory) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, DeepWorld.id(name));
		Block block = Registry.register(BuiltInRegistries.BLOCK, key, factory.apply(properties.setId(key)));
		ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, DeepWorld.id(name));
		Item.Properties itemProperties = new Item.Properties().setId(itemKey).useBlockDescriptionPrefix();
		Item item = Registry.register(BuiltInRegistries.ITEM, itemKey, new PolymerBlockItem(block, itemProperties, clientItem) {
			@Override
			public net.minecraft.resources.Identifier getPolymerItemModel(net.minecraft.world.item.ItemStack stack,
				net.fabricmc.fabric.api.networking.v1.context.PacketContext context, net.minecraft.core.HolderLookup.Provider lookup) {
				return UpdraftItems.model(stack, context);
			}
		});
		name(item, displayName);
		return block;
	}

	private static Item item(String name, String displayName, Function<Item.Properties, Item> factory, Item.Properties properties) {
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, DeepWorld.id(name));
		Item item = Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties.setId(key)));
		name(item, displayName);
		return item;
	}

	/**
	 * Gives an item a plain-text name. Set after the item's own defaults are built (they set a
	 * translation key as the name, which vanilla clients can't translate).
	 */
	private static void name(Item item, String displayName) {
		net.fabricmc.fabric.api.item.v1.DefaultItemComponentEvents.MODIFY.register(context ->
			context.modify(item, builder -> builder.set(DataComponents.ITEM_NAME, Component.literal(displayName))));
	}
}
