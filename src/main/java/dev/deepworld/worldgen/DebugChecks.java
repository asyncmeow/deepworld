package dev.deepworld.worldgen;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** {@code /deepworld check ...}: what the tests ask of a world (counts, comparisons, timings). */
final class DebugChecks {
	private DebugChecks() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> command() {
		return Commands.literal("check")
			.then(Commands.literal("zones")
				.executes(context -> {
					var source = context.getSource();
					LateZones.check(source.getServer().overworld(), net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition())));
					source.sendSuccess(() -> DebugChat.auto("Checking this hole's caverns (see the console)"), false);
					return 1;
				}))
			.then(Commands.literal("scale")
				.executes(context -> {
					var source = context.getSource();
					BlockPos pos = BlockPos.containing(source.getPosition());
					double want = dev.deepworld.world.ScaleField.target(pos.getX(), pos.getY(), pos.getZ());
					source.sendSuccess(() -> DebugChat.auto("Scale field at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()
						+ ": " + String.format(java.util.Locale.ROOT, "%.2f", want)), false);
					return 1;
				}))
			.then(Commands.literal("effects")
				.executes(context -> {
					var source = context.getSource();
					StringBuilder text = new StringBuilder("Breathing overgrowth hearts: " + dev.deepworld.world.Overgrowth.hearts() + " (" + dev.deepworld.world.Overgrowth.bigHearts() + " big)"
						+ ", veins out: " + dev.deepworld.world.Overgrowth.veins());
					for (net.minecraft.server.level.ServerPlayer player : source.getServer().overworld().players()) {
						text.append(String.format("%n%s at %s: biome %s, scale %.2f (field wants %.2f), low gravity %s", player.getName().getString(),
							player.blockPosition().toShortString(),
							player.level().getBiome(player.blockPosition()).unwrapKey().map(k -> k.identifier().toString()).orElse("?"),
							dev.deepworld.world.ScaleField.scaleOf(player),
							dev.deepworld.world.ScaleField.target(player.getBlockX(), player.getBlockY(), player.getBlockZ()),
							dev.deepworld.world.LowGravity.on(player)));
					}
					String result = text.toString();
					source.sendSuccess(() -> DebugChat.auto(result), false);
					return 1;
				}))
			.then(Commands.literal("biomemap")
				.executes(context -> {
					var source = context.getSource();
					ServerLevel shadow = source.getServer().getLevel(FillManager.SHADOW_DIMENSION);
					if (shadow == null) {
						source.sendFailure(net.minecraft.network.chat.Component.literal("Shadow dimension missing"));
						return 0;
					}
					BlockPos origin = BlockPos.containing(source.getPosition());
					var resolver = shadow.getChunkSource().getGenerator().getBiomeSource()
						.createUncachedResolver(shadow.getChunkSource().randomState());
					int[][] zones = {{-65, -500}, {-500, -1200}, {-1200, -2032}};
					String[] zoneNames = {"Faint -64..-500", "Strange -500..-1200", "Alien -1200..-2032"};
					for (int zone = 0; zone < zones.length; zone++) {
						java.util.Map<String, Integer> counts = new java.util.TreeMap<>();
						int total = 0;
						// 1024x1024 blocks around you, every 32 blocks, every 32 blocks of depth.
						for (int x = -512; x < 512; x += 32) {
							for (int z = -512; z < 512; z += 32) {
								for (int y = zones[zone][0]; y > zones[zone][1]; y -= 32) {
									var biome = resolver.getNoiseBiome(
										net.minecraft.core.QuartPos.fromBlock(origin.getX() + x), net.minecraft.core.QuartPos.fromBlock(y),
										net.minecraft.core.QuartPos.fromBlock(origin.getZ() + z));
									String name = biome.unwrapKey().map(key -> key.identifier().getPath()).orElse("?");
									counts.merge(name, 1, Integer::sum);
									total++;
								}
							}
						}
						final int sum = total;
						StringBuilder text = new StringBuilder(zoneNames[zone]).append(": ");
						counts.entrySet().stream()
							.sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
							.forEach(entry -> text.append(entry.getKey()).append(' ')
								.append(Math.round(100.0 * entry.getValue() / sum)).append("%  "));
						source.sendSuccess(() -> DebugChat.auto(text.toString()), false);
					}
					// The column you're in, from -64 down, one sample every 16 blocks, runs merged.
					StringBuilder column = new StringBuilder("Column here: ");
					String last = null;
					int runTop = -64;
					for (int y = -65; y >= -2032; y -= 16) {
						var biome = resolver.getNoiseBiome(net.minecraft.core.QuartPos.fromBlock(origin.getX()),
							net.minecraft.core.QuartPos.fromBlock(y), net.minecraft.core.QuartPos.fromBlock(origin.getZ()));
						String name = biome.unwrapKey().map(key -> key.identifier().getPath()).orElse("?");
						if (!name.equals(last)) {
							if (last != null) {
								column.append(last).append(" ").append(runTop).append("..").append(y + 16).append(", ");
							}
							last = name;
							runTop = y;
						}
					}
					column.append(last).append(" ").append(runTop).append("..-2032");
					source.sendSuccess(() -> DebugChat.auto(column.toString()), false);
					return 1;
				}))
			.then(Commands.literal("caverns")
				.executes(context -> {
					var source = context.getSource();
					CavernField field = CavernField.current();
					if (field == null) {
						source.sendFailure(net.minecraft.network.chat.Component.literal("Cavern field not initialised (shadow dimension not loaded?)"));
						return 0;
					}
					BlockPos origin = BlockPos.containing(source.getPosition());
					var caverns = field.cavernsIn(origin.getX() - 300, -2032, origin.getZ() - 300, origin.getX() + 300, -65, origin.getZ() + 300);
					caverns.sort(java.util.Comparator.comparingInt(c -> -c.cy()));
					int lava = 0;
					int water = 0;
					StringBuilder text = new StringBuilder();
					for (var cavern : caverns) {
						String fluid = !cavern.flooded() ? "dry" : cavern.fluid().is(net.minecraft.world.level.block.Blocks.LAVA) ? "LAVA" : "water";
						if ("LAVA".equals(fluid)) lava++;
						if ("water".equals(fluid)) water++;
						text.append(String.format("%d %d %d r=%.0fx%.0f h=%.0f+%.0f %s%s%n", cavern.cx(), cavern.cy(), cavern.cz(),
							cavern.rx(), cavern.rz(), cavern.ryUp(), cavern.ryDown(), fluid,
							cavern.flooded() ? " to y=" + cavern.lakeLevel() : ""));
					}
					final String list = text.toString();
					final int total = caverns.size();
					final int lavaCount = lava;
					final int waterCount = water;
					source.sendSuccess(() -> DebugChat.auto(
						total + " caverns within 300 blocks (" + lavaCount + " lava, " + waterCount + " water):\n" + list), false);
					return total;
				}))
			.then(Commands.literal("lakes")
				.executes(context -> {
					var source = context.getSource();
					ServerLevel level = source.getLevel();
					CavernField field = CavernField.current();
					if (field == null) {
						source.sendFailure(net.minecraft.network.chat.Component.literal("Cavern field not initialised"));
						return 0;
					}
					BlockPos origin = BlockPos.containing(source.getPosition());
					int lakes = 0;
					int fluidBlocks = 0;
					int exposed = 0;
					BlockPos firstExposed = null;
					java.util.List<String> exposedKinds = new java.util.ArrayList<>();
					BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
					net.minecraft.core.Direction[] sides = {net.minecraft.core.Direction.DOWN, net.minecraft.core.Direction.NORTH,
						net.minecraft.core.Direction.SOUTH, net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.EAST};
					for (var cavern : field.cavernsIn(origin.getX() - 200, -2032, origin.getZ() - 200, origin.getX() + 200, -65, origin.getZ() + 200)) {
						if (!cavern.flooded()) {
							continue;
						}
						boolean loaded = true;
						for (int cx = cavern.minX() >> 4; cx <= cavern.maxX() >> 4 && loaded; cx++) {
							for (int cz = cavern.minZ() >> 4; cz <= cavern.maxZ() >> 4; cz++) {
								if (level.getChunkSource().getChunkNow(cx, cz) == null) {
									loaded = false;
									break;
								}
							}
						}
						if (!loaded) {
							continue;
						}
						lakes++;
						var lakeTag = cavern.fluid().is(net.minecraft.world.level.block.Blocks.LAVA)
							? net.minecraft.tags.FluidTags.LAVA : net.minecraft.tags.FluidTags.WATER;
						for (int x = cavern.minX(); x <= cavern.maxX(); x++) {
							for (int z = cavern.minZ(); z <= cavern.maxZ(); z++) {
								for (int y = cavern.minY(); y <= cavern.lakeLevel(); y++) {
									pos.set(x, y, z);
									if (!level.getFluidState(pos).is(lakeTag) || !level.getFluidState(pos).isSource()) {
										continue;
									}
									fluidBlocks++;
									for (var side : sides) {
										var neighbour = level.getBlockState(pos.relative(side));
										var neighbourFluid = neighbour.getFluidState();
										boolean open = neighbour.isAir() || (!neighbourFluid.isEmpty() && !neighbourFluid.is(lakeTag));
										if (open) {
											exposed++;
											if (exposedKinds.size() < 12) {
												BlockPos other = pos.relative(side);
												exposedKinds.add(pos.toShortString() + " " + side.getName() + "=" + neighbour.getBlock().builtInRegistryHolder().key().identifier().getPath()
													+ " at y-lake=" + (pos.getY() - cavern.lakeLevel())
													+ " tick=" + level.getFluidTicks().hasScheduledTick(pos, level.getFluidState(pos).getType())
													+ String.format(" d=%.3f d(other)=%.3f shell<%.3f centre=%d,%d,%d", field.distance(cavern, pos.getX(), pos.getY(), pos.getZ()),
														field.distance(cavern, other.getX(), other.getY(), other.getZ()), 1.0 + cavern.shell(), cavern.cx(), cavern.cy(), cavern.cz()));
											}
											if (firstExposed == null) {
												firstExposed = pos.immutable();
											}
											break;
										}
									}
								}
							}
						}
					}
					final int lakeCount = lakes;
					final int total = fluidBlocks;
					final int open = exposed;
					final BlockPos at = firstExposed;
					source.sendSuccess(() -> DebugChat.auto(
						"Lakes checked (fully loaded): " + lakeCount + ", lake fluid blocks: " + total
							+ ", with air or other fluid beside/below: " + open + (at == null ? "" : " (first at " + at.toShortString() + ")")
							+ "\n" + String.join("\n", exposedKinds)), false);
					return open;
				}))
			.then(Commands.literal("floatingfluids")
				.executes(context -> {
					var source = context.getSource();
					ServerLevel level = source.getLevel();
					BlockPos origin = BlockPos.containing(source.getPosition());
					var state = dev.deepworld.world.DeepWorldState.get(level);
					int floating = 0;
					int fluids = 0;
					BlockPos first = null;
					BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
					// Fluids with air directly below them, in filled sections within 3 chunks.
					var center = net.minecraft.world.level.ChunkPos.containing(origin);
					for (int cx = center.x() - 3; cx <= center.x() + 3; cx++) {
						for (int cz = center.z() - 3; cz <= center.z() + 3; cz++) {
							if (level.getChunkSource().getChunkNow(cx, cz) == null) {
								continue;
							}
							for (int sy = -127; sy <= -5; sy++) {
								if (!state.isFilled(dev.deepworld.world.DeepWorldState.sectionKey(cx, sy, cz))) {
									continue;
								}
								for (int x = 0; x < 16; x++) {
									for (int y = 0; y < 16; y++) {
										for (int z = 0; z < 16; z++) {
											pos.set(cx * 16 + x, sy * 16 + y, cz * 16 + z);
											if (!level.getFluidState(pos).isEmpty()) {
												fluids++;
											}
											if (!level.getFluidState(pos).isEmpty() && level.getBlockState(pos.below()).isAir()) {
												floating++;
												if (first == null) {
													first = pos.immutable();
												}
											}
										}
									}
								}
							}
						}
					}
					final int count = floating;
					final int total = fluids;
					final BlockPos at = first;
					source.sendSuccess(() -> DebugChat.auto(
						"Fluid blocks in filled sections: " + total + ", with air below: " + count + (at == null ? "" : " (first at " + at.toShortString() + ")")), false);
					return count;
				}))
			.then(Commands.literal("fluidedges")
				.then(Commands.argument("from", BlockPosArgument.blockPos())
					.then(Commands.argument("to", BlockPosArgument.blockPos())
						.executes(context -> {
							var source = context.getSource();
							ServerLevel level = source.getLevel();
							BlockPos a = BlockPosArgument.getBlockPos(context, "from");
							BlockPos b = BlockPosArgument.getBlockPos(context, "to");
							int sources = 0;
							int exposed = 0;
							int stuck = 0;
							BlockPos firstStuck = null;
							BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
							net.minecraft.core.Direction[] sides = {net.minecraft.core.Direction.DOWN, net.minecraft.core.Direction.NORTH,
								net.minecraft.core.Direction.SOUTH, net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.EAST};
							for (int x = Math.min(a.getX(), b.getX()); x <= Math.max(a.getX(), b.getX()); x++) {
								for (int z = Math.min(a.getZ(), b.getZ()); z <= Math.max(a.getZ(), b.getZ()); z++) {
									if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
										continue;
									}
									for (int y = Math.min(a.getY(), b.getY()); y <= Math.max(a.getY(), b.getY()); y++) {
										pos.set(x, y, z);
										var fluid = level.getFluidState(pos);
										if (fluid.isEmpty() || !fluid.isSource()) {
											continue;
										}
										sources++;
										boolean open = false;
										for (var side : sides) {
											if (level.getBlockState(pos.relative(side)).isAir()) {
												open = true;
												break;
											}
										}
										if (!open) {
											continue;
										}
										exposed++;
										if (!level.getFluidTicks().hasScheduledTick(pos, fluid.getType())) {
											stuck++;
											if (firstStuck == null) {
												firstStuck = pos.immutable();
											}
										}
									}
								}
							}
							final int s1 = sources;
							final int s2 = exposed;
							final int s3 = stuck;
							final BlockPos at = firstStuck;
							source.sendSuccess(() -> DebugChat.auto(
								"Fluid sources: " + s1 + ", with air beside/below: " + s2 + ", of those with no pending update: " + s3
									+ (at == null ? "" : " (first at " + at.toShortString() + ")")), false);
							return s3;
						}))))
			.then(Commands.literal("density")
				.then(Commands.argument("pos", BlockPosArgument.blockPos())
					.executes(context -> {
						var source = context.getSource();
						BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
						ServerLevel shadow = source.getServer().getLevel(FillManager.SHADOW_DIMENSION);
						var generator = (net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator) shadow.getChunkSource().getGenerator();
						var router = generator.generatorSettings().value().noiseRouter();
						float finalDensity = shadow.getChunkSource().randomState().sampleBlockValueUncached(router.finalDensity(), pos.getX(), pos.getY(), pos.getZ());
						StringBuilder text = new StringBuilder("Shadow at " + pos.toShortString() + ": final density " + finalDensity
							+ ", block " + shadow.getBlockState(pos).getBlock().getName().getString());
						for (Showcase showcase : Showcase.near(pos.getX(), pos.getZ(), pos.getX(), pos.getZ())) {
							text.append(", showcase main ").append(showcase.column(pos.getX(), pos.getZ()).value(pos.getY()))
								.append(", tunnel ").append(showcase.worm(pos.getX(), pos.getY(), pos.getZ()));
						}
						text.append(", guard weight ").append(HoleRegistry.weight(HoleRegistry.near(pos.getX(), pos.getZ(), pos.getX(), pos.getZ()), pos.getX(), pos.getZ()));
						source.sendSuccess(() -> DebugChat.auto(text.toString()), false);
						return 1;
					})))
			.then(Commands.literal("blockcount")
				.then(Commands.argument("block", net.minecraft.commands.arguments.blocks.BlockStateArgument.block())
					.then(Commands.argument("from", BlockPosArgument.blockPos())
						.then(Commands.argument("to", BlockPosArgument.blockPos())
							.executes(ctx -> {
								var source = ctx.getSource();
								ServerLevel level = source.getLevel();
								var block = net.minecraft.commands.arguments.blocks.BlockStateArgument.getBlock(ctx, "block").getState().getBlock();
								BlockPos a = BlockPosArgument.getBlockPos(ctx, "from");
								BlockPos b = BlockPosArgument.getBlockPos(ctx, "to");
								long count = 0;
								int chunks = 0;
								BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
								for (int cx = Math.min(a.getX(), b.getX()) >> 4; cx <= Math.max(a.getX(), b.getX()) >> 4; cx++) {
									for (int cz = Math.min(a.getZ(), b.getZ()) >> 4; cz <= Math.max(a.getZ(), b.getZ()) >> 4; cz++) {
										var chunk = level.getChunkSource().getChunkNow(cx, cz);
										if (chunk == null) {
											continue;
										}
										chunks++;
										for (int x = Math.max(cx * 16, Math.min(a.getX(), b.getX())); x <= Math.min(cx * 16 + 15, Math.max(a.getX(), b.getX())); x++) {
											for (int z = Math.max(cz * 16, Math.min(a.getZ(), b.getZ())); z <= Math.min(cz * 16 + 15, Math.max(a.getZ(), b.getZ())); z++) {
												for (int y = Math.min(a.getY(), b.getY()); y <= Math.max(a.getY(), b.getY()); y++) {
													if (chunk.getBlockState(pos.set(x, y, z)).is(block)) {
														count++;
													}
												}
											}
										}
									}
								}
								final long total = count;
								final int loaded = chunks;
								source.sendSuccess(() -> DebugChat.auto(
									"Count of " + block.getName().getString() + ": " + total + " in " + loaded + " loaded chunks"), false);
								return (int) Math.min(Integer.MAX_VALUE, total);
							})))))
			.then(Commands.literal("villages")
				.executes(context -> {
					var source = context.getSource();
					ServerLevel level = source.getLevel();
					BlockPos from = BlockPos.containing(source.getPosition());
					var state = dev.deepworld.world.DeepWorldState.get(level);
					StringBuilder text = new StringBuilder();
					if (state.isLastVillagePlaced()) {
						text.append("Last Village: ").append(BlockPos.of(state.lastVillagePos()).toShortString()).append("\n");
					}
					for (long packed : state.anchorPlacements(HoleVillageAnchor.ID)) {
						text.append("Hole village: ").append(BlockPos.of(packed).toShortString()).append("\n");
					}
					var cities = CaveVillageStructure.cities(from, 2000);
					text.append(cities.size()).append(" sculk cities within 2000 blocks");
					for (int i = 0; i < Math.min(3, cities.size()); i++) {
						BlockPos pos = cities.get(i);
						text.append("\n  ").append(pos.toShortString()).append(" (").append((int) Math.sqrt(pos.distSqr(from))).append(" away)");
					}
					text.append("\n");
					var random = CaveVillageStructure.near(from, 1000);
					text.append(random.size()).append(" random cave villages within 1000 blocks");
					for (int i = 0; i < Math.min(5, random.size()); i++) {
						BlockPos pos = random.get(i);
						text.append("\n  ").append(pos.toShortString()).append(" (").append((int) Math.sqrt(pos.distSqr(from))).append(" away)");
					}
					source.sendSuccess(() -> DebugChat.auto(text.toString()), false);
					return 1;
				}))
			.then(Commands.literal("structures")
				.executes(context -> {
					var source = context.getSource();
					ServerLevel level = source.getLevel();
					var center = net.minecraft.world.level.ChunkPos.containing(BlockPos.containing(source.getPosition()));
					var registry = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
					java.util.Map<String, int[]> stats = new java.util.TreeMap<>();
					java.util.Map<String, java.util.List<String>> where = new java.util.TreeMap<>();
					int radius = 24;
					for (int cx = center.x() - radius; cx <= center.x() + radius; cx++) {
						for (int cz = center.z() - radius; cz <= center.z() + radius; cz++) {
							var chunk = level.getChunkSource().getChunk(cx, cz,
								net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS, true);
							if (chunk == null) {
								continue;
							}
							chunk.getAllStarts().forEach((structure, start) -> {
								if (start.getPieces().isEmpty()) {
									return;
								}
								var key = registry.getKey(structure);
								String name = key == null ? "?" : key.getPath();
								int[] s2 = stats.computeIfAbsent(name, k -> new int[]{0, Integer.MAX_VALUE, Integer.MIN_VALUE, 0});
								var box = start.getBoundingBox();
								s2[0]++;
								var list = where.computeIfAbsent(name, k -> new java.util.ArrayList<>());
								if (list.size() < 3) {
									list.add(box.getCenter().toShortString());
								}
								s2[1] = Math.min(s2[1], box.minY());
								s2[2] = Math.max(s2[2], box.maxY());
								if (box.minY() < -64) {
									s2[3]++;
								}
							});
						}
					}
					StringBuilder text = new StringBuilder("Structure starts within " + radius + " chunks:");
					stats.forEach((name, s2) -> text.append("\n").append(name).append(": ").append(s2[0]).append(" starts, Y ")
						.append(s2[1]).append("..").append(s2[2]).append(", ").append(s2[3]).append(" below -64, e.g. ")
						.append(String.join("; ", where.get(name))));
					source.sendSuccess(() -> DebugChat.auto(text.toString()), false);
					return 1;
				}))
			.then(Commands.literal("mirror")
				.executes(context -> {
					var source = context.getSource();
					net.minecraft.server.level.ServerLevel level = source.getLevel();
					BlockPos at = BlockPos.containing(source.getPosition());
					StringBuilder text = new StringBuilder();
					for (MirrorZones.Zone zone : MirrorZones.near(at.getX() - 200, at.getY() - 200, at.getZ() - 200, at.getX() + 200, at.getY() + 200, at.getZ() + 200)) {
						// Each block in the zone's core on the reflected side against its reflection: solid or open.
						int checked = 0;
						int matched = 0;
						int open = 0;
						int ores = 0;
						int oresMatched = 0;
						int exposedOres = 0;
						BlockPos.MutableBlockPos a = new BlockPos.MutableBlockPos();
						BlockPos.MutableBlockPos b = new BlockPos.MutableBlockPos();
						for (int x = zone.minX(); x <= zone.maxX(); x++) {
							for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
								for (int y = zone.cy() - zone.height(); y <= zone.cy() + zone.height(); y++) {
									if (zone.weight(x, y, z) < 1.0F) {
										continue;
									}
									a.set(x, y, z);
									b.set(zone.normalX() ? 2 * zone.plane() - x : x, y, zone.normalX() ? z : 2 * zone.plane() - z);
									if (!level.hasChunk(a.getX() >> 4, a.getZ() >> 4) || !level.hasChunk(b.getX() >> 4, b.getZ() >> 4)) {
										continue;
									}
									net.minecraft.world.level.block.state.BlockState stateA = level.getBlockState(a);
									net.minecraft.world.level.block.state.BlockState stateB = level.getBlockState(b);
									boolean solidA = stateA.isSolid();
									boolean solidB = stateB.isSolid();
									boolean oreA = stateA.getBlock().getDescriptionId().endsWith("_ore");
									boolean oreB = stateB.getBlock().getDescriptionId().endsWith("_ore");
									if (oreA || oreB) {
										ores++;
										oresMatched += stateA.getBlock() == stateB.getBlock() ? 1 : 0;
										if (stateA.getBlock() != stateB.getBlock() && ores - oresMatched <= 4) {
											StringBuilder around = new StringBuilder();
											for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.values()) {
												BlockPos na = a.relative(direction);
												BlockPos nb = new BlockPos(zone.normalX() ? 2 * zone.plane() - na.getX() : na.getX(), na.getY(), zone.normalX() ? na.getZ() : 2 * zone.plane() - na.getZ());
												around.append(' ').append(direction.getName()).append('=')
													.append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(na).getBlock()).getPath()).append('/')
													.append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(nb).getBlock()).getPath());
											}
											dev.deepworld.DeepWorld.LOGGER.info("Mirror ore mismatch at {} ({}) vs {} ({}):{}", a.immutable(), stateA.getBlock(), b.immutable(), stateB.getBlock(), around);
										}
										if (oreA) {
											for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.values()) {
												var next = level.getBlockState(a.relative(direction));
												if (next.isAir() || !next.getFluidState().isEmpty()) {
													exposedOres++;
													break;
												}
											}
										}
									}
									checked++;
									matched += solidA == solidB ? 1 : 0;
									open += solidA ? 0 : 1;
								}
							}
						}
						int c = checked;
						text.append(String.format("Mirror zone at %d %d %d, plane %s = %d: %d of %d blocks match their reflection (%.1f%%), %.0f%% open; ores: %d of %d match, %d showing in walls on this side%n",
							zone.cx(), zone.cy(), zone.cz(), zone.normalX() ? "x" : "z", zone.plane(), matched, c,
							c == 0 ? 0.0 : 100.0 * matched / c, c == 0 ? 0.0 : 100.0 * open / c, oresMatched, ores, exposedOres));
					}
					String result = text.isEmpty() ? "No mirror zone within 200 blocks" : text.toString().strip();
					source.sendSuccess(() -> DebugChat.auto(result), false);
					return 1;
				}))
			.then(Commands.literal("brand")
				.executes(context -> {
					String brand = context.getSource().getServer().getServerModName();
					context.getSource().sendSuccess(
						() -> DebugChat.auto("Server brand: " + brand), false
					);
					return 1;
				}));
	}
}
