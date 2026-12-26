package dev.deepworld.world;

import com.sun.net.httpserver.HttpServer;
import dev.deepworld.DeepWorld;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

/**
 * Deep World's server resource pack (handoff section 9).
 *
 * <p>The pack is built at startup from {@code deepworld_pack/} inside the mod jar. Clients
 * download it over HTTP: from {@code resource_pack_url} in {@code config/deepworld.properties}
 * if set (a real server, with the zip hosted somewhere), otherwise from a small web server in
 * the mod itself (for testing), on {@code resource_pack_port} (default: the game port + 2) at
 * {@code resource_pack_host} (default: the server's IP setting, or 127.0.0.1).
 *
 * <p>It's pushed after the reveal, the first time a player goes below the band: a staged
 * "blackout" (blindness, darkness, a title), frozen and invulnerable until the client says it
 * loaded, declined or failed, or {@link #TIMEOUT_TICKS} pass. It's optional. Players who
 * loaded it once get it again straight away when they join (clients don't keep server packs
 * between sessions).
 *
 * <p>Visuals that need the pack are entities tagged {@link #PACK_ONLY_TAG}, sent only to
 * players with the pack; their vanilla fallbacks are tagged {@link #NO_PACK_TAG}, sent only to
 * the others ({@code EntityMixin}). When a player's pack state changes, entities tagged
 * {@link #VISUAL_TAG} are removed so they're re-created and sent to the right players.
 */
public final class DeepPack {
	public static final String PACK_ONLY_TAG = "deepworld_pack_only";
	public static final String NO_PACK_TAG = "deepworld_no_pack";
	public static final String VISUAL_TAG = "deepworld_visual";
	private static final String ACCEPTED_PREFIX = "pack:";
	private static final int TIMEOUT_TICKS = 600;
	private static final int AUDIO_TIMEOUT_TICKS = 1200;

	private static byte[] zip = new byte[0];
	private static String hash = "";
	private static String url = "";
	private static UUID packId = new UUID(0, 0);
	private static HttpServer http;
	/** Where our own web server is, for players. */
	private static String base = "";

	/** Players whose client has the pack loaded right now. */
	private static final Set<UUID> LOADED = new HashSet<>();
	/** Players the pack was pushed to this session. */
	private static final Set<UUID> PUSHED = new HashSet<>();
	private static final Map<UUID, Staging> STAGING = new HashMap<>();
	private static final Map<UUID, String> LAST_STATUS = new HashMap<>();

	private record Staging(Vec3 at, long until, boolean wasInvulnerable) {
	}

	private DeepPack() {
	}

	public static boolean hasPack(ServerPlayer player) {
		return LOADED.contains(player.getUUID());
	}

	public static String url() {
		return url;
	}

	public static String hash() {
		return hash;
	}

	public static int size() {
		return zip.length;
	}

	public static String status(ServerPlayer player) {
		return LAST_STATUS.getOrDefault(player.getUUID(), PUSHED.contains(player.getUUID()) ? "pushed" : "not pushed");
	}

	// Startup ------------------------------------------------------------------------------------

	/** The JDK server's own limits (seconds for a request to arrive and for an answer to be taken, connections at once). */
	private static final String[][] HTTP_LIMITS = {{"sun.net.httpserver.maxReqTime", "10"}, {"sun.net.httpserver.maxRspTime", "600"},
		{"jdk.httpserver.maxConnections", "300"}};
	private static ExecutorService httpThreads;

