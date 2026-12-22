package dev.deepworld.world;

import dev.deepworld.content.UpdraftDrill;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.List;

/**
 * The cave villages' people, whose trades suit a miner: books of the mining enchantments, pickaxes, and buyers for most of
 * what comes out of a hole. Trades are set when they're spawned, with the level and experience to match, so they're there from
 * the start and stay. Only emeralds and mined things are asked for, never anything only mobs drop.
 */
public final class MinerVillagers {
	public enum Role {
		/** Efficiency and Unbreaking. */
		SPEED_LIBRARIAN(VillagerProfession.LIBRARIAN, 5),
		/** Fortune and Silk Touch. */
		ORE_LIBRARIAN(VillagerProfession.LIBRARIAN, 5),
		/** Mending, and in some villages Breadth for the drill. */
		MENDING_LIBRARIAN(VillagerProfession.LIBRARIAN, 4),
		TOOLSMITH(VillagerProfession.TOOLSMITH, 5),
		ARMORER(VillagerProfession.ARMORER, 4),
		MASON(VillagerProfession.MASON, 4),
		CLERIC(VillagerProfession.CLERIC, 4),
		FARMER(VillagerProfession.FARMER, 1),
		/** Arrows, which make updraft charges before dripstone turns up. */
		FLETCHER(VillagerProfession.FLETCHER, 2);

		private final ResourceKey<VillagerProfession> profession;
		private final int level;

		Role(ResourceKey<VillagerProfession> profession, int level) {
			this.profession = profession;
			this.level = level;
		}
	}

	private MinerVillagers() {
	}

	/** An enchanted book. */
	public static ItemStack book(HolderLookup.Provider registries, ResourceKey<Enchantment> enchantment, int level) {
		return EnchantmentHelper.createBook(new EnchantmentInstance(registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), level));
	}

	private static MerchantOffer sell(int emeralds, ItemStack result, int uses, int xp) {
		return new MerchantOffer(new ItemCost(Items.EMERALD, emeralds), result, uses, xp, 0.05F);
	}

	private static MerchantOffer buy(Item item, int count) {
		return new MerchantOffer(new ItemCost(item, count), new ItemStack(Items.EMERALD), 16, 5, 0.05F);
	}

	/** Gives a new villager its job, level and trades. */
	public static void outfit(Villager villager, Role role, HolderLookup.Provider registries, boolean breadth) {
		villager.setVillagerData(villager.getVillagerData().withProfession(registries, role.profession).withLevel(role.level));
		// Enough experience for the level, and never none, or they could lose the job before finding their workstation.
		villager.setVillagerXp(role.level >= VillagerData.MAX_VILLAGER_LEVEL ? 250 : Math.max(1, VillagerData.getMinXpPerLevel(role.level)));
		List<MerchantOffer> trades = switch (role) {
			case SPEED_LIBRARIAN -> List.of(
				buy(Items.PAPER, 24),
				sell(12, book(registries, Enchantments.EFFICIENCY, 3), 6, 10),
				sell(30, book(registries, Enchantments.EFFICIENCY, 5), 3, 30),
				sell(24, book(registries, Enchantments.UNBREAKING, 3), 4, 30));
			case ORE_LIBRARIAN -> List.of(
				buy(Items.LAPIS_LAZULI, 12),
				sell(20, book(registries, Enchantments.SILK_TOUCH, 1), 3, 15),
				sell(14, book(registries, Enchantments.FORTUNE, 1), 4, 10),
				sell(38, book(registries, Enchantments.FORTUNE, 3), 3, 30));
			case MENDING_LIBRARIAN -> breadth
				? List.of(
					sell(1, new ItemStack(Items.LANTERN), 12, 5),
					sell(36, book(registries, Enchantments.MENDING, 1), 3, 30),
					sell(42, book(registries, UpdraftDrill.BREADTH, 1), 3, 30))
				: List.of(
					sell(1, new ItemStack(Items.LANTERN), 12, 5),
					sell(36, book(registries, Enchantments.MENDING, 1), 3, 30));
			case TOOLSMITH -> {
				ItemStack diamond = new ItemStack(Items.DIAMOND_PICKAXE);
				diamond.enchant(registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY), 2);
				yield List.of(
					buy(Items.COAL, 15),
					buy(Items.IRON_INGOT, 4),
					sell(6, new ItemStack(Items.IRON_PICKAXE), 12, 5),
					sell(4, new ItemStack(Items.IRON_SHOVEL), 12, 5),
					buy(Items.DIAMOND, 1),
					sell(22, diamond, 4, 30));
			}
			case ARMORER -> List.of(
				buy(Items.RAW_IRON, 5),
				buy(Items.COPPER_INGOT, 12),
				buy(Items.LAVA_BUCKET, 1),
				sell(5, new ItemStack(Items.SHIELD), 12, 10),
				sell(9, new ItemStack(Items.IRON_CHESTPLATE), 6, 15));
			case MASON -> List.of(
				buy(Items.COBBLED_DEEPSLATE, 64),
				buy(Items.TUFF, 32),
				buy(Items.QUARTZ, 12),
				buy(Items.AMETHYST_SHARD, 10),
				sell(1, new ItemStack(Items.DRIPSTONE_BLOCK, 4), 12, 5));
			case CLERIC -> List.of(
				buy(Items.REDSTONE, 24),
				buy(Items.GOLD_INGOT, 3),
				sell(4, new ItemStack(Items.GLOWSTONE), 12, 10),
				sell(5, new ItemStack(Items.ENDER_PEARL), 12, 15),
				sell(3, new ItemStack(Items.EXPERIENCE_BOTTLE), 12, 15));
			case FLETCHER -> List.of(
				buy(Items.FLINT, 26),
				sell(1, new ItemStack(Items.ARROW, 16), 12, 5),
				sell(3, new ItemStack(Items.CROSSBOW), 12, 10));
			case FARMER -> List.of();
		};
		if (!trades.isEmpty()) {
			MerchantOffers offers = new MerchantOffers();
			offers.addAll(trades);
			villager.setOffers(offers);
		}
	}
}
