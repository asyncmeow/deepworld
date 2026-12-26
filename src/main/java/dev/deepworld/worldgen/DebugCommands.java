package dev.deepworld.worldgen;

import dev.deepworld.content.RockBlast;
import dev.deepworld.world.DeepConfig;
import dev.deepworld.world.RevealManager;
import dev.deepworld.worldgen.EngineManager;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;

/** Operator commands used to exercise the deep-world systems on a dev server. */
public final class DebugCommands {
	private DebugCommands() {
	}

	public static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
			dispatcher.register(Commands.literal("deepworld")
				.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
				.then(dev.deepworld.content.DeepItems.giveCommand())
				.then(gotoCommand())
				.then(Commands.literal("charge")
					.executes(context -> chargeStrength(context.getSource()))
					.then(Commands.literal("energy")
						.then(Commands.argument("amount", net.minecraft.commands.arguments.DoubleArgument.doubleArg(RockBlast.LEAST_ENERGY, RockBlast.MOST_ENERGY))
							.executes(context -> setCharge(context.getSource(), java.util.Map.of("charge_energy", DeepConfig.text(net.minecraft.commands.arguments.DoubleArgument.getDouble(context, "amount")))))))
					.then(Commands.literal("softest")
						.then(Commands.argument("hardness", net.minecraft.commands.arguments.DoubleArgument.doubleArg(RockBlast.SOFTEST_LEAST, RockBlast.SOFTEST_MOST))
							.executes(context -> setCharge(context.getSource(), java.util.Map.of("charge_softest", DeepConfig.text(net.minecraft.commands.arguments.DoubleArgument.getDouble(context, "hardness")))))))
					.then(Commands.literal("reach")
						.then(Commands.argument("blocks", net.minecraft.commands.arguments.IntegerArgument.integer(1, RockBlast.LONGEST_REACH))
							.executes(context -> setCharge(context.getSource(), java.util.Map.of("charge_reach", Integer.toString(net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "blocks")))))))
					.then(Commands.literal("reload")
						.executes(context -> {
							RockBlast.loadStrength();
							return chargeStrength(context.getSource());
						}))
					.then(Commands.literal("reset")
						.executes(context -> setCharge(context.getSource(), java.util.Map.of("charge_energy", "", "charge_softest", "", "charge_reach", "")))))
				.then(Commands.literal("nightvision")
					.executes(context -> nightVision(context.getSource(), java.util.List.of(context.getSource().getPlayerOrException())))
					.then(Commands.argument("targets", net.minecraft.commands.arguments.EntityArgument.players())
						.executes(context -> nightVision(context.getSource(),
							net.minecraft.commands.arguments.EntityArgument.getPlayers(context, "targets")))))
				.then(Commands.literal("hole")
					.then(Commands.literal("mark")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							var chunkPos = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
							var state = dev.deepworld.world.DeepWorldState.get(level);
							boolean added = state.addHole(chunkPos.pack());
							PregenManager.anchor(state, chunkPos);
							source.sendSuccess(() -> DebugChat.auto(
								(added ? "Marked chunk " + chunkPos + " as a hole" : "Chunk " + chunkPos + " was already a hole")
									+ ". Shadow chunks generated from now on keep only ordinary caves around it."
									+ " Its own caverns are also built into ones already generated; nothing else there changes."), true);
							return 1;
						}))
					.then(Commands.literal("info")
						.executes(context -> HoleInfo.run(context.getSource())))
					.then(Commands.literal("biomes")
						.executes(context -> HoleInfo.biomes(context.getSource())))
					.then(Commands.literal("detail")
						.then(Commands.argument("key", net.minecraft.commands.arguments.StringArgument.greedyString())
							.executes(context -> HoleInfo.detail(context.getSource(),
								net.minecraft.commands.arguments.StringArgument.getString(context, "key")))))
					.then(Commands.literal("test")
						.executes(context -> {
							HoleTest.start(context.getSource(), 3);
							return 1;
						}))
					.then(Commands.literal("showcase")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							BlockPos from = BlockPos.containing(source.getPosition());
							var state = dev.deepworld.world.DeepWorldState.get(level);
							net.minecraft.world.level.ChunkPos best = null;
							double bestDistance = Double.MAX_VALUE;
							for (long key : state.holeChunkKeys()) {
								var hole = net.minecraft.world.level.ChunkPos.unpack(key);
								double distance = Math.hypot(hole.getMiddleBlockX() - from.getX(), hole.getMiddleBlockZ() - from.getZ());
								if (distance < bestDistance) {
									bestDistance = distance;
									best = hole;
								}
							}
							if (best == null) {
								source.sendFailure(net.minecraft.network.chat.Component.literal("No holes registered"));
								return 0;
							}
							Showcase showcase = Showcase.of(best);
							// Shape profile (before the deep terrain's own caves): sampled columns inside.
							int columns = 0;
							long open = 0;
							int highest = Integer.MIN_VALUE;
							int tallColumns = 0;
							java.util.Random random = new java.util.Random(1);
							for (int i = 0; i < 400; i++) {
								double angle = random.nextDouble() * Math.PI * 2.0;
								double radius = Math.sqrt(random.nextDouble()) * Showcase.RADIUS * 1.3;
								int x = (int) (showcase.centreX() + Math.cos(angle) * radius);
								int z = (int) (showcase.centreZ() + Math.sin(angle) * radius);
								Showcase.Column column = showcase.column(x, z);
								int columnOpen = 0;
								int columnTop = Integer.MIN_VALUE;
								for (int y = Showcase.MIN_Y; y <= Showcase.MAX_Y; y += 2) {
									if (column.value(y) < 0.0F) {
										columnOpen += 2;
										columnTop = y;
									}
								}
								if (columnOpen > 0) {
									columns++;
									open += columnOpen;
									highest = Math.max(highest, columnTop);
									if (columnOpen >= 400) {
										tallColumns++;
									}
								}
							}
							String text = String.format("Showcase of hole %s: centre %d, %d (%d blocks away); tunnel leaves the hole at about Y -1760%n"
									+ "  shape: %d of 400 sampled columns open, average %d blocks open, %d columns open 400+ blocks, highest open Y %d",
								best, (int) showcase.centreX(), (int) showcase.centreZ(),
								(int) Math.hypot(showcase.centreX() - from.getX(), showcase.centreZ() - from.getZ()),
								columns, columns == 0 ? 0 : open / columns, tallColumns, highest);
							int[] pregen = ShowcasePrep.fullProgress(state, best);
							String full = text + (pregen == null ? "\n  whole-showcase generation: not started (/deepworld hole showcasepregen)"
								: "\n  whole-showcase generation: " + pregen[1] + " of " + pregen[0] + " chunks done");
							source.sendSuccess(() -> DebugChat.auto(full), false);
							return 1;
						}))
					.then(Commands.literal("showcasepregen")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							var state = dev.deepworld.world.DeepWorldState.get(level);
							BlockPos from = BlockPos.containing(source.getPosition());
							net.minecraft.world.level.ChunkPos best = null;
							double bestDistance = Double.MAX_VALUE;
							for (long key : state.holeChunkKeys()) {
								var hole = net.minecraft.world.level.ChunkPos.unpack(key);
								double distance = Math.hypot(hole.getMiddleBlockX() - from.getX(), hole.getMiddleBlockZ() - from.getZ());
								if (distance < bestDistance) {
									bestDistance = distance;
									best = hole;
								}
							}
							if (best == null) {
								source.sendFailure(net.minecraft.network.chat.Component.literal("No holes registered (use /deepworld hole mark)"));
								return 0;
							}
							boolean started = ShowcasePrep.startFull(state, best);
							int[] progress = ShowcasePrep.fullProgress(state, best);
							net.minecraft.world.level.ChunkPos target = best;
							source.sendSuccess(() -> DebugChat.auto(
								(started ? "Started generating" : "Already generating") + " the whole showcase of hole " + target + ": "
									+ progress[1] + " of " + progress[0] + " chunks done (nearest the tunnel exit first, in the background,"
									+ " paused while the server is busy). Run again to see progress."), true);
							return 1;
						})))
				.then(Commands.literal("place")
					.then(Commands.literal("firstmineshaft")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							BlockPos at = BlockPos.containing(source.getPosition());
							boolean placed = FirstHoleMineshaft.place(level, net.minecraft.world.level.ChunkPos.containing(at), at.getY());
							source.sendSuccess(() -> DebugChat.auto(placed
								? "Placed the first-hole mineshaft here (see the console for where its room is)"
								: "No candidate layout fit here"), true);
							return placed ? 1 : 0;
						}))
					.then(Commands.literal("otherhole")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							var hole = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
							boolean placed = AnchorSystem.forcePlace(level, "other_hole", hole);
							var beacon = OtherHole.layouts(hole, level.getSeed()).stream().map(l -> l.beacon().toShortString())
								.collect(java.util.stream.Collectors.joining(" and "));
							source.sendSuccess(() -> DebugChat.auto(placed
								? "Placed the Other Holes beside " + hole + "; beacons at " + beacon
								: "Couldn't place the Other Hole here (space already filled?)"), true);
							return placed ? 1 : 0;
						}))
					.then(Commands.literal("holevillage")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							var hole = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
							boolean placed = AnchorSystem.forcePlace(level, HoleVillageAnchor.ID, hole);
							source.sendSuccess(() -> DebugChat.auto(placed
								? "Placed a cave village beside " + hole + " (see the console for where)"
								: "Couldn't place a cave village here (space already filled?)"), true);
							return placed ? 1 : 0;
						}))
					.then(anchoredPlaceCommands())
					.then(Commands.literal("lastvillage")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								ServerLevel level = context.getSource().getLevel();
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								boolean placed = AnchorSystem.forcePlace(level, LastVillage.ID, net.minecraft.world.level.ChunkPos.containing(pos));
								context.getSource().sendSuccess(() -> DebugChat.auto(placed
									? "Building the Last Village beside " + net.minecraft.world.level.ChunkPos.containing(pos) + " (see the console)"
									: "Couldn't place the Last Village there yet (already placed, or its area is still generating; it's queued)"), true);
								return placed ? 1 : 0;
							})))
					.then(Commands.literal("engine")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								ServerLevel level = context.getSource().getLevel();
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								boolean started = EngineManager.start(level, pos);
								context.getSource().sendSuccess(
									() -> DebugChat.auto(started ? "Engine started" : "Engine already active"), false
								);
								return started ? 1 : 0;
							}))))
				.then(Commands.literal("dig")
					.then(Commands.literal("clearto")
						.then(Commands.argument("y", net.minecraft.commands.arguments.IntegerArgument.integer(-2032, 320))
							.executes(context -> {
								var source = context.getSource();
								ServerLevel level = source.getLevel();
								if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
									source.sendFailure(net.minecraft.network.chat.Component.literal("Only works in the overworld"));
									return 0;
								}
								int y = net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "y");
								var chunkPos = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
								long start = System.nanoTime();
								DebugPickaxe.ClearResult result = DebugPickaxe.clearChunkTo(level, chunkPos, y);
								long ms = (System.nanoTime() - start) / 1_000_000L;
								source.sendSuccess(() -> DebugChat.auto("Cleared chunk " + chunkPos.x() + ", " + chunkPos.z() + " down to Y " + y
									+ ": " + result.cleared() + " blocks removed (bedrock kept), " + result.walled() + " glass placed around fluids ("
									+ ms + " ms). Reveal paused: " + RevealManager.isPaused()), true);
								return 1;
							})))
					.then(Commands.literal("exposebedrock")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
								source.sendFailure(net.minecraft.network.chat.Component.literal("Only works in the overworld"));
								return 0;
							}
							var chunkPos = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
							DebugPickaxe.ClearResult result = DebugPickaxe.clearChunk(level, chunkPos, 0);
							source.sendSuccess(() -> DebugChat.auto(
								"Exposed all bedrock in chunk " + chunkPos + ": " + result.cleared() + " blocks removed, "
									+ result.walled() + " glass placed around fluids. Reveal paused: " + RevealManager.isPaused()), true);
							return 1;
						}))
					.then(Commands.literal("clearchunk")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
								source.sendFailure(net.minecraft.network.chat.Component.literal("Only works in the overworld"));
								return 0;
							}
							var chunkPos = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
							long start = System.nanoTime();
							DebugPickaxe.ClearResult result = DebugPickaxe.clearChunk(level, chunkPos);
							long ms = (System.nanoTime() - start) / 1_000_000L;
							source.sendSuccess(() -> DebugChat.auto(
								"Cleared chunk " + chunkPos + ": " + result.cleared()
									+ " blocks removed (lowest start y=" + result.bottomY() + "), " + result.walled() + " glass placed around fluids (" + ms + " ms)"
							), true);
							return 1;
						})))
				.then(Commands.literal("sim")
					.then(Commands.literal("dig")
						.executes(context -> {
							SimDig.start(context.getSource(), 4);
							return 1;
						})
						.then(Commands.argument("ticks", net.minecraft.commands.arguments.IntegerArgument.integer(1, 100))
							.executes(context -> {
								SimDig.start(context.getSource(), net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "ticks"));
								return 1;
							})
							.then(Commands.argument("stop", net.minecraft.commands.arguments.IntegerArgument.integer(-2032, 320))
								.executes(context -> {
									SimDig.start(context.getSource(), net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "ticks"),
										net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "stop"));
									return 1;
								}))))
					.then(Commands.literal("move")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								boolean moved = SimDig.moveTo(context.getSource().getLevel(), pos);
								context.getSource().sendSuccess(() -> DebugChat.auto(moved ? "Moved the simulated player to " + pos.toShortString()
									: "No simulated player (start one with /deepworld sim dig)"), false);
								return moved ? 1 : 0;
							})))
					.then(Commands.literal("stop")
						.executes(context -> {
							SimDig.stop();
							context.getSource().sendSuccess(() -> DebugChat.auto("Simulated dig stopped"), true);
							return 1;
						})))
				.then(Commands.literal("reveal")
					.then(Commands.literal("now")
						.executes(context -> {
							ServerLevel level = context.getSource().getLevel();
							RevealManager.forceReveal(level, BlockPos.containing(context.getSource().getPosition()));
							return 1;
						}))
					.then(Commands.literal("pause")
						.executes(context -> {
							RevealManager.setPaused(true);
							context.getSource().sendSuccess(() -> DebugChat.auto(
								"Reveal paused: the trigger won't be checked until /deepworld reveal resume (cleared on restart)"), true);
							return 1;
						}))
					.then(Commands.literal("resume")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							RevealManager.setPaused(false);
							RevealManager.checkNow(level);
							boolean revealed = dev.deepworld.world.DeepWorldState.get(level).isRevealed();
							source.sendSuccess(() -> DebugChat.auto(
								revealed ? "Reveal resumed: the trigger conditions were met, reveal started"
									: "Reveal resumed: not triggered (need " + RevealManager.REQUIRED_SUNLIT_BEDROCK
										+ " bedrock columns open to the sky within 1 chunk of a player)"), true);
							return 1;
						}))
					.then(Commands.literal("undo")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							int restored = RevealManager.unreveal(level);
							source.sendSuccess(() -> DebugChat.auto(
								"Un-revealed: restoring the bedrock band in " + restored + " chunks. Anything you dug stays dug."), true);
							return 1;
						}))
					.then(Commands.literal("progress")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								ServerLevel level = context.getSource().getLevel();
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								var chunkPos = net.minecraft.world.level.ChunkPos.containing(pos);
								var state = dev.deepworld.world.DeepWorldState.get(level);
								var report = FillManager.progressReport(level, state, chunkPos);
								int sunlit = RevealManager.sunlitBedrockColumns(level, chunkPos);
								String blocker = report.lowestBlocker() == null ? "none"
									: report.lowestBlockerState().getBlock().getName().getString() + " at "
										+ report.lowestBlocker().toShortString();
								String text = String.format(
									"Chunk %s: cleared %d/256 columns (only used to pre-fill ahead of a hole), blocked %d, untouched %d. "
										+ "Lowest natural block left: %s. Tracked changes in chunk: %d (solid blocks dug: %d, a hole at 1536). "
										+ "Bedrock columns open to the sky: %d (need %d, triggers the reveal). Revealed: %s",
									chunkPos, report.cleared(), report.blocked(), report.untouched(), blocker,
									state.changedCountInChunk(chunkPos), state.dugCountInChunk(chunkPos), sunlit, RevealManager.REQUIRED_SUNLIT_BEDROCK, state.isRevealed()
								);
								context.getSource().sendSuccess(() -> DebugChat.auto(text), false);
								return report.cleared();
							}))))
				.then(Commands.literal("fill")
					.then(Commands.literal("area")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								ServerLevel level = context.getSource().getLevel();
								fillAround(level, pos);
								return 1;
							})))
					.then(Commands.literal("section")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								ServerLevel level = context.getSource().getLevel();
								FillManager.debugFillSection(level, pos);
								return 1;
							})))
					.then(Commands.literal("compare")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> {
								ServerLevel level = context.getSource().getLevel();
								BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
								int mismatches = FillManager.debugCompareSection(level, pos);
								context.getSource().sendSuccess(
									() -> DebugChat.auto("Section mismatches: " + mismatches), false
								);
								return mismatches;
							})))
					.then(Commands.literal("recopy")
						.then(Commands.argument("radius", net.minecraft.commands.arguments.IntegerArgument.integer(0, 8))
							.executes(context -> recopy(context.getSource(), net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "radius"))))
						.executes(context -> recopy(context.getSource(), 1)))
					.then(Commands.literal("resetchunk")
						.executes(context -> {
							var source = context.getSource();
							var player = source.getPlayerOrException();
							ServerLevel level = source.getLevel();
							if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
								source.sendFailure(net.minecraft.network.chat.Component.literal("Only works in the overworld"));
								return 0;
							}
							var chunkPos = player.chunkPosition();
							boolean started = FillManager.resetChunk(level, chunkPos, () -> {
								int x = player.getBlockX();
								int z = player.getBlockZ();
								int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
								player.teleportTo(x + 0.5, y, z + 0.5);
								source.sendSuccess(
									() -> DebugChat.auto("Reset chunk " + chunkPos + " and moved you to the surface (y=" + y + ")"), true
								);
							});
							if (!started) {
								source.sendFailure(net.minecraft.network.chat.Component.literal("Chunk isn't loaded or the pristine dimension is missing"));
								return 0;
							}
							source.sendSuccess(() -> DebugChat.auto("Regenerating chunk " + chunkPos + "..."), false);
							return 1;
						}))
					.then(Commands.literal("pregen")
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							var chunkPos = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
							PregenManager.anchor(dev.deepworld.world.DeepWorldState.get(level), chunkPos);
							source.sendSuccess(() -> DebugChat.auto(
								"Generating shadow chunks within " + PregenManager.RADIUS_CHUNKS + " chunks of " + chunkPos
									+ " in the background. Remaining: " + PregenManager.queued()), true);
							return 1;
						}))
					.then(Commands.literal("pregenstatus")
						.executes(context -> {
							context.getSource().sendSuccess(() -> DebugChat.auto(
								"Shadow chunks left to generate: " + PregenManager.queued() + " ("
									+ PregenManager.debugStatus(context.getSource().getLevel().getGameTime()) + ")"), false);
							return PregenManager.queued();
						})))
				.then(Commands.literal("stats")
					.then(Commands.literal("fill")
						.executes(context -> {
							boolean on = FillManager.toggleStats();
							context.getSource().sendSuccess(
								() -> DebugChat.auto("Fill stats logging " + (on ? "on (every 5s in console)" : "off")), false
							);
							return 1;
						}))
					.then(Commands.literal("net")
						.executes(context -> {
							for (String line : NetStats.report(15)) {
								context.getSource().sendSuccess(() -> DebugChat.auto(line), false);
							}
							return 1;
						})
						.then(Commands.literal("reset").executes(context -> {
							NetStats.reset();
							context.getSource().sendSuccess(() -> DebugChat.auto("Network stats reset"), false);
							return 1;
						}))
						.then(Commands.literal("watch")
							.then(Commands.argument("seconds", net.minecraft.commands.arguments.IntegerArgument.integer(0, 600))
								.executes(context -> {
									int seconds = net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "seconds");
									NetStats.watch(seconds);
									context.getSource().sendSuccess(() -> DebugChat.auto(seconds == 0 ? "Network stats logging off"
										: "Network stats logged every " + seconds + " s"), false);
									return 1;
								})))))
				.then(DebugChecks.command())
				.then(dev.deepworld.audio.AudioCommands.command())
				.then(Commands.literal("pack")
					.executes(context -> {
						var source = context.getSource();
						StringBuilder text = new StringBuilder("Resource pack: " + (dev.deepworld.world.DeepPack.url().isEmpty()
							? "not available (see the log)" : dev.deepworld.world.DeepPack.url()));
						text.append("\nsha1: ").append(dev.deepworld.world.DeepPack.hash()).append(", ").append(dev.deepworld.world.DeepPack.size()).append(" bytes");
						for (var player : source.getServer().getPlayerList().getPlayers()) {
							text.append("\n").append(player.getGameProfile().name()).append(": ")
								.append(dev.deepworld.world.DeepPack.hasPack(player) ? "loaded" : dev.deepworld.world.DeepPack.status(player))
								// What Polymer thinks (it picks textured blocks or their stand-ins from this).
								.append(", Polymer: ")
								.append(eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.hasMainPack(player.connection) ? "has the pack" : "no pack")
								.append(" (pack id ").append(eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.getMainUuid()).append(")");
						}
						source.sendSuccess(() -> DebugChat.auto(text.toString()), false);
						return 1;
					})
					.then(Commands.literal("push")
						.executes(context -> {
							var player = context.getSource().getPlayerOrException();
							dev.deepworld.world.DeepPack.push(player, false);
							context.getSource().sendSuccess(() -> DebugChat.auto("Sent the resource pack to you"), false);
							return 1;
						}))
					.then(Commands.literal("staged")
						.executes(context -> {
							var player = context.getSource().getPlayerOrException();
							dev.deepworld.world.DeepPack.push(player, true);
							return 1;
						})))
				.then(Commands.literal("debug")
					.then(Commands.literal("randomticks")
						.executes(context -> {
							dev.deepworld.world.DeepTicks.cullDeep = !dev.deepworld.world.DeepTicks.cullDeep;
							context.getSource().sendSuccess(() -> DebugChat.auto("Random ticks below the band: "
								+ (dev.deepworld.world.DeepTicks.cullDeep ? "only near players' heights" : "everywhere (vanilla)")), true);
							return 1;
						}))
					.then(Commands.literal("drill")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.executes(context -> debugDrill(context.getSource(), BlockPosArgument.getLoadedBlockPos(context, "pos"), false))
							.then(Commands.literal("breadth")
								.executes(context -> debugDrill(context.getSource(), BlockPosArgument.getLoadedBlockPos(context, "pos"), true)))))
					.then(Commands.literal("charge")
						.then(Commands.argument("pos", BlockPosArgument.blockPos())
							.then(Commands.argument("shards", net.minecraft.commands.arguments.IntegerArgument.integer(0, dev.deepworld.content.UpdraftCharge.MOST_SHARDS))
								.executes(context -> {
									// Spiked into the top of the block, charged and set off at once.
									ServerLevel level = context.getSource().getLevel();
									BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
									int shards = net.minecraft.commands.arguments.IntegerArgument.getInteger(context, "shards");
									dev.deepworld.content.UpdraftCharge.light(level,
										dev.deepworld.content.UpdraftCharge.spike(level, pos, net.minecraft.core.Direction.UP, shards));
									context.getSource().sendSuccess(() -> DebugChat.auto("Updraft charge: " + shards + " shards at " + pos.toShortString()), true);
									return 1;
								})))))
			)
		);
	}

	/** Saves charge values to the config, uses them and shows the result. */
	private static int setCharge(net.minecraft.commands.CommandSourceStack source, java.util.Map<String, String> values) {
		if (!RockBlast.saveStrength(values)) {
			source.sendFailure(net.minecraft.network.chat.Component.literal("Couldn't save to config/deepworld.properties"));
		}
		return chargeStrength(source);
	}

	/** Says how strong updraft charges are now, as the commands that would set it. */
	private static int chargeStrength(net.minecraft.commands.CommandSourceStack source) {
		double energy = RockBlast.energyPerShard();
		double softest = RockBlast.leastHardness();
		String text = String.format(java.util.Locale.ROOT,
			"Charge strength: energy %.0f, softest %.1f, reach %d. A shard breaks about %.0f blocks of deepslate, %.0f of stone or %.0f of netherrack.",
			energy, softest, RockBlast.mostReach(),
			energy / Math.max(softest, 3.0), energy / Math.max(softest, 1.5), energy / Math.max(softest, 0.4));
		source.sendSuccess(() -> DebugChat.auto(text), true);
		return 1;
	}

	/** Gives each player endless night vision without particles, or takes it away from those who have it. */
	private static int nightVision(net.minecraft.commands.CommandSourceStack source, java.util.Collection<net.minecraft.server.level.ServerPlayer> targets) {
		var effect = net.minecraft.world.effect.MobEffects.NIGHT_VISION;
		int on = 0;
		int off = 0;
		for (var player : targets) {
			var current = player.getEffect(effect);
			if (current != null && current.isInfiniteDuration()) {
				player.removeEffect(effect);
				off++;
			} else {
				player.addEffect(new net.minecraft.world.effect.MobEffectInstance(effect, net.minecraft.world.effect.MobEffectInstance.INFINITE_DURATION,
					0, true, false, true));
				on++;
			}
		}
		String result = "Night vision: " + (on > 0 ? "on for " + on : "") + (on > 0 && off > 0 ? ", " : "") + (off > 0 ? "off for " + off : "");
		source.sendSuccess(() -> DebugChat.auto(result), true);
		return targets.size();
	}

	/** Has the player (or the simulated one) break a block with a new drill, in survival mode, and says what that cost. */
	private static int debugDrill(net.minecraft.commands.CommandSourceStack source, BlockPos pos, boolean breadth)
		throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		var player = gotoPlayer(source);
		var before = player.getMainHandItem();
		var mode = player.gameMode();
		var drill = new net.minecraft.world.item.ItemStack(dev.deepworld.content.DeepContent.UPDRAFT_DRILL);
		if (breadth) {
			drill.enchant(player.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
				.getOrThrow(dev.deepworld.content.UpdraftDrill.BREADTH), 1);
		}
		int charge = dev.deepworld.content.UpdraftDrill.charge(drill);
		player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, drill);
		player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
		boolean broke;
		int damage;
		try {
			broke = player.gameMode.destroyBlock(pos);
			damage = charge - dev.deepworld.content.UpdraftDrill.charge(player.getMainHandItem());
		} finally {
			player.setGameMode(mode);
			player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, before);
		}
		source.sendSuccess(() -> DebugChat.auto("Drill: " + (broke ? "broke" : "couldn't break") + " " + pos.toShortString() + ", charge used " + damage), true);
		return broke ? 1 : 0;
	}

	private static void fillAround(ServerLevel level, BlockPos pos) {
		int centerSection = SectionPos.blockToSectionCoord(pos.getY());
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				FillManager.debugFillSection(level, pos.offset(dx * 16, 0, dz * 16));
			}
		}
	}

	/** The player running the command, or from the console, the simulated player (for tests). */
	private static net.minecraft.server.level.ServerPlayer gotoPlayer(net.minecraft.commands.CommandSourceStack source)
		throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		if (source.getPlayer() == null && SimDig.player() != null) {
			return SimDig.player();
		}
		return source.getPlayerOrException();
	}

	/** /deepworld goto <target> and /deepworld goto biome <biome>, as literals (so vanilla clients can tab-complete them). */
	private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack> gotoCommand() {
		var root = Commands.literal("goto");
		for (String target : DebugGoto.TARGETS) {
			root.then(Commands.literal(target).executes(context -> {
				String message = DebugGoto.start(gotoPlayer(context.getSource()), target, context.getSource());
				context.getSource().sendSuccess(() -> DebugChat.auto(message), false);
				return 1;
			}));
		}
		var biome = Commands.literal("biome");
		for (String name : DebugGoto.BIOMES) {
			biome.then(Commands.literal(name).executes(context -> {
				String message = DebugGoto.start(gotoPlayer(context.getSource()), "biome:" + name, context.getSource());
				context.getSource().sendSuccess(() -> DebugChat.auto(message), false);
				return 1;
			}));
		}
		root.then(biome);
		return root;
	}

	/** Copies the deep terrain round you again from the shadow (your own changes are kept). */
	private static int recopy(net.minecraft.commands.CommandSourceStack source, int radius) {
		net.minecraft.server.level.ServerLevel level = source.getLevel();
		BlockPos at = BlockPos.containing(source.getPosition());
		int minX = ((at.getX() >> 4) - radius) << 4;
		int minZ = ((at.getZ() >> 4) - radius) << 4;
		int maxX = (((at.getX() >> 4) + radius) << 4) + 15;
		int maxZ = (((at.getZ() >> 4) + radius) << 4) + 15;
		int sections = FillManager.refill(level, minX, level.getMinY(), minZ, maxX, -65, maxZ);
		source.sendSuccess(() -> DebugChat.auto("Copying " + sections + " sections again from the shadow, within " + radius
			+ " chunks (your changes are kept)"), true);
		return sections;
	}

	/** {@code place anchored <id>}: places a hole's anchored cave now, beside the hole nearest you (or your chunk). For tests
	 * whose simulated dig outruns generation (tick sprint), where the normal trigger never gets to place them. */
	private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack> anchoredPlaceCommands() {
		var anchored = Commands.literal("anchored");
		for (String id : java.util.List.of(UpdraftCave.ID, RootCave.ID, SnowCave.ID, CandleWarren.ID, OvergrowthCave.ID, SulfurCave.ID, SulfurCave.DEEP_ID, MirrorPassage.ID, ShardPassage.ID, LatticePassage.ID,
			LiftShaft.ID, CavernPassage.LOW_GRAVITY.id(), CavernPassage.SCALE_FIELDS.id(), CavernPassage.STOPPED_TIME.id())) {
			anchored.then(Commands.literal(id).executes(context -> {
				var source = context.getSource();
				ServerLevel level = source.getLevel();
				var here = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
				var nearest = HoleRegistry.nearWithin(here.getMinBlockX(), here.getMinBlockZ(), here.getMaxBlockX(), here.getMaxBlockZ(), 64);
				var hole = nearest.isEmpty() ? here : nearest.getFirst();
				boolean placed = AnchorSystem.forcePlace(level, id, hole);
				source.sendSuccess(() -> DebugChat.auto(placed ? "Placed " + id + " beside hole " + hole + " (see the console for where)"
					: "Couldn't place " + id + " beside " + hole + " (already placed, or its area isn't generated yet)"), true);
				return placed ? 1 : 0;
			}));
		}
		return anchored;
	}
}