	public static void start(MinecraftServer server) {
		try {
			zip = buildZip();
			hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(zip));
			// Polymer's own id for its pack: Polymer watches the same response packets for it, so it
			// knows who has the pack (and sends them the textured blocks) without being told.
			packId = eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.getMainUuid();
		} catch (Exception e) {
			DeepWorld.LOGGER.error("Deep World: couldn't build the resource pack", e);
			return;
		}
		Properties config = DeepConfig.load();
		String configured = config.getProperty("resource_pack_url", "").strip();
		if (!configured.isEmpty()) {
			url = configured;
			DeepWorld.LOGGER.info("Deep World: resource pack at {} (sha1 {}, the hosted file must match)", url, hash);
			return;
		}
		int port = (int) DeepConfig.number(config, "resource_pack_port", 0, 0, 65535);
		if (port <= 0) {
			port = server.getPort() + 2;
		}
		String host = config.getProperty("resource_pack_host", "").strip();
		if (host.isEmpty()) {
			host = server.getLocalIp() == null || server.getLocalIp().isEmpty() ? "127.0.0.1" : server.getLocalIp();
		}
		String path = "/deepworld-" + hash.substring(0, 12) + ".zip";
		try {
			// Anyone can reach this port: a connection that says nothing mustn't hold up the players' downloads.
			for (String[] limit : HTTP_LIMITS) {
				if (System.getProperty(limit[0]) == null) {
					System.setProperty(limit[0], limit[1]);
				}
			}
			http = HttpServer.create(new InetSocketAddress(port), 0);
			byte[] body = zip;
			http.createContext(path, exchange -> {
				exchange.getResponseHeaders().add("Content-Type", "application/zip");
				exchange.sendResponseHeaders(200, body.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(body);
				}
			});
			httpThreads = Executors.newVirtualThreadPerTaskExecutor();
			http.setExecutor(httpThreads);
			http.start();
			base = "http://" + host + ":" + port;
			url = base + path;
			DeepWorld.LOGGER.info("Deep World: serving the resource pack at {} ({} bytes, sha1 {})", url, zip.length, hash);
		} catch (IOException e) {
			DeepWorld.LOGGER.error("Deep World: couldn't serve the resource pack on port {}; set resource_pack_url or resource_pack_port", port, e);
		}
	}

	/** Offers a file on the same web server, for the audio pack (the path has to be new). Its address, or "" if there's no server of ours. */
	public static String serve(String path, Path file) {
		if (http == null) {
			return "";
		}
		http.createContext(path, exchange -> {
			exchange.getResponseHeaders().add("Content-Type", "application/zip");
			exchange.sendResponseHeaders(200, Files.size(file));
			try (OutputStream out = exchange.getResponseBody()) {
				Files.copy(file, out);
			}
		});
		return base + path;
	}

	public static void stopServing(String path) {
		if (http != null) {
			http.removeContext(path);
		}
	}

	/** Sent, with no final answer from the client yet. */
	public static boolean isOnItsWay(ServerPlayer player) {
		return java.util.Set.of("pushed", "accepted", "downloaded").contains(LAST_STATUS.getOrDefault(player.getUUID(), ""));
	}

	public static void stop() {
		if (http != null) {
			http.stop(0);
			http = null;
			httpThreads.shutdownNow();
			httpThreads = null;
		}
		LOADED.clear();
		PUSHED.clear();
		STAGING.clear();
		LAST_STATUS.clear();
	}

	/** Adds Deep World's own pack files to Polymer's pack (which holds the textured blocks' and items' models). */
	public static void bootstrap() {
		eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.RESOURCE_PACK_CREATION_EVENT.register(builder -> {
			try {
				builder.copyResourcePackFromPath(packRoot());
				builder.addStringData("assets/minecraft/blockstates/jigsaw.json", dev.deepworld.content.JigsawCarrier.blockstates());
			} catch (IOException e) {
				DeepWorld.LOGGER.error("Deep World: couldn't add deepworld_pack to the resource pack", e);
			}
		});
	}

	private static Path packRoot() throws IOException {
		return FabricLoader.getInstance().getModContainer(DeepWorld.MOD_ID).orElseThrow()
			.findPath("deepworld_pack").orElseThrow(() -> new IOException("deepworld_pack missing from the mod"));
	}

	/** Polymer builds the pack (its block and item models, plus deepworld_pack); Deep World serves it. */
	private static byte[] buildZip() throws Exception {
		Path out = eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.getMainPath();
		Files.createDirectories(out.getParent());
		eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils.getInstance().build(out);
		return Files.readAllBytes(out);
	}


	// Pushing -----------------------------------------------------------------------------------

	public static void onJoin(ServerPlayer player) {
		ServerLevel level = (ServerLevel) player.level();
		if (!url.isEmpty() && acceptedBefore(level, player)) {
			push(player, false);
		}
	}

	public static void onLeave(ServerPlayer player) {
		LOADED.remove(player.getUUID());
		PUSHED.remove(player.getUUID());
		STAGING.remove(player.getUUID());
		LAST_STATUS.remove(player.getUUID());
	}

	/** Sends the pack now (for /deepworld pack push, and returning players). */
	public static void push(ServerPlayer player, boolean staged) {
		if (url.isEmpty()) {
			return;
		}
		PUSHED.add(player.getUUID());
		LAST_STATUS.put(player.getUUID(), "pushed");
		if (staged) {
			stage(player);
		}
		player.connection.send(pushPacket());
	}

	private static ClientboundResourcePackPushPacket pushPacket() {
		return new ClientboundResourcePackPushPacket(packId, url, hash, false, Optional.of(
			Component.literal("The deep goes further than it should. This pack lets you see it properly.").withStyle(ChatFormatting.GRAY)));
	}

	/**
	 * Counts an area recorder's stand-in player as having the pack, which {@link #record} puts in its recording. (Polymer keeps it on the
	 * connection; its own setPlayerStatus looks for it on the packet listener and always throws, as of 0.19.1.)
	 */
	public static void giveTo(ServerPlayer standIn, net.minecraft.network.Connection connection) {
		if (!url.isEmpty()) {
			LOADED.add(standIn.getUUID());
			((eu.pb4.polymer.common.impl.CommonConnectionExt) connection).polymerCommon$setResourcePack(packId, true);
		}
	}

	public static void record(ServerPlayer standIn) {
		if (!url.isEmpty()) {
			standIn.connection.send(pushPacket());
		}
	}

	public static void tick(MinecraftServer server) {
		ServerLevel overworld = server.overworld();
		if (url.isEmpty()) {
			return;
		}
		boolean revealed = DeepWorldState.get(overworld).isRevealed();
		long now = overworld.getGameTime();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			UUID id = player.getUUID();
			Staging staging = STAGING.get(id);
			if (staging != null) {
				if (now >= staging.until()) {
					if (!LOADED.contains(id)) {
						LAST_STATUS.put(id, "timed out");
					}
					endStaging(player);
				} else {
					hold(player, staging);
				}
				continue;
			}
			if (!PUSHED.contains(id) && revealed && player.level().dimension() == Level.OVERWORLD
				&& player.getBlockY() < -64 && !player.isSpectator()) {
				push(player, true);
			}
		}
	}

	private static void stage(ServerPlayer player) {
		long now = player.level().getServer().overworld().getGameTime();
		STAGING.put(player.getUUID(), new Staging(player.position(), now + TIMEOUT_TICKS, player.getAbilities().invulnerable));
		player.getAbilities().invulnerable = true;
		player.onUpdateAbilities();
		darken(player, TIMEOUT_TICKS);
	}

	private static void darken(ServerPlayer player, int ticks) {
		player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, ticks + 40, 0, false, false));
		player.addEffect(new MobEffectInstance(MobEffects.DARKNESS, ticks + 40, 0, false, false));
		player.connection.send(new ClientboundSetTitlesAnimationPacket(10, ticks, 20));
		player.connection.send(new ClientboundSetTitleTextPacket(Component.literal("...").withStyle(ChatFormatting.DARK_GRAY)));
		player.connection.send(new ClientboundSetSubtitleTextPacket(
			Component.literal("something below is loading").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC)));
	}

	/** Keeps a staged player where they were and stops a fall. */
	private static void hold(ServerPlayer player, Staging staging) {
		player.setDeltaMovement(Vec3.ZERO);
		player.resetFallDistance();
		if (player.position().distanceToSqr(staging.at()) > 0.25) {
			player.teleportTo(staging.at().x, staging.at().y, staging.at().z);
		}
	}

	/** Ends the blackout, if there is one. */
	public static void endStaging(ServerPlayer player) {
		Staging staging = STAGING.remove(player.getUUID());
		if (staging == null) {
			return;
		}
		player.getAbilities().invulnerable = staging.wasInvulnerable();
		player.onUpdateAbilities();
		player.removeEffect(MobEffects.BLINDNESS);
		player.removeEffect(MobEffects.DARKNESS);
		player.resetFallDistance();
		player.connection.send(new ClientboundSetTitlesAnimationPacket(0, 1, 10));
		player.connection.send(new ClientboundSetTitleTextPacket(Component.empty()));
	}

	/** From the resource pack response packet (on the server thread). */
	public static void onResponse(ServerPlayer player, ServerboundResourcePackPacket packet) {
		if (!packet.id().equals(packId)) {
			return;
		}
		UUID id = player.getUUID();
		LAST_STATUS.put(id, packet.action().name().toLowerCase(java.util.Locale.ROOT));
		boolean before = LOADED.contains(id);
		switch (packet.action()) {
			case SUCCESSFULLY_LOADED -> {
				LOADED.add(id);
				ServerLevel overworld = player.level().getServer().overworld();
				DeepWorldState state = DeepWorldState.get(overworld);
				if (!acceptedBefore(overworld, player)) {
					state.addAnchorPlacement(ACCEPTED_PREFIX + id, 1L);
				}
				if (STAGING.containsKey(id) && dev.deepworld.audio.DeepAudio.follows(player)) {
					// The sounds come next, in the same darkness. DeepAudio ends it.
					darken(player, AUDIO_TIMEOUT_TICKS);
					STAGING.computeIfPresent(id, (same, staging) -> new Staging(staging.at(), overworld.getGameTime() + AUDIO_TIMEOUT_TICKS, staging.wasInvulnerable()));
				} else {
					endStaging(player);
				}
			}
			case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> {
				LOADED.remove(id);
				endStaging(player);
			}
			default -> {
			}
		}
		if (before != LOADED.contains(id)) {
			refreshVisuals(player);
		}
	}

	private static boolean acceptedBefore(ServerLevel level, ServerPlayer player) {
		return !DeepWorldState.get(level.getServer().overworld()).anchorPlacements(ACCEPTED_PREFIX + player.getUUID()).isEmpty();
	}

	/** Removes pack-dependent visuals near the player so they're re-created and sent to the right players. */
	private static void refreshVisuals(ServerPlayer player) {
		ServerLevel level = (ServerLevel) player.level();
		List<Entity> remove = new ArrayList<>();
		for (Entity entity : level.getAllEntities()) {
			if (entity.entityTags().contains(VISUAL_TAG)) {
				remove.add(entity);
			}
		}
		remove.forEach(Entity::discard);
		// And the displays on Deep World's blocks, which are only sent to players with the pack.
		if (LOADED.contains(player.getUUID())) {
			player.getChunkTrackingView().forEach(at -> {
				if (level.getChunkSource().getChunkNow(at.x(), at.z()) instanceof eu.pb4.polymer.virtualentity.impl.HolderAttachmentHolder chunk) {
					chunk.polymerVE$getHolders().forEach(attachment -> attachment.holder().startWatching(player));
				}
			});
		}
	}
}
