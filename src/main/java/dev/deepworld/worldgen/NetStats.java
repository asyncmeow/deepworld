package dev.deepworld.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Counts what the server sends to clients, for profiling (`/deepworld stats net`). Packet bytes
 * are measured before compression, per packet type, by a mixin on the packet encoder; wire bytes
 * after compression by a mixin on the compression encoder. Both run on Netty threads.
 * With `watch` on, a line per interval goes to the log: bytes sent, tick times, loaded chunks, heap.
 */
public final class NetStats {
	private static final Logger LOGGER = LoggerFactory.getLogger("deepworld-netstats");
	private static final Map<Identifier, LongAdder[]> BY_TYPE = new ConcurrentHashMap<>();
	private static final Identifier CHUNK = Identifier.withDefaultNamespace("level_chunk_with_light");
	private static final LongAdder RAW = new LongAdder();
	private static final LongAdder WIRE = new LongAdder();
	private static final LongAdder PACKETS = new LongAdder();
	private static volatile long resetAt = System.nanoTime();

	private static int watchTicks;
	private static long intervalStart;
	private static long lastRaw;
	private static long lastWire;
	private static long lastPackets;
	private static long lastChunkBytes;

	private NetStats() {
	}

	/** Called from the packet encoder with the packet's encoded size (no length prefix, uncompressed). */
	public static void recordPacket(Identifier type, int bytes) {
		LongAdder[] have = BY_TYPE.get(type);
		LongAdder[] counts = have != null ? have : BY_TYPE.computeIfAbsent(type, k -> new LongAdder[] {new LongAdder(), new LongAdder()});
		counts[0].increment();
		counts[1].add(bytes);
		RAW.add(bytes);
		PACKETS.increment();
	}

	/** Called from the compression encoder with what actually goes on the wire for one packet. */
	public static void recordWire(int bytes) {
		WIRE.add(bytes);
	}

	public static void reset() {
		BY_TYPE.clear();
		RAW.reset();
		WIRE.reset();
		PACKETS.reset();
		resetAt = System.nanoTime();
		lastRaw = lastWire = lastPackets = lastChunkBytes = 0;
	}

	private static long chunkBytes() {
		LongAdder[] c = BY_TYPE.get(CHUNK);
		return c == null ? 0 : c[1].sum();
	}

	/** A summary since the last reset: totals and the top packet types by bytes. */
	public static List<String> report(int top) {
		double seconds = Math.max(0.001, (System.nanoTime() - resetAt) / 1e9);
		List<String> lines = new ArrayList<>();
		lines.add(String.format("Sent in %.0f s: %d packets, %s uncompressed (%s/s), %s on the wire (%s/s)",
			seconds, PACKETS.sum(), size(RAW.sum()), size((long) (RAW.sum() / seconds)),
			size(WIRE.sum()), size((long) (WIRE.sum() / seconds))));
		List<Map.Entry<Identifier, LongAdder[]>> entries = new ArrayList<>(BY_TYPE.entrySet());
		entries.sort((a, b) -> Long.compare(b.getValue()[1].sum(), a.getValue()[1].sum()));
		long total = Math.max(1, RAW.sum());
		for (int i = 0; i < Math.min(top, entries.size()); i++) {
			var e = entries.get(i);
			long bytes = e.getValue()[1].sum();
			long count = e.getValue()[0].sum();
			lines.add(String.format("  %5.1f%%  %10s  %8d x  avg %8s  %s", 100.0 * bytes / total, size(bytes), count,
				size(bytes / Math.max(1, count)), e.getKey()));
		}
		return lines;
	}

	/** Logs one line every {@code seconds} (0 turns it off). */
	public static void watch(int seconds) {
		watchTicks = seconds * 20;
		intervalStart = System.nanoTime();
		lastRaw = RAW.sum();
		lastWire = WIRE.sum();
		lastPackets = PACKETS.sum();
		lastChunkBytes = chunkBytes();
	}

	public static void tick(MinecraftServer server) {
		if (watchTicks <= 0 || server.getTickCount() % watchTicks != 0) {
			return;
		}
		double seconds = Math.max(0.001, (System.nanoTime() - intervalStart) / 1e9);
		long raw = RAW.sum(), wire = WIRE.sum(), packets = PACKETS.sum(), chunk = chunkBytes();
		long[] ticks = server.getTickTimesNanos();
		long max = 0, sum = 0;
		int n = Math.min(watchTicks, ticks.length);
		int now = server.getTickCount();
		for (int i = 1; i <= n; i++) {
			long t = ticks[Math.floorMod(now - i, ticks.length)];
			max = Math.max(max, t);
			sum += t;
		}
		ServerLevel overworld = server.overworld();
		Runtime rt = Runtime.getRuntime();
		String where = "";
		var players = server.getPlayerList().getPlayers();
		if (!players.isEmpty()) {
			var p = players.getFirst();
			where = String.format(" player=%s@%d,%d,%d", p.getScoreboardName(), p.getBlockX(), p.getBlockY(), p.getBlockZ());
		}
		LOGGER.info(String.format(
			"[netstats] %.1fs raw=%s/s wire=%s/s chunks=%s/s packets=%d/s mspt_avg=%.1f mspt_max=%.1f loaded=%d heap=%dMB%s",
			seconds, size((long) ((raw - lastRaw) / seconds)), size((long) ((wire - lastWire) / seconds)),
			size((long) ((chunk - lastChunkBytes) / seconds)), (long) ((packets - lastPackets) / seconds),
			sum / 1e6 / Math.max(1, n), max / 1e6, overworld.getChunkSource().getLoadedChunksCount(),
			(rt.totalMemory() - rt.freeMemory()) >> 20, where));
		intervalStart = System.nanoTime();
		lastRaw = raw;
		lastWire = wire;
		lastPackets = packets;
		lastChunkBytes = chunk;
	}

	private static String size(long bytes) {
		if (bytes >= 1 << 20) {
			return String.format("%.1fMB", bytes / 1048576.0);
		}
		if (bytes >= 1 << 10) {
			return String.format("%.1fKB", bytes / 1024.0);
		}
		return bytes + "B";
	}
}
