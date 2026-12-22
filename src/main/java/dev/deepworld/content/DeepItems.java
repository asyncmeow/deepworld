package dev.deepworld.content;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepBooks;
import dev.deepworld.worldgen.DebugChat;
import dev.deepworld.worldgen.DebugPickaxe;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import eu.pb4.polymer.core.api.item.PolymerCreativeModeTabUtils;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * Every item Deep World adds or hands out, in one list: what {@code /deepworld give} offers and
 * what the creative tab shows.
 *
 * <p>The tab is a Polymer creative tab. Vanilla clients can't show custom tabs, so ops reach it
 * through Polymer's {@code /polymer creative} menu; clients with Polymer installed get a real tab.
 * Either way only players with gamemaster permission see it, so nobody learns about the deep
 * world's items from it.
 */
public final class DeepItems {
	/** One giveable item: its command name, how many {@code give} hands out by default, how to make it. */
	public record Entry(String name, int defaultCount, boolean inTab, Function<MinecraftServer, ItemStack> make) {
	}

	/** Filled by {@link #register()}, after the items exist. */
	public static List<Entry> ENTRIES = List.of();
	public static CreativeModeTab TAB;

	private DeepItems() {
	}

	/** Call after {@link DeepContent#register()}. */
	public static void register() {
		ENTRIES = List.of(
			new Entry("updraft_ore", 16, true, server -> new ItemStack(DeepContent.UPDRAFT_ORE)),
			new Entry("updraft_shard", 64, true, server -> new ItemStack(DeepContent.UPDRAFT_SHARD)),
			new Entry("updraft_glider", 1, true, server -> new ItemStack(DeepContent.UPDRAFT_GLIDER)),
			new Entry("grappling_hook", 1, true, server -> new ItemStack(DeepContent.GRAPPLING_HOOK)),
			new Entry("updraft_drill", 1, true, server -> new ItemStack(DeepContent.UPDRAFT_DRILL)),
			new Entry("updraft_charge", 16, true, server -> new ItemStack(DeepContent.UPDRAFT_CHARGE)),
			new Entry("breadth_book", 1, false, server -> dev.deepworld.world.MinerVillagers.book(server.registryAccess(), UpdraftDrill.BREADTH, 1)),
			new Entry("nether_coal_ore", 16, true, server -> new ItemStack(DeepContent.NETHER_COAL_ORE)),
			new Entry("updraft_cushion", 16, true, server -> new ItemStack(DeepContent.UPDRAFT_CUSHION)),
			new Entry("updraft_column", 16, true, server -> new ItemStack(DeepContent.UPDRAFT_COLUMN)),
			new Entry("layer_pickaxe", 1, true, server -> DebugPickaxe.create()),
			// Books read their text from data packs, which need the server; not in the tab.
			new Entry("other_hole_log", 1, false, server -> DeepBooks.load(server, "other_hole_log")));

		TAB = PolymerCreativeModeTabUtils.builder()
			.title(Component.literal("Deep World"))
			.icon(() -> new ItemStack(DeepContent.UPDRAFT_GLIDER))
			.displayItems((parameters, output) -> {
				for (Entry entry : ENTRIES) {
					if (entry.inTab()) {
						output.accept(entry.make().apply(null));
					}
				}
			})
			.build();
		PolymerCreativeModeTabUtils.registerPolymerCreativeModeTab(DeepWorld.id("deep_world"), TAB);
		PolymerCreativeModeTabUtils.LIST_EVENT.register((player, tabs) -> {
			if (!player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
				tabs.remove(TAB);
			}
		});
	}

	/**
	 * {@code give <item> [count] [players]}, plus {@code give updraft_kit}. Literal subcommands
	 * (26.4 crashes on custom suggestion providers).
	 */
	public static LiteralArgumentBuilder<CommandSourceStack> giveCommand() {
		LiteralArgumentBuilder<CommandSourceStack> give = Commands.literal("give");
		for (Entry entry : ENTRIES) {
			give.then(Commands.literal(entry.name())
				.executes(context -> give(context.getSource(), List.of(context.getSource().getPlayerOrException()), entry, entry.defaultCount()))
				.then(Commands.argument("count", IntegerArgument.integer(1, 2304))
					.executes(context -> give(context.getSource(), List.of(context.getSource().getPlayerOrException()), entry,
						IntegerArgument.getInteger(context, "count")))
					.then(Commands.argument("players", EntityArgument.players())
						.executes(context -> give(context.getSource(), EntityArgument.getPlayers(context, "players"), entry,
							IntegerArgument.getInteger(context, "count"))))));
		}
		give.then(Commands.literal("updraft_kit")
			.executes(context -> kit(context.getSource(), List.of(context.getSource().getPlayerOrException())))
			.then(Commands.argument("players", EntityArgument.players())
				.executes(context -> kit(context.getSource(), EntityArgument.getPlayers(context, "players")))));
		return give;
	}

	private static int give(CommandSourceStack source, Collection<ServerPlayer> players, Entry entry, int count) {
		for (ServerPlayer player : players) {
			add(source.getServer(), player, entry, count);
		}
		source.sendSuccess(() -> DebugChat.auto("Gave " + count + " " + entry.name() + " to " + names(players)), true);
		return players.size();
	}

	private static int kit(CommandSourceStack source, Collection<ServerPlayer> players) throws CommandSyntaxException {
		String[] kit = {"updraft_glider", "grappling_hook", "updraft_shard", "updraft_cushion", "updraft_column", "updraft_ore",
			"updraft_drill", "updraft_charge"};
		int[] counts = {1, 1, 64, 16, 16, 4, 1, 8};
		for (ServerPlayer player : players) {
			for (int i = 0; i < kit.length; i++) {
				add(source.getServer(), player, entry(kit[i]), counts[i]);
			}
		}
		source.sendSuccess(() -> DebugChat.auto("Gave the updraft kit (glider, hook, 64 shards, 16 cushions, 16 columns, 4 ore, drill, 8 charges) to "
			+ names(players)), true);
		return players.size();
	}

	private static Entry entry(String name) {
		return ENTRIES.stream().filter(e -> e.name().equals(name)).findFirst().orElseThrow();
	}

	/** Adds {@code count} of the item in full stacks; what doesn't fit is dropped at the player's feet. */
	private static void add(MinecraftServer server, ServerPlayer player, Entry entry, int count) {
		int left = count;
		while (left > 0) {
			ItemStack stack = entry.make().apply(server);
			int n = Math.min(left, stack.getMaxStackSize());
			stack.setCount(n);
			left -= n;
			if (!player.getInventory().add(stack) && !stack.isEmpty()) {
				player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
			}
		}
	}

	private static String names(Collection<ServerPlayer> players) {
		return players.size() == 1 ? players.iterator().next().getName().getString() : players.size() + " players";
	}
}
