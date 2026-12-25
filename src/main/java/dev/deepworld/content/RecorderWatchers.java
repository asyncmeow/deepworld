package dev.deepworld.content;

import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.impl.HolderAttachmentHolder;
import eu.pb4.polymer.virtualentity.impl.HolderHolder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;

/**
 * The stand-in players of ServerReplay's area recorders. Polymer shows its displays (columns, cushions) to the players near them,
 * and a stand-in isn't one it knows of, so an area recording had none. Here they're made to watch like anybody else, so a
 * recording also gets what happens to a display later.
 */
public final class RecorderWatchers {
	/** By stand-in: whether it was given a chunk (by packed position). */
	private static final Map<ServerPlayer, LongPredicate> WATCHERS = new IdentityHashMap<>();

	private RecorderWatchers() {
	}

	public static void add(ServerPlayer standIn, LongPredicate given) {
		WATCHERS.put(standIn, given);
	}

	public static boolean contains(ServerPlayer player) {
		return WATCHERS.containsKey(player);
	}

	/** The recording is over: stops every display from sending to it. */
	public static void remove(ServerPlayer standIn) {
		if (WATCHERS.remove(standIn) != null) {
			for (ElementHolder holder : List.copyOf(((HolderHolder) standIn.connection).polymer$getHolders())) {
				holder.stopWatching(standIn.connection);
			}
		}
	}

	/** {@code players} (who a new display in this chunk is shown to), with the stand-ins that have the chunk. */
	public static List<ServerPlayer> with(List<ServerPlayer> players, LevelChunk chunk) {
		if (WATCHERS.isEmpty()) {
			return players;
		}
		ChunkPos pos = chunk.getPos();
		List<ServerPlayer> all = new ArrayList<>(players);
		WATCHERS.forEach((standIn, given) -> {
			if (standIn.level() == chunk.getLevel() && given.test(pos.pack())) {
				all.add(standIn);
			}
		});
		return all;
	}

	/** The recorder was just given a chunk, new or again for a snapshot: its displays go with it. */
	public static void onChunkGiven(ServerPlayer standIn, LevelChunk chunk) {
		for (var attachment : ((HolderAttachmentHolder) chunk).polymerVE$getHolders()) {
			ElementHolder holder = attachment.holder();
			if (!holder.startWatching(standIn.connection)) {
				// Watching already: a snapshot has to hold them again.
				holder.getElements().forEach(element -> element.startWatching(standIn, standIn.connection::send));
			}
		}
	}
}
