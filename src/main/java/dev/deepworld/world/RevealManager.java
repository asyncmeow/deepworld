package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import dev.deepworld.worldgen.FillManager;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;


/** Drives the sunlight reveal and post-reveal bedrock-band conversion. */
public final class RevealManager {
	/** ~70% of a chunk's 256 columns must have bedrock open to the sky. */
	public static final int REQUIRED_SUNLIT_BEDROCK = 179;
	/** Test aid: while set, the trigger is never evaluated. Not saved, so a restart clears it. */
	private static boolean paused;

	private RevealManager() {
	}

	public static void tick(ServerLevel level) {
		if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
			return;
		}
		DeepWorldState state = DeepWorldState.get(level);

		if (state.isRevealed()) {
			RevealEffect.tick(level, state);
			convertLoadedChunks(level, state);
			return;
		}

		if (level.getGameTime() % 10L == 0L) {
			spawnForeshadowParticles(level);
		}
		if (!paused && level.getGameTime() % 20L == 0L) {
			checkTrigger(level, state);
		}
	}

	public static boolean isPaused() {
		return paused;
	}

	public static void setPaused(boolean value) {
		paused = value;
	}

	/** Runs the trigger check immediately instead of waiting for the next once-a-second pass. */
	public static void checkNow(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		if (!state.isRevealed()) {
			checkTrigger(level, state);
		}
	}

	/**
	 * Trigger: enough bedrock columns in a chunk near a player are open to the sky (sky light
	 * 15 above them). Sky light doesn't depend on the time of day, so this works at night too.
	 */
	private static void checkTrigger(ServerLevel level, DeepWorldState state) {
		// Each chunk once, however many players are digging there.
		LongOpenHashSet checked = new LongOpenHashSet();
		for (ServerPlayer player : level.players()) {
			ChunkPos center = player.chunkPosition();
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					ChunkPos chunkPos = new ChunkPos(center.x() + dx, center.z() + dz);

					if (!checked.add(chunkPos.pack())) {
						continue;
					}
					// Exposing bedrock takes at least one removed block per column, so a chunk with
					// fewer tracked changes than that can't qualify. Skips the 256-column scan.
					if (state.changedCountInChunk(chunkPos) < REQUIRED_SUNLIT_BEDROCK) {
						continue;
					}
					if (sunlitBedrockColumns(level, chunkPos) < REQUIRED_SUNLIT_BEDROCK) {
						continue;
					}
					trigger(level, chunkPos);
					return;
				}
			}
		}
	}

	public static int sunlitBedrockColumns(ServerLevel level, ChunkPos chunkPos) {
		int count = 0;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int worldX = chunkPos.getMinBlockX() + x;
				int worldZ = chunkPos.getMinBlockZ() + z;
				// The column's topmost solid block in the band must be bedrock, open to the sky.
				// Natural deepslate between the bedrock bumps hides it.
				for (int y = -60; y >= -64; y--) {
					pos.set(worldX, y, worldZ);
					BlockState state = level.getBlockState(pos);
					if (state.isAir() || !state.getFluidState().isEmpty()) {
						continue;
					}
					if (state.is(Blocks.BEDROCK)) {
						pos.setY(y + 1);
						if (level.getBrightness(LightLayer.SKY, pos) >= 15) {
							count++;
						}
					}
					break;
				}
			}
		}
		return count;
	}

	private static void spawnForeshadowParticles(ServerLevel level) {
		for (ServerPlayer player : level.players()) {
			ChunkPos chunkPos = player.chunkPosition();
			for (int i = 0; i < 16; i++) {
				int x = chunkPos.getMinBlockX() + level.getRandom().nextInt(16);
				int z = chunkPos.getMinBlockZ() + level.getRandom().nextInt(16);
				BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, -59, z);
				if (level.getBrightness(LightLayer.SKY, pos) >= 12
					&& level.getBlockState(pos.below()).is(Blocks.BEDROCK)) {
					level.sendParticles(net.minecraft.core.particles.ParticleTypes.ASH,
						x + 0.5, -59.1, z + 0.5, 1, 0.25, 0.1, 0.25, 0.0);
				}
			}
		}
	}

	private static void trigger(ServerLevel level, ChunkPos chunkPos) {
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isRevealed()) {
			return;
		}
		state.setRevealed(true);
		DeepWorld.LOGGER.info("Deep World reveal triggered at chunk {}", chunkPos);

		BlockPos center = new BlockPos(chunkPos.getMiddleBlockX(), -59, chunkPos.getMiddleBlockZ());
		// Just a quiet low note to start; the real show is RevealEffect, spreading slowly from here.
		level.playSound(null, center, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.8F, 0.5F);
		RevealEffect.start(level, chunkPos);
		FillManager.releasePendingEntities(level);
		resendLoadedChunks(level);
	}

	/** Converts up to this many loaded chunks a tick (each is a few hundred section writes). */
	private static final int CONVERSIONS_PER_TICK = 16;

	/** Loaded overworld chunks whose band is still bedrock, for when the world is revealed. */
	private static final LongLinkedOpenHashSet UNCONVERTED = new LongLinkedOpenHashSet();

	public static void onChunkLoad(ServerLevel level, ChunkPos pos) {
		if (level.dimension() == net.minecraft.world.level.Level.OVERWORLD && !DeepWorldState.get(level).isConverted(pos)) {
			UNCONVERTED.add(pos.pack());
		}
	}

	public static void onChunkUnload(ServerLevel level, ChunkPos pos) {
		if (level.dimension() == net.minecraft.world.level.Level.OVERWORLD) {
			UNCONVERTED.remove(pos.pack());
		}
	}

	public static void reset() {
		UNCONVERTED.clear();
	}

	private static void convertLoadedChunks(ServerLevel level, DeepWorldState state) {
		int done = 0;
		for (LongIterator keys = UNCONVERTED.iterator(); keys.hasNext() && done < CONVERSIONS_PER_TICK; ) {
			ChunkPos pos = ChunkPos.unpack(keys.nextLong());
			if (RevealEffect.isAnimating(pos)) {
				// Its own show turns it; if that's cut short, it's done here afterwards.
				continue;
			}
			if (!state.isConverted(pos)) {
				if (level.getChunkSource().getChunkNow(pos.x(), pos.z()) == null) {
					continue;
				}
				convertChunk(level, pos);
				state.markConverted(pos);
				done++;
			}
			keys.remove();
		}
	}

	/**
	 * Turns a loaded chunk's bedrock band into deepslate. Written straight into the chunk's
	 * section: bedrock and deepslate are both full, opaque blocks, so nothing about shapes or
	 * light changes, and going through Level#setBlock only cost neighbour shape updates (which
	 * at a chunk's edge could load the next chunk synchronously; that was most of the lag when
	 * exploring new ground after the reveal). Clients get the changes as block updates.
	 */
	private static void convertChunk(ServerLevel level, ChunkPos chunkPos) {
		LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
		if (chunk == null) {
			return;
		}
		int index = chunk.getSectionIndex(-64);
		if (index < 0 || index >= chunk.getSections().length) {
			return;
		}
		net.minecraft.world.level.chunk.LevelChunkSection section = chunk.getSection(index);
		if (section.hasOnlyAir()) {
			return;
		}
		int baseY = net.minecraft.core.SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(index));
		net.minecraft.world.level.block.state.BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		boolean changed = false;
		for (int y = -64; y <= -60; y++) {
			int localY = y - baseY;
			for (int x = 0; x < 16; x++) {
				for (int z = 0; z < 16; z++) {
					if (section.getBlockState(x, localY, z).is(Blocks.BEDROCK)) {
						section.setBlockState(x, localY, z, deepslate, false);
						level.getChunkSource().blockChanged(pos.set(chunkPos.getMinBlockX() + x, y, chunkPos.getMinBlockZ() + z));
						changed = true;
					}
				}
			}
		}
		if (changed) {
			chunk.markUnsaved();
		}
	}

	/**
	 * Resends the chunks around each player after the band conversion. Through Polymer, which
	 * builds the packets for that player (so custom blocks show as what that player can see).
	 */
	private static void resendLoadedChunks(ServerLevel level) {
		for (ServerPlayer player : PlayerLookup.level(level)) {
			eu.pb4.polymer.core.api.utils.PolymerUtils.reloadLevel(player);
		}
	}

	/**
	 * Test aid: back to the pre-reveal state. Restores the bedrock band in loaded chunks that
	 * had been converted, hides the deep content from clients again, and returns how many
	 * chunks it restored. Chunks that aren't loaded keep their deepslate band.
	 */
	public static int unreveal(ServerLevel level) {
		DeepWorldState state = DeepWorldState.get(level);
		long[] converted = state.convertedChunkKeys();
		state.setRevealed(false);
		state.clearConverted();
		RevealEffect.stop();
		int restored = 0;
		for (long key : converted) {
			ChunkPos pos = ChunkPos.unpack(key);
			if (level.getChunkSource().getChunkNow(pos.x(), pos.z()) != null) {
				UNCONVERTED.add(key);
			}
			if (FillManager.restoreBand(level, ChunkPos.unpack(key))) {
				restored++;
			}
		}
		// Everything else near players still has the unmasked data on the client.
		resendLoadedChunks(level);
		return restored;
	}

	public static void forceReveal(ServerLevel level, BlockPos pos) {
		ChunkPos chunkPos = ChunkPos.containing(pos);
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isRevealed()) {
			convertChunk(level, chunkPos);
			state.markConverted(chunkPos);
			resendLoadedChunks(level);
			return;
		}
		trigger(level, chunkPos);
	}
}
