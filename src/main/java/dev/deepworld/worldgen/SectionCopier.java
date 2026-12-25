package dev.deepworld.worldgen;

import dev.deepworld.DeepWorld;
import dev.deepworld.world.DeepWorldState;
import dev.deepworld.worldgen.source.SourceChunk;
import eu.pb4.polymer.virtualentity.api.BlockWithElementHolder;
import eu.pb4.polymer.virtualentity.api.attachment.BlockBoundAttachment;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.storage.TagValueOutput;

import java.util.ArrayList;
import java.util.List;

/** Puts one section of a shadow chunk into the overworld: its blocks, light, fluids, chests, displays and entities. {@link FillManager} decides which and when. */
final class SectionCopier {
	private SectionCopier() {
	}

	static void copySection(ServerLevel level, LevelChunk target, SourceChunk shadow, int sectionY, DeepWorldState state) {
		int targetIndex = target.getSectionIndexFromSectionY(sectionY);
		LevelChunkSection source = shadow.section(sectionY);
		if (source == null || targetIndex < 0 || targetIndex >= target.getSections().length) {
			return;
		}
		LevelChunkSection oldSection = target.getSection(targetIndex);
		LevelChunkSection newSection = source.copy();
		// Recount before anything writes to the copy: mods that keep their own per-section data
		// (Lithium's random-tick map) set it up here, copy() doesn't, and setBlockState on a section
		// without it crashes. After this, setBlockState keeps the counts (and that data) current.
		newSection.recalcBlockCounts();
		int baseX = target.getPos().getMinBlockX();
		int baseY = SectionPos.sectionToBlockCoord(sectionY);
		int baseZ = target.getPos().getMinBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		// Preserve blocks a player has already changed in this section (most sections have none).
		if (state.changedCountInSection(DeepWorldState.sectionKey(target.getPos().x(), sectionY, target.getPos().z())) > 0) {
			for (int x = 0; x < 16; x++) {
				for (int y = 0; y < 16; y++) {
					for (int z = 0; z < 16; z++) {
						if (state.isChanged(pos.set(baseX + x, baseY + y, baseZ + z))) {
							newSection.setBlockState(x, y, z, oldSection.getBlockState(x, y, z), false);
						}
					}
				}
			}
		}

		boolean wasEmpty = oldSection.hasOnlyAir();
		target.getSections()[targetIndex] = newSection;

		copyBlockEntities(target, shadow, sectionY, state);
		attachDisplays(level, target, oldSection, newSection, baseX, baseY, baseZ);
		// POIs (workstations, beds, bells) come from the copied blocks themselves.
		level.getPoiManager().checkConsistencyWithBlocks(SectionPos.of(target.getPos(), sectionY), newSection);
		shadow.scheduleTicks(sectionY, target, level.getGameTime());
		wakeFluidsAtFaces(level, target.getPos(), sectionY);
		wakeOpenFluids(level, target.getPos(), sectionY, newSection);

		var lightEngine = level.getChunkSource().getLightEngine();
		boolean isEmpty = newSection.hasOnlyAir();
		if (wasEmpty != isEmpty) {
			lightEngine.updateSectionStatus(SectionPos.of(target.getPos(), sectionY), isEmpty);
			level.getChunkSource().onSectionEmptinessChanged(target.getPos().x(), sectionY, target.getPos().z(), isEmpty);
		}

		// Light only needs re-checking at emitters, and where changed blocks sit on a section
		// face (so light from neighbouring sections can flow in). Interior air is reached by
		// propagation from those, so there's no need to queue all 4096 positions.
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					BlockState oldState = oldSection.getBlockState(x, y, z);
					BlockState newState = newSection.getBlockState(x, y, z);
					if (oldState == newState) {
						continue;
					}
					boolean onFace = x == 0 || x == 15 || y == 0 || y == 15 || z == 0 || z == 15;
					if (onFace || newState.getLightEmission() > 0 || oldState.getLightEmission() > 0) {
						lightEngine.checkBlock(pos.set(baseX + x, baseY + y, baseZ + z));
					}
				}
			}
		}
	}

	/**
	 * Deep World's blocks are drawn by display entities that Polymer adds when one is placed or its chunk is loaded. Swapping
	 * in a whole section is neither, so without this a copied one shows as its plain stand-in until the chunk is next loaded.
	 */
	private static void attachDisplays(ServerLevel level, LevelChunk target, LevelChunkSection before, LevelChunkSection after, int baseX, int baseY, int baseZ) {
		java.util.function.Predicate<BlockState> drawn = state -> BlockWithElementHolder.get(state) != null;
		if (!before.maybeHas(drawn) && !after.maybeHas(drawn)) {
			return;
		}
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					BlockState now = after.getBlockState(x, y, z);
					BlockWithElementHolder block = BlockWithElementHolder.get(now);
					if (block == null && BlockWithElementHolder.get(before.getBlockState(x, y, z)) == null) {
						continue;
					}
					BlockPos pos = new BlockPos(baseX + x, baseY + y, baseZ + z);
					BlockBoundAttachment old = BlockBoundAttachment.get(target, pos);
					if (old != null) {
						if (old.getBlockState() == now) {
							continue;
						}
						old.destroy();
					}
					var holder = block == null ? null : block.createElementHolder(level, pos, now);
					if (holder != null) {
						BlockBoundAttachment.of(holder, level, target, pos, now);
					}
				}
			}
		}
	}

	/** A container whose loot has been rolled, so somebody has looked inside (or it never had any). */
	private static boolean isUsed(BlockEntity entity) {
		return entity instanceof net.minecraft.world.Container
			&& !(entity instanceof net.minecraft.world.RandomizableContainer random && random.getLootTable() != null);
	}

	private static void copyBlockEntities(LevelChunk target, SourceChunk shadow, int sectionY, DeepWorldState state) {
		java.util.Set<BlockPos> used = new java.util.HashSet<>();
		for (BlockPos pos : new ArrayList<>(target.getBlockEntitiesPos())) {
			if (SectionPos.blockToSectionCoord(pos.getY()) == sectionY && !state.isChanged(pos)) {
				BlockEntity old = target.getBlockEntity(pos);
				if (old != null && isUsed(old) && old.getType().isValid(target.getBlockState(pos))) {
					// Copied before and opened since: what's in it now is the players' (it would fill up again, or lose their things).
					old.setBlockState(target.getBlockState(pos));
					used.add(pos);
					continue;
				}
				target.removeBlockEntity(pos);
			}
		}
		shadow.blockEntities(sectionY).forEach((pos, tag) -> {
			// Only where the copied block has one (a stray tag would log an "Invalid block entity" error).
			if (used.contains(pos) || state.isChanged(pos) || !target.getBlockState(pos).hasBlockEntity()) {
				return;
			}
			BlockEntity copy = BlockEntity.loadStatic(pos, target.getBlockState(pos), tag, target.getLevel().registryAccess());
			if (copy != null) {
				target.addAndRegisterBlockEntity(copy);
			}
		});
	}

	/**
	 * Only Deep World's own structures. The overworld has its own records for vanilla ones
	 * (villages, strongholds...), which a shadow copy must never overwrite.
	 */
	static void copyStructures(LevelChunk target, SourceChunk shadow) {
		var registry = target.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
		java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> ours = structure -> {
			var key = registry.getKey(structure);
			return key != null && key.getNamespace().equals(DeepWorld.MOD_ID);
		};
		shadow.starts().forEach((structure, start) -> {
			if (ours.test(structure)) {
				target.setStartForStructure(structure, start);
			}
		});
		shadow.references().forEach((structure, references) -> {
			if (!ours.test(structure)) {
				return;
			}
			for (long reference : references) {
				target.addReferenceForStructure(structure, reference);
			}
		});
	}


	/**
	 * Sections are swapped in whole, without block updates. A fluid on either side of the new
	 * section's faces may now border open space it was never told about (most often: lava
	 * next to placeholder deepslate that just became cave), so give each one a fluid tick.
	 */
	private static void wakeFluidsAtFaces(ServerLevel level, ChunkPos chunkPos, int sectionY) {
		wakeChunk = null;
		int cx = chunkPos.x();
		int cz = chunkPos.z();
		// Most sections have no fluid, nor do those round them: then there's nothing to look for.
		boolean own = hasFluid(level, cx, sectionY, cz);
		boolean west = hasFluid(level, cx - 1, sectionY, cz);
		boolean east = hasFluid(level, cx + 1, sectionY, cz);
		boolean north = hasFluid(level, cx, sectionY, cz - 1);
		boolean south = hasFluid(level, cx, sectionY, cz + 1);
		boolean below = hasFluid(level, cx, sectionY - 1, cz);
		boolean above = hasFluid(level, cx, sectionY + 1, cz);
		if (!(own || west || east || north || south || below || above)) {
			return;
		}
		int minX = chunkPos.getMinBlockX();
		int minY = SectionPos.sectionToBlockCoord(sectionY);
		int minZ = chunkPos.getMinBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int a = 0; a < 16; a++) {
			for (int b = 0; b < 16; b++) {
				// Inside layer and outside layer of each face.
				if (own) {
					wake(level, pos.set(minX, minY + a, minZ + b));
					wake(level, pos.set(minX + 15, minY + a, minZ + b));
					wake(level, pos.set(minX + a, minY + b, minZ));
					wake(level, pos.set(minX + a, minY + b, minZ + 15));
					wake(level, pos.set(minX + a, minY, minZ + b));
					wake(level, pos.set(minX + a, minY + 15, minZ + b));
				}
				if (west) {
					wake(level, pos.set(minX - 1, minY + a, minZ + b));
				}
				if (east) {
					wake(level, pos.set(minX + 16, minY + a, minZ + b));
				}
				if (north) {
					wake(level, pos.set(minX + a, minY + b, minZ - 1));
				}
				if (south) {
					wake(level, pos.set(minX + a, minY + b, minZ + 16));
				}
				if (below) {
					wake(level, pos.set(minX + a, minY - 1, minZ + b));
				}
				if (above) {
					wake(level, pos.set(minX + a, minY + 16, minZ + b));
				}
			}
		}
	}

	/**
	 * Worldgen leaves some fluid edges open without a pending update (aquifer pocket edges,
	 * mostly), and nothing ever ticks in the shadow dimension. Any fluid in the copied section
	 * with open space below or beside it gets a fluid tick, so it flows or settles here.
	 */
	private static void wakeOpenFluids(ServerLevel level, ChunkPos chunkPos, int sectionY, LevelChunkSection section) {
		if (section.hasOnlyAir() || !section.getStates().maybeHas(state -> !state.getFluidState().isEmpty())) {
			return;
		}
		int baseX = chunkPos.getMinBlockX();
		int baseY = SectionPos.sectionToBlockCoord(sectionY);
		int baseZ = chunkPos.getMinBlockZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = 1; x < 15; x++) {
			for (int y = 1; y < 15; y++) {
				for (int z = 1; z < 15; z++) {
					var fluid = section.getFluidState(x, y, z);
					if (fluid.isEmpty()) {
						continue;
					}
					// Faces are handled by wakeFluidsAtFaces; inside, the section has the neighbours.
					if (isOpen(section.getBlockState(x, y - 1, z)) || isOpen(section.getBlockState(x - 1, y, z))
						|| isOpen(section.getBlockState(x + 1, y, z)) || isOpen(section.getBlockState(x, y, z - 1))
						|| isOpen(section.getBlockState(x, y, z + 1))) {
						level.scheduleTick(pos.set(baseX + x, baseY + y, baseZ + z).immutable(), fluid.getType(), fluid.getType().getTickDelay(level));
					}
				}
			}
		}
	}

	private static boolean hasFluid(ServerLevel level, int cx, int sectionY, int cz) {
		LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
		if (chunk == null || sectionY < level.getMinSectionY() || sectionY > level.getMaxSectionY()) {
			return false;
		}
		return chunk.getSection(chunk.getSectionIndexFromSectionY(sectionY)).getStates().maybeHas(state -> !state.getFluidState().isEmpty());
	}

	private static boolean isOpen(BlockState state) {
		return state.isAir();
	}

	private static LevelChunk wakeChunk;
	private static int wakeChunkX = Integer.MIN_VALUE;
	private static int wakeChunkZ = Integer.MIN_VALUE;

	private static void wake(ServerLevel level, BlockPos pos) {
		// Never load or generate a chunk just for this. The last chunk is cached: a section's
		// faces only touch five chunks, so looking each up per block was wasted time.
		int cx = SectionPos.blockToSectionCoord(pos.getX());
		int cz = SectionPos.blockToSectionCoord(pos.getZ());
		if (cx != wakeChunkX || cz != wakeChunkZ || wakeChunk == null || wakeChunk.getLevel() != level) {
			wakeChunk = level.getChunkSource().getChunkNow(cx, cz);
			wakeChunkX = cx;
			wakeChunkZ = cz;
		}
		LevelChunk chunk = wakeChunk;
		if (chunk == null || pos.getY() < level.getMinY() || pos.getY() > level.getMaxY()) {
			return;
		}
		var fluid = chunk.getFluidState(pos);
		if (!fluid.isEmpty()) {
			level.scheduleTick(pos.immutable(), fluid.getType(), fluid.getType().getTickDelay(level));
		}
	}

	static void copyEntities(ServerLevel level, SourceChunk shadow, ChunkPos chunkPos, int sectionY) {
		List<Entity> entities = shadow.entities(sectionY);
		DeepWorldState state = DeepWorldState.get(level);
		for (Entity entity : entities) {
			// Each entity is copied once, however often its section is copied again.
			if (!state.markEntityCopied(entity.getUUID())) {
				continue;
			}
			try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(entity.problemPath(), DeepWorld.LOGGER)) {
				TagValueOutput output = TagValueOutput.createWithContext(reporter, level.registryAccess());
				if (!entity.save(output)) {
					continue;
				}
				CompoundTag tag = output.buildResult();
				Entity copy = EntityType.loadEntityRecursive(tag, level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), EntityProcessor.NOP);
				if (copy != null && !level.addWithUUID(copy)) {
					copy.discard();
				}
			}
		}
	}
}
