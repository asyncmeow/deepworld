package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.StructurePiece;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code /deepworld hole info}: what a hole passes on the way down, one short row each, top to bottom, with markers for
 * where you are and how far the hole is dug. Clicking a row shows its details (where it was placed, its middle, where
 * its tunnel meets the hole, progress for the showcase); unplaced things get {@code [place]}, and positions inside the
 * hole get {@code [dig to]}. The clicks are custom click events ({@link #CLICK}), handled on the server with no
 * confirmation screen, and only for players allowed the debug commands. {@code /deepworld hole biomes} lists the
 * biomes down the hole's middle the same way.
 */
public final class HoleInfo {
	public static final String MINESHAFT_ID = "first_hole_mineshaft";
	public static final Identifier CLICK = dev.deepworld.DeepWorld.id("hole_info");

	private HoleInfo() {
	}

	/** A row: what's at a depth. {@code anchored} is the structure to place for it when not placed (or null). */
	private record Row(String key, int top, int bottom, String label, boolean placed, String anchored, Details details) {
	}

	@FunctionalInterface
	private interface Details {
		void add(Out out);
	}

	/** Detail lines being built. */
	private static final class Out {
		final ChunkPos hole;
		final List<MutableComponent> lines = new ArrayList<>();

		Out(ChunkPos hole) {
			this.hole = hole;
		}

		void text(String text) {
			this.lines.add(Component.literal("    " + text).withStyle(ChatFormatting.GRAY));
		}

		/** "label at [x, y, z]", with [dig to] when the position is inside the hole. */
		void at(String label, BlockPos pos) {
			MutableComponent line = Component.literal("    " + label + " at ").withStyle(ChatFormatting.GRAY)
				.append(DebugChat.position(String.valueOf(pos.getX()), String.valueOf(pos.getY()), String.valueOf(pos.getZ())));
			if (inside(this.hole, pos)) {
				line.append(" ").append(button("[dig to]", "Dig the hole down to Y " + pos.getY(), action("dig", this.hole).putInt("y", pos.getY())));
			}
			this.lines.add(line);
		}
	}

	// ---- The command ----

	public static int run(CommandSourceStack source) {
		ServerLevel level = source.getLevel();
		if (level.dimension() != Level.OVERWORLD) {
			source.sendFailure(Component.literal("Only works in the overworld"));
			return 0;
		}
		DeepWorldState state = DeepWorldState.get(level);
		ChunkPos hole = nearestHole(state, ChunkPos.containing(BlockPos.containing(source.getPosition())));
		boolean registered = hole != null;
		if (hole == null) {
			hole = ChunkPos.containing(BlockPos.containing(source.getPosition()));
		}
		List<Row> rows = rows(level, state, hole, registered);
		MutableComponent out = Component.literal((registered ? "Hole " : "Chunk (not a hole) ") + hole.x() + ", " + hole.z()
			+ " (x " + hole.getMinBlockX() + ".." + hole.getMaxBlockX() + ", z " + hole.getMinBlockZ() + ".." + hole.getMaxBlockZ() + ")")
			.withStyle(ChatFormatting.GOLD);
		// Markers: where you are, and the bottom of the hole (merged when they're the same place).
		int hereY = (int) Math.floor(source.getPosition().y);
		boolean nearHole = Math.abs((BlockPos.containing(source.getPosition()).getX() >> 4) - hole.x()) <= 4
			&& Math.abs((BlockPos.containing(source.getPosition()).getZ() >> 4) - hole.z()) <= 4;
		int bottom = registered ? holeBottom(level, hole) : Integer.MIN_VALUE;
		List<Row> all = new ArrayList<>(rows);
		if (nearHole && bottom != Integer.MIN_VALUE && Math.abs(hereY - bottom) <= 2) {
			all.add(new Row("marker", hereY, hereY, "[you are here, hole bottom]", true, null, null));
		} else {
			if (nearHole) {
				all.add(new Row("marker", hereY, hereY, "[you are here]", true, null, null));
			}
			if (bottom != Integer.MIN_VALUE) {
				all.add(new Row("marker", bottom, bottom, "[hole bottom]", true, null, null));
			}
		}
		all.sort(Comparator.comparingInt(Row::top).reversed().thenComparing(row -> row.key().equals("marker") ? 0 : 1));
		int column = 0;
		for (Row row : all) {
			column = Math.max(column, width(yText(row.top(), row.bottom())));
		}
		for (Row row : all) {
			out.append("\n").append(rowLine(row, hole, column + 8));
		}
		source.sendSuccess(() -> out, false);
		return 1;
	}

	/** {@code /deepworld hole biomes}: the biomes down the hole's middle, one row per run. */
	public static int biomes(CommandSourceStack source) {
		ServerLevel level = source.getLevel();
		DeepWorldState state = DeepWorldState.get(level);
		ChunkPos here = ChunkPos.containing(BlockPos.containing(source.getPosition()));
		ChunkPos hole = nearestHole(state, here);
		boolean registered = hole != null;
		if (hole == null) {
			hole = here;
		}
		ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
		if (shadow == null) {
			source.sendFailure(Component.literal("No shadow dimension"));
			return 0;
		}
		NoiseBiomeResolver resolver = shadow.getChunkSource().getGenerator().getBiomeSource()
			.createUncachedResolver(shadow.getChunkSource().randomState());
		int qx = QuartPos.fromBlock(hole.getMiddleBlockX());
		int qz = QuartPos.fromBlock(hole.getMiddleBlockZ());
		MutableComponent out = Component.literal("Biomes down the middle of " + (registered ? "hole " : "chunk (not a hole) ")
			+ hole.x() + ", " + hole.z()).withStyle(ChatFormatting.GOLD);
		List<Object[]> runs = new ArrayList<>();
		String current = null;
		int runTop = -65;
		for (int y = -65; y >= -2033; y -= 4) {
			String name = null;
			if (y >= -2032) {
				Holder<Biome> biome = resolver.getNoiseBiome(qx, QuartPos.fromBlock(y), qz);
				name = biome.unwrapKey().map(key -> key.identifier().getPath()).orElse("?");
			}
			if (current != null && !current.equals(name)) {
				runs.add(new Object[]{runTop, y + 4, current});
			}
			if (name != null && !name.equals(current)) {
				runTop = y;
			}
			current = name;
		}
		int column = 0;
		for (Object[] run : runs) {
			column = Math.max(column, width(yText((int) run[0], (int) run[1])));
		}
		for (Object[] run : runs) {
			out.append("\n").append(yColumn((int) run[0], (int) run[1], column + 8))
				.append(Component.literal(((String) run[2]).replace('_', ' ')).withStyle(ChatFormatting.WHITE));
		}
		source.sendSuccess(() -> out, false);
		return 1;
	}

	/** {@code /deepworld hole detail <key>}: what clicking a row shows (for the console and tests). */
	public static int detail(CommandSourceStack source, String key) {
		ServerLevel level = source.getLevel();
		DeepWorldState state = DeepWorldState.get(level);
		ChunkPos here = ChunkPos.containing(BlockPos.containing(source.getPosition()));
		ChunkPos hole = nearestHole(state, here);
		boolean registered = hole != null;
		expand(source, level, state, registered ? hole : here, registered, key);
		return 1;
	}

	private static ChunkPos nearestHole(DeepWorldState state, ChunkPos here) {
		ChunkPos hole = null;
		double best = Double.MAX_VALUE;
		for (long key : state.holeChunkKeys()) {
			ChunkPos candidate = ChunkPos.unpack(key);
			double distance = Math.hypot(candidate.x() - here.x(), candidate.z() - here.z());
			if (distance < best && distance <= 4) {
				best = distance;
				hole = candidate;
			}
		}
		return hole;
	}

	// ---- Clicks ----

	/** Handles a click on one of the buttons (from {@code ServerGamePacketListenerImplMixin}). */
	public static void click(ServerPlayer player, Optional<net.minecraft.nbt.Tag> payload) {
		CommandSourceStack source = player.createCommandSourceStack();
		if (!Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS).test(source)) {
			return;
		}
		if (payload.isEmpty() || !(payload.get() instanceof CompoundTag tag)) {
			return;
		}
		ServerLevel level = player.level();
		if (level.dimension() != Level.OVERWORLD) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);
		ChunkPos hole = new ChunkPos(tag.getIntOr("hx", 0), tag.getIntOr("hz", 0));
		boolean registered = java.util.Arrays.stream(state.holeChunkKeys()).anyMatch(key -> key == hole.pack());
		String action = tag.getStringOr("action", "");
		switch (action) {
			case "expand" -> expand(source, level, state, hole, registered, tag.getStringOr("key", ""));
			case "dig" -> {
				int y = tag.getIntOr("y", 0);
				DebugPickaxe.ClearResult result = DebugPickaxe.clearChunkTo(level, hole, y);
				source.sendSuccess(() -> DebugChat.auto("Dug hole " + hole.x() + ", " + hole.z() + " down to Y " + y + ": "
					+ result.cleared() + " blocks removed, " + result.walled() + " glass placed round fluids"), false);
			}
			case "place" -> {
				String id = tag.getStringOr("id", "");
				String key = tag.getStringOr("key", "");
				AnchorSystem.Anchored structure = AnchorSystem.find(id);
				if (structure == null) {
					source.sendFailure(Component.literal("Nothing called " + id + " to place"));
					return;
				}
				boolean placed = AnchorSystem.forcePlace(level, id, hole);
				source.sendSuccess(() -> DebugChat.auto(placed ? "Placed " + id.replace('_', ' ') + " for hole " + hole.x() + ", " + hole.z()
					: "Couldn't place " + id.replace('_', ' ') + " yet (its area is still generating: try again in a moment)"), false);
				if (placed) {
					expand(source, level, state, hole, registered, key);
				}
			}
			default -> {
			}
		}
	}

	private static void expand(CommandSourceStack source, ServerLevel level, DeepWorldState state, ChunkPos hole, boolean registered, String key) {
		for (Row row : rows(level, state, hole, registered)) {
			if (!row.key().equals(key)) {
				continue;
			}
			MutableComponent out = Component.empty().append(Component.literal(yText(row.top(), row.bottom()) + " ").withStyle(ChatFormatting.AQUA))
				.append(Component.literal(capitalise(row.label())).withStyle(ChatFormatting.GOLD));
			Out lines = new Out(hole);
			if (row.details() != null) {
				row.details().add(lines);
			}
			if (!row.placed() && row.anchored() != null) {
				lines.lines.add(Component.literal("    ").append(button("[place]", "Place it now for this hole",
					action("place", hole).putString("id", row.anchored()).putString("key", row.key()))));
			}
			for (MutableComponent line : lines.lines) {
				out.append("\n").append(line);
			}
			source.sendSuccess(() -> out, false);
			return;
		}
	}

	private static ClickTag action(String action, ChunkPos hole) {
		return new ClickTag().putString("action", action).putInt("hx", hole.x()).putInt("hz", hole.z());
	}

	/** A payload being built (chained puts). */
	private static final class ClickTag {
		final CompoundTag tag = new CompoundTag();

		ClickTag putString(String key, String value) {
			this.tag.putString(key, value);
			return this;
		}

		ClickTag putInt(String key, int value) {
			this.tag.putInt(key, value);
			return this;
		}
	}

	private static MutableComponent button(String text, String hover, ClickTag tag) {
		return Component.literal(text).withStyle(style -> style.withColor(ChatFormatting.AQUA)
			.withClickEvent(new ClickEvent.Custom(CLICK, Optional.of(tag.tag)))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
	}

	// ---- Rows ----

	private static MutableComponent rowLine(Row row, ChunkPos hole, int column) {
		if (row.key().equals("marker")) {
			// The whole row in one bright colour, so it stands out in the list.
			return Component.literal("  ").append(yColumn(row.top(), row.bottom(), column).withStyle(ChatFormatting.LIGHT_PURPLE))
				.append(Component.literal(row.label()).withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
		}
		MutableComponent line = Component.literal("  ").append(yColumn(row.top(), row.bottom(), column));
		MutableComponent label = Component.literal(row.label()).withStyle(row.placed() ? ChatFormatting.WHITE : ChatFormatting.YELLOW);
		if (row.details() != null || row.anchored() != null) {
			label = label.withStyle(style -> style.withClickEvent(new ClickEvent.Custom(CLICK,
					Optional.of(action("expand", hole).putString("key", row.key()).tag)))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click for details"))));
		}
		line.append(label);
		if (!row.placed() && row.anchored() != null) {
			line.append(Component.literal(" (not placed)").withStyle(ChatFormatting.DARK_GRAY));
		}
		return line;
	}

	private static String yText(int top, int bottom) {
		return top == bottom ? "Y" + top : "Y" + top + ".." + bottom;
	}

	/** Width in pixels in the default chat font (each glyph's advance, including the 1-pixel gap). */
	private static int width(String text) {
		int width = 0;
		for (char c : text.toCharArray()) {
			width += switch (c) {
				case '.' -> 2;
				case ' ' -> 4;
				default -> 6;
			};
		}
		return width;
	}

	/**
	 * The Y column, padded to {@code column} pixels so the labels line up (the chat font isn't monospaced): spaces are 4
	 * pixels and bold spaces 5, which together make any width from 12 up.
	 */
	private static MutableComponent yColumn(int top, int bottom, int column) {
		String y = yText(top, bottom);
		int fill = Math.max(12, column - width(y));
		int bold = 0;
		while ((fill - 5 * bold) % 4 != 0) {
			bold++;
		}
		MutableComponent out = Component.literal(y).withStyle(ChatFormatting.AQUA);
		out.append(Component.literal(" ".repeat(bold)).withStyle(ChatFormatting.BOLD));
		out.append(Component.literal(" ".repeat((fill - 5 * bold) / 4)));
		return out;
	}

	private static String capitalise(String text) {
		return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
	}

	private static List<Row> rows(ServerLevel level, DeepWorldState state, ChunkPos hole, boolean registered) {
		List<Row> rows = new ArrayList<>();
		structuresInColumn(level, hole, rows);
		rows.add(new Row("bedrock", -60, -64, "bedrock band", true, null, null));

		BlockPos room = nearest(state.anchorPlacements(MINESHAFT_ID), hole, 4);
		if (room != null) {
			rows.add(new Row("mineshaft", room.getY(), room.getY(), "mineshaft room", true, null, out -> {
				out.at("room", room);
				out.at("hall", inner(hole, room, room.getY()));
			}));
		} else if (!state.isFirstHoleMineshaftPlaced()) {
			rows.add(new Row("mineshaft", 0, 0, "mineshaft room", false, null, out -> out.text("not placed (first hole only)")));
		}

		BlockPos dungeon = nearest(state.anchorPlacements(HoleDungeon.ID), hole, 2);
		if (dungeon != null) {
			rows.add(new Row(HoleDungeon.ID, dungeon.getY(), dungeon.getY(), "template dungeon", true, null, out -> {
				out.at("spawner", dungeon);
				out.text("the netherite upgrade template is in a chest here");
			}));
		} else if (NetheriteTemplate.missing(state)) {
			AnchorSystem.Anchored anchor = AnchorSystem.find(HoleDungeon.ID);
			rows.add(new Row(HoleDungeon.ID, anchor.depth(), anchor.depth(), "template dungeon", false, HoleDungeon.ID, out -> unplaced(out, anchor, hole)));
		}
		BlockPos lift = LiftShaft.near(state, hole);
		rows.add(new Row(LiftShaft.ID, LiftShaft.TOP, LiftShaft.BOTTOM, "lift shaft", lift != null, LiftShaft.ID, out -> {
			if (lift == null) {
				unplaced(out, AnchorSystem.find(LiftShaft.ID), hole);
				return;
			}
			LiftShaft.stations().forEach((name, floor) -> out.at(name, lift.atY(floor + 1)));
			out.at("missing column", lift.atY(LiftShaft.missingY()));
		}));
		LiftShaft.mines(level, hole).forEach((name, at) -> rows.add(new Row(LiftShaft.ID + ":" + name, at.getY(), at.getY(), name, true, null, out -> {
			out.at("first room", at);
			out.text("off the lift shaft");
		})));
		BlockPos mine = NEAREST_MINE.computeIfAbsent(hole, key -> {
			ServerLevel shadow = level.getServer().getLevel(FillManager.SHADOW_DIMENSION);
			return java.util.Optional.ofNullable(shadow == null ? null : DeepMineshaftStructure.nearest(shadow, key.getMiddleBlockPosition(0)));
		}).orElse(null);
		if (mine != null) {
			int away = (int) Math.hypot(mine.getX() - hole.getMiddleBlockX(), mine.getZ() - hole.getMiddleBlockZ());
			rows.add(new Row("deep_mineshaft", mine.getY(), mine.getY(), "deep mineshaft", true, null, out -> {
				out.at("first room", mine);
				out.text("the nearest one: " + away + " blocks from the hole");
			}));
		}
		cave(rows, state, hole, UpdraftCave.ID, "updraft cave", UpdraftCave.near(state, hole));
		cave(rows, state, hole, RootCave.ID, "root cave", RootCave.near(state, hole));
		cave(rows, state, hole, SnowCave.ID, "snowfall cave", SnowCave.near(state, hole));
		cave(rows, state, hole, CandleWarren.ID, "candle warren", CandleWarren.near(state, hole));
		cave(rows, state, hole, OvergrowthCave.ID, "overgrowth cave", OvergrowthCave.near(state, hole));

		BlockPos village = nearest(state.anchorPlacements(HoleVillageAnchor.ID), hole, 8);
		AnchorSystem.Anchored villageAnchor = AnchorSystem.find(HoleVillageAnchor.ID);
		int villageY = village != null ? village.getY() : villageAnchor.depthFor(hole);
		rows.add(new Row(HoleVillageAnchor.ID, villageY, villageY, "cave village", village != null, HoleVillageAnchor.ID, out -> {
			if (village != null) {
				out.at("placed", village);
				out.at("tunnel", inner(hole, village, village.getY()));
			} else {
				unplaced(out, villageAnchor, hole);
			}
		}));

		// The zones reached by passages from the hole.
		MirrorZones.Zone mirror = MirrorZones.forHole(hole);
		zone(rows, hole, MirrorPassage.ID, "mirror caves", MirrorPassage.near(state, hole),
			new BlockPos(mirror.cx(), mirror.cy(), mirror.cz()), 2 * mirror.across() + " across, " + 2 * mirror.along() + " long, "
				+ 2 * mirror.height() + " high");
		ShardZones.Zone shard = ShardZones.forHole(hole);
		List<ShardZones.Shard> shards = ShardZones.shardsIn(List.of(shard), shard.cx() - shard.rx(), shard.minY(), shard.cz() - shard.rz(),
			shard.cx() + shard.rx(), shard.maxY(), shard.cz() + shard.rz());
		zone(rows, hole, ShardPassage.ID, "shard field", ShardPassage.near(state, hole), new BlockPos(shard.cx(), shard.cy(), shard.cz()),
			2 * shard.rx() + " across, " + shards.size() + " shards");
		LatticeZones.Zone lattice = LatticeZones.forHole(hole);
		zone(rows, hole, LatticePassage.ID, "lattice", LatticePassage.near(state, hole), new BlockPos(lattice.cx(), lattice.cy(), lattice.cz()),
			"pool at Y " + lattice.poolTop());
		CavernZones.Zone bones = CavernZones.SKELETONS.forHole(hole);
		if (bones != null) {
			rows.add(new Row("skeleton_cavern", bones.cy(), bones.cy(), "skeleton cavern (off the scale fields)", true, null, out -> {
				out.at("middle", new BlockPos(bones.cx(), bones.cy(), bones.cz()));
				out.text(bones.rx() * 2 + " across");
			}));
		}
		for (CavernPassage passage : List.of(CavernPassage.LOW_GRAVITY, CavernPassage.SCALE_FIELDS, CavernPassage.STOPPED_TIME)) {
			CavernZones.Zone cavern = passage.zones().forHole(hole);
			zone(rows, hole, passage.id(), passage.zones().name.replace('_', ' ') + " cavern", passage.near(state, hole),
				new BlockPos(cavern.cx(), cavern.cy(), cavern.cz()), 2 * cavern.rx() + " across");
		}

		// The colour bands round the hole.
		for (String band : HoleLayout.BANDS) {
			int y = HoleLayout.depth(hole, band, Integer.MIN_VALUE);
			if (y == Integer.MIN_VALUE) {
				continue;
			}
			String colour = band.replace("_palette", "");
			rows.add(new Row("band:" + colour, y, y, colour + " band", true, null, out -> {
				out.text("a layer of " + colour + " rock round the hole, about 22 thick and 70 across");
				out.at("middle", new BlockPos(hole.getMiddleBlockX(), y, hole.getMiddleBlockZ()));
			}));
		}

		boolean otherPlaced = AnchorSystem.find("other_hole").isPlacedFor(state, hole);
		for (OtherHole.Layout layout : OtherHole.layouts(hole, level.getSeed())) {
			boolean placed = otherPlaced;
			String name = "Other Hole " + (char) ('A' + layout.index());
			for (int pass = 0; pass < OtherHole.passes(); pass++) {
				var point = layout.axis(pass, 0.0);
				BlockPos crossing = BlockPos.containing(point.x, point.y, point.z);
				rows.add(new Row("other:" + layout.index() + ":" + pass, crossing.getY(), crossing.getY(), name + " passes", placed, "other_hole",
					out -> out.at("crossing", crossing)));
			}
			rows.add(new Row("other:" + layout.index(), layout.beacon().getY(), layout.beacon().getY(), name + " beacon", placed, "other_hole",
				out -> out.at("beacon", layout.beacon())));
		}

		if (registered) {
			Showcase showcase = Showcase.of(hole);
			List<BlockPos> tunnel = showcase.tunnelCentre();
			rows.add(new Row("showcase", tunnel.getFirst().getY(), tunnel.getFirst().getY(), "showcase", true, null, out -> {
				out.at("tunnel leaves the hole", tunnel.getFirst());
				out.at("tunnel comes out", tunnel.getLast());
				out.at("middle", new BlockPos((int) showcase.centreX(), showcase.floorAt((int) showcase.centreX(), (int) showcase.centreZ()),
					(int) showcase.centreZ()));
				showcaseProgress(out, state, hole);
			}));
		}

		if (state.isLastVillagePlaced()) {
			BlockPos last = BlockPos.of(state.lastVillagePos());
			boolean here = Math.abs((last.getX() >> 4) - hole.x()) <= 16 && Math.abs((last.getZ() >> 4) - hole.z()) <= 16;
			rows.add(new Row(LastVillage.ID, last.getY() + 1, last.getY() + 1, here ? "Last Village" : "Last Village (at another hole)", true, null, out -> {
				out.at("placed", last);
				if (here) {
					out.at("tunnel", inner(hole, last, last.getY() + 1));
				}
			}));
		} else {
			AnchorSystem.Anchored lastAnchor = AnchorSystem.find(LastVillage.ID);
			rows.add(new Row(LastVillage.ID, -2015, -2015, "Last Village", false, LastVillage.ID, out -> unplaced(out, lastAnchor, hole)));
		}
		rows.add(new Row("floor", -2032, -2032, "floor", true, null, null));
		return rows;
	}

	/** A cave beside the hole (placed position, where it reaches the hole). */
	private static void cave(List<Row> rows, DeepWorldState state, ChunkPos hole, String id, String name, BlockPos placed) {
		AnchorSystem.Anchored anchor = AnchorSystem.find(id);
		int y = placed != null ? placed.getY() : anchor.depthFor(hole);
		rows.add(new Row(id, y, y, name, placed != null, id, out -> {
			if (placed != null) {
				out.at("placed", placed);
				out.at("tunnel", inner(hole, placed, placed.getY()));
			} else {
				unplaced(out, anchor, hole);
			}
		}));
	}

	/** A zone reached by a passage: where the passage ends, the zone's middle, where the passage meets the hole. */
	private static void zone(List<Row> rows, ChunkPos hole, String id, String name, BlockPos end, BlockPos middle, String size) {
		AnchorSystem.Anchored anchor = AnchorSystem.find(id);
		int y = end != null ? end.getY() : middle.getY();
		rows.add(new Row(id, y, y, name, end != null, id, out -> {
			if (end != null) {
				out.at("placed", end);
			}
			out.at("middle", middle);
			out.text(size);
			if (end != null) {
				out.at("tunnel", inner(hole, middle, end.getY()));
			} else {
				unplaced(out, anchor, hole);
			}
		}));
	}

	private static void unplaced(Out out, AnchorSystem.Anchored anchor, ChunkPos hole) {
		int at = anchor.depthFor(hole) + anchor.triggerAbove();
		out.text("not placed: places when someone in the hole gets to Y " + at);
	}

	/** Each hole's nearest deep mineshaft, looked for once (it's slow). */
	private static final Map<ChunkPos, java.util.Optional<BlockPos>> NEAREST_MINE = new ConcurrentHashMap<>();

	/** A new world is starting: forget what was found in the last one. */
	public static void reset() {
		NEAREST_MINE.clear();
	}

	/** Vanilla structures with pieces in the hole's column (mineshafts, strongholds, ...). */
	private static void structuresInColumn(ServerLevel level, ChunkPos hole, List<Row> rows) {
		LevelChunk chunk = level.getChunk(hole.x(), hole.z());
		var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		chunk.getAllReferences().forEach((structure, references) -> {
			var id = registry.getKey(structure);
			for (long reference : references) {
				ChunkPos startChunk = ChunkPos.unpack(reference);
				var start = level.getChunk(startChunk.x(), startChunk.z()).getStartForStructure(structure);
				if (start == null) {
					continue;
				}
				int top = Integer.MIN_VALUE;
				int bottom = Integer.MAX_VALUE;
				for (StructurePiece piece : start.getPieces()) {
					var box = piece.getBoundingBox();
					if (box.maxX() >= hole.getMinBlockX() && box.minX() <= hole.getMaxBlockX()
						&& box.maxZ() >= hole.getMinBlockZ() && box.minZ() <= hole.getMaxBlockZ()) {
						top = Math.max(top, box.maxY());
						bottom = Math.min(bottom, box.minY());
					}
				}
				if (top != Integer.MIN_VALUE) {
					String name = id == null ? "?" : id.getPath().replace('_', ' ');
					int t = top;
					int b = bottom;
					BlockPos startPos = start.getBoundingBox().getCenter();
					rows.add(new Row("structure:" + name + ":" + reference, t, b, name, true, null, out -> out.at("middle", startPos)));
				}
			}
		});
	}

	/** The lowest air reached straight down from the top in any column of the hole (how far it's dug). */
	private static int holeBottom(ServerLevel level, ChunkPos hole) {
		LevelChunk chunk = level.getChunk(hole.x(), hole.z());
		int lowest = Integer.MAX_VALUE;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) + 1;
				while (y > level.getMinY() && chunk.getBlockState(pos.set(hole.getMinBlockX() + x, y - 1, hole.getMinBlockZ() + z)).isAir()) {
					y--;
				}
				lowest = Math.min(lowest, y);
			}
		}
		return lowest == Integer.MAX_VALUE ? Integer.MIN_VALUE : lowest;
	}

	// ---- Showcase progress ----

	/** Earlier progress samples, for the rate: {millis, pregenerated chunks, copied sections}. */
	private static final Map<Long, long[]> SAMPLES = new ConcurrentHashMap<>();

	private static void showcaseProgress(Out out, DeepWorldState state, ChunkPos hole) {
		long[] progress = PreCopy.showcaseProgress(state, hole);
		long chunks = progress[0];
		long generated = progress[1];
		long sections = progress[2];
		long copied = progress[3];
		out.text("generated: " + generated + " of " + chunks + " chunks (" + percent(generated, chunks) + ")");
		out.text("copied: " + copied + " of " + sections + " sections (" + percent(copied, sections) + ")");
		long now = System.currentTimeMillis();
		long[] sample = SAMPLES.get(hole.pack());
		if (sample != null && now - sample[0] >= 10_000L) {
			double seconds = (now - sample[0]) / 1000.0;
			String generating = eta(generated - sample[1], chunks - generated, seconds);
			String copying = eta(copied - sample[2], sections - copied, seconds);
			out.text("about " + generating + " left to generate, " + copying + " to copy (rate over the last " + Math.round(seconds) + " s)");
		} else if (sample == null) {
			out.text("ask again in a while for an estimate of the time left");
		}
		if (sample == null || now - sample[0] > 300_000L) {
			SAMPLES.put(hole.pack(), new long[]{now, generated, copied});
		}
	}

	private static String percent(long part, long whole) {
		return whole == 0 ? "100%" : String.format(Locale.ROOT, "%.1f%%", 100.0 * part / whole);
	}

	private static String eta(long done, long left, double seconds) {
		if (left <= 0) {
			return "nothing";
		}
		if (done <= 0) {
			return "? (no progress since)";
		}
		long eta = (long) (left / (done / seconds));
		return eta >= 3600 ? (eta / 3600) + " h " + (eta % 3600) / 60 + " min" : eta >= 60 ? (eta / 60) + " min" : eta + " s";
	}

	// ---- Positions ----

	/** Whether a position is inside the hole's chunk. */
	private static boolean inside(ChunkPos hole, BlockPos pos) {
		return (pos.getX() >> 4) == hole.x() && (pos.getZ() >> 4) == hole.z();
	}

	/** Where something out to one side meets the hole: just inside the middle of that wall, at the given Y. */
	private static BlockPos inner(ChunkPos hole, BlockPos from, int y) {
		int dx = from.getX() - hole.getMiddleBlockX();
		int dz = from.getZ() - hole.getMiddleBlockZ();
		if (Math.abs(dx) >= Math.abs(dz)) {
			return new BlockPos(dx >= 0 ? hole.getMaxBlockX() : hole.getMinBlockX(), y, hole.getMiddleBlockZ());
		}
		return new BlockPos(hole.getMiddleBlockX(), y, dz >= 0 ? hole.getMaxBlockZ() : hole.getMinBlockZ());
	}

	private static BlockPos nearest(List<Long> placements, ChunkPos hole, int withinChunks) {
		for (long packed : placements) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= withinChunks && Math.abs((pos.getZ() >> 4) - hole.z()) <= withinChunks) {
				return pos;
			}
		}
		return null;
	}
}
