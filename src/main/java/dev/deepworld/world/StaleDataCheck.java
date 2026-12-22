package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Before any world loads: if Deep World's saved data is from a different world seed, deletes
 * it, and the shadow and pristine dimensions too (their terrain is the old world's). That
 * happens when a world folder is deleted while the old server is still saving as it shuts
 * down (it writes some of its files back into the new, empty folder), or when only part of a
 * world is deleted. Other files the old server wrote back can't be told apart from the new
 * world's, so the log says so.
 */
public final class StaleDataCheck {
	private static final String STATE = "dimensions/minecraft/overworld/data/deepworld/state.dat";
	private static final String[] DIMENSIONS = {"dimensions/deepworld/shadow", "dimensions/deepworld/pristine"};

	private StaleDataCheck() {
	}

	public static void run(MinecraftServer server) {
		Path root = server.getWorldPath(LevelResource.ROOT);
		Path state = root.resolve(STATE);
		if (!Files.exists(state)) {
			return;
		}
		long seed = server.getWorldGenSettings().options().seed();
		Long saved = savedSeed(state);
		if (saved == null || saved == seed) {
			// Data from before seeds were saved can't be checked: kept (DeepWorldState.checkSeed adds the seed).
			return;
		}
		try {
			Files.delete(state);
			for (String dimension : DIMENSIONS) {
				deleteTree(root.resolve(dimension));
			}
		} catch (IOException e) {
			DeepWorld.LOGGER.error("Deep World: couldn't delete the old world's Deep World data", e);
			return;
		}
		DeepWorld.LOGGER.warn("Deep World: found Deep World data from a different world (seed {}, this world's is {}) and deleted it"
			+ " (state.dat and the shadow and pristine dimensions). This usually means the world folder was deleted while the old"
			+ " server was still saving as it shut down, so it wrote some files back. Other files it wrote back (like overworld"
			+ " chunks or player data) may still be from the old world: if this is meant to be a fresh world, stop the server, wait"
			+ " for it to exit, and delete the world folder again.", saved, seed);
	}

	private static Long savedSeed(Path file) {
		try {
			CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			CompoundTag anchors = root.getCompoundOrEmpty("data").getCompoundOrEmpty("anchors");
			ListTag seeds = anchors.getListOrEmpty("world_seed");
			return seeds.isEmpty() ? null : seeds.get(0).asLong().orElse(null);
		} catch (IOException | RuntimeException e) {
			DeepWorld.LOGGER.warn("Deep World: couldn't read {} to check its seed", file, e);
			return null;
		}
	}

	private static void deleteTree(Path dir) throws IOException {
		if (!Files.exists(dir)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(path);
			}
		}
	}
}
