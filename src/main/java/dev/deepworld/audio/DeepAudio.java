package dev.deepworld.audio;

import dev.deepworld.DeepWorld;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.world.DeepConfig;
import dev.deepworld.world.DeepPack;
import dev.deepworld.world.DeepWorldState;
import dev.deepworld.worldgen.DebugChat;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Music and sound from {@code config/deepworld/audio/} (docs/audio-design.md; docs/audio-setup.md for whoever makes the sounds). Here:
 * the folder in use, the audio resource pack, and the commands. {@link Listener} decides what each player hears.
 *
 * <p>The audio is a pack of its own, so a new export doesn't resend the visuals. It goes to players who
 * have the visual pack, once the deep world is open, and to whoever plays something by command. Never while the visual pack is on
 * its way: if two download together and one fails, the client throws both away.
 */
public final class DeepAudio {
	private static final UUID PACK_ID = UUID.fromString("5f1c7e0a-93d4-4a58-8d0e-61b2a7c4f3e9");
	private static final String NO_SERVER = "The server can't send audio: it serves the pack itself, so resource_pack_url in config/deepworld.properties has to be empty (or see the log for why it couldn't).";
	private static final int PACK_TIMEOUT_TICKS = 20 * 120;

	/** The settings in use, and the pack that goes with them. */
	private record Loaded(AudioFolder folder, Path pack, String hash, String url) {
	}

	/** A pack on its way to a player (sent false: still waiting for the visual pack), and what to do once it's there. then null: nobody asked for it, so nothing is said either. */
	private static final class Delivery {
		Runnable then;
		int waited;
		boolean sent;
		String hash;
	}

	private static Loaded loaded;
	private static ExecutorService files;
	private static ScheduledExecutorService sender;
	/** The hash of the audio pack each player's client has loaded. */
	private static final Map<UUID, String> HAS = new HashMap<>();
	private static final Map<UUID, Delivery> DELIVERIES = new HashMap<>();
	/** Players whose game couldn't load, or refused, the pack with this hash: not sent again by itself. */
	private static final Map<UUID, String> REFUSED = new HashMap<>();
	private static final Map<UUID, Listener> LISTENERS = new HashMap<>();
	private static final int TICKS_BETWEEN_LOOKS = 5;

	private DeepAudio() {
	}

	static Path folder() {
		return FabricLoader.getInstance().getConfigDir().resolve("deepworld").resolve("audio");
	}

	// The server --------------------------------------------------------------------------------------

	public static void start(MinecraftServer server) {
		files = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("deepworld-audio-files").factory());
		sender = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("deepworld-audio").priority(Thread.MAX_PRIORITY).factory());
		if (Files.exists(folder().resolve("audio.toml"))) {
			load(server, true, text -> DeepWorld.LOGGER.info("Deep World audio: {}", text.getString()));
		}
	}

	public static void stop() {
		if (files != null) {
			files.shutdownNow();
			sender.shutdownNow();
		}
		loaded = null;
		HAS.clear();
		DELIVERIES.clear();
		REFUSED.clear();
		BiomeSounds.reset();
		Sliders.stop();
		LISTENERS.clear();
	}

	public static void onJoin(ServerPlayer player) {
		LISTENERS.put(player.getUUID(), new Listener(player, BiomeSounds.silentForNewcomer()));
	}

	public static void onLeave(ServerPlayer player) {
		HAS.remove(player.getUUID());
		DELIVERIES.remove(player.getUUID());
		REFUSED.remove(player.getUUID());
		Listener listener = LISTENERS.remove(player.getUUID());
		if (listener != null) {
			listener.stopAll();
		}
	}

	private static Listener listener(ServerPlayer player) {
		return LISTENERS.computeIfAbsent(player.getUUID(), id -> new Listener(player, BiomeSounds.silentForNewcomer()));
	}

	public static void tick(MinecraftServer server) {
		if (loaded == null && !BiomeSounds.isSilenced()) {
			return;
		}
		int tick = server.getTickCount();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Delivery delivery = DELIVERIES.get(player.getUUID());
			if (delivery != null) {
				tickDelivery(player, delivery);
			} else if (getsPack(player)) {
				deliver(player, null);
			}
			if (tick % TICKS_BETWEEN_LOOKS == 0) {
				boolean canHear = has(player) && !DELIVERIES.containsKey(player.getUUID()) && !DeepPack.isOnItsWay(player);
				listener(player).tick(player, tick, canHear ? loaded.folder : null, sender);
			}
		}
	}

	private static boolean has(ServerPlayer player) {
		return loaded != null && !loaded.hash.isEmpty() && loaded.hash.equals(HAS.get(player.getUUID()));
	}

	/** Whether to send this player the audio without being asked: they have the visual pack, and there's something to hear. */
	private static boolean getsPack(ServerPlayer player) {
		return loaded != null && !loaded.url.isEmpty() && loaded.folder.hasAnything() && !has(player) && !loaded.hash.equals(REFUSED.get(player.getUUID()))
			&& DeepPack.hasPack(player) && DeepWorldState.get(player.level().getServer().overworld()).isRevealed();
	}

	/** Whether the audio follows the visual pack this player has just loaded: then the blackout lasts for both. */
	public static boolean follows(ServerPlayer player) {
		return DELIVERIES.containsKey(player.getUUID()) || getsPack(player);
	}

	private static void tickDelivery(ServerPlayer player, Delivery delivery) {
		if (++delivery.waited > PACK_TIMEOUT_TICKS) {
			refused(player, delivery, "Your game never answered about the audio pack. Try again.");
		} else if (!delivery.sent && !DeepPack.isOnItsWay(player)) {
			if (has(player)) {
				// Only the visual pack was in the way.
				arrived(player, delivery);
			} else if (loaded == null || loaded.url.isEmpty()) {
				DELIVERIES.remove(player.getUUID());
				DeepPack.endStaging(player);
			} else {
				send(player, delivery);
			}
		}
	}

	private static void arrived(ServerPlayer player, Delivery delivery) {
		DELIVERIES.remove(player.getUUID());
		REFUSED.remove(player.getUUID());
		listener(player).restartBed();
		DeepPack.endStaging(player);
		if (delivery.then != null) {
			delivery.then.run();
		}
	}

	private static void refused(ServerPlayer player, Delivery delivery, String why) {
		DELIVERIES.remove(player.getUUID());
		if (delivery.hash != null) {
			REFUSED.put(player.getUUID(), delivery.hash);
		}
		DeepPack.endStaging(player);
		if (delivery.then != null) {
			say(player, why);
		} else {
			DeepWorld.LOGGER.info("Deep World audio: {} doesn't have the sounds. {}", player.getScoreboardName(), why);
		}
	}

	private static void say(ServerPlayer player, String text) {
		player.sendSystemMessage(Component.literal(text));
	}

	// Reading the folder --------------------------------------------------------------------------------

	/** Reads the folder in the background and says what's wrong with it. use: also put it in use, if nothing is. */
	static void load(MinecraftServer server, boolean use, Consumer<Component> answer) {
		load(server, use, answer, folder -> { });
	}

	static Set<String> biomes(MinecraftServer server) {
		return server.registryAccess().lookupOrThrow(Registries.BIOME).keySet().stream()
			.filter(id -> id.getNamespace().equals(DeepWorld.MOD_ID)).map(id -> id.getPath()).collect(Collectors.toSet());
	}

	/** then: on the server thread, with what was read, or null if that failed. */
	static void load(MinecraftServer server, boolean use, Consumer<Component> answer, Consumer<AudioFolder> then) {
		Set<String> biomes = biomes(server);
		files.execute(() -> {
			try {
				boolean made = AudioExample.write(folder());
				AudioFolder folder = AudioFolder.read(folder(), biomes);
				Path pack = use && folder.ok() && !folder.files().isEmpty() ? folder.buildPack(folder()) : null;
				String hash = pack == null ? "" : AudioFiles.hash(pack);
				server.execute(() -> {
					if (made) {
						answer.accept(Component.literal("Made the audio folder, with an example audio.toml: " + folder().toAbsolutePath().normalize()));
					}
					if (use && folder.ok()) {
						use(server, folder, pack, hash, answer);
					}
					AudioCommands.report(folder, use, answer);
					then.accept(folder);
				});
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (Exception e) {
				DeepWorld.LOGGER.error("Deep World: couldn't read the audio folder", e);
				server.execute(() -> {
					answer.accept(Component.literal("Couldn't read the audio folder: " + e.getMessage()).withStyle(net.minecraft.ChatFormatting.RED));
					then.accept(null);
				});
			}
		});
	}

	private static void use(MinecraftServer server, AudioFolder folder, Path pack, String hash, Consumer<Component> answer) {
		Loaded before = loaded;
		// An unchanged pack is already being served, and the same path can't be added twice.
		boolean same = before != null && before.hash.equals(hash);
		String url = same ? before.url : pack == null ? "" : DeepPack.serve("/deepworld-audio-" + hash.substring(0, 12) + ".zip", pack);
		loaded = new Loaded(folder, pack, hash, url);
		deleteOtherPacks(pack);
		AudioFiles.tidy(folder(), folder.files().values());
		if (BiomeSounds.apply(server, folder.settings(), folder.hasScenes()) && !server.getPlayerList().getPlayers().isEmpty()) {
			answer.accept(Component.literal("Rejoin once: your game learns which beds the biomes have, and that scenes replace its own music, only when it joins."));
		}
		if (before != null && !same && before.pack != null) {
			DeepPack.stopServing("/deepworld-audio-" + before.hash.substring(0, 12) + ".zip");
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Listener listener = listener(player);
			AudioPlayback asked = listener.asked();
			if (same) {
				listener.update(folder.settings().scenes);
				if (asked != null && asked.loops() && !asked.update(folder.settings().scenes.get(asked.name))) {
					again(player, asked.name);
				}
				continue;
			}
			// Whoever has, or is getting, the old sounds gets the new ones. Loading a pack stops every sound.
			Delivery delivery = DELIVERIES.get(player.getUUID());
			if (HAS.containsKey(player.getUUID()) || delivery != null && delivery.sent) {
				listener.stopAll();
				if (!url.isEmpty()) {
					deliver(player, delivery != null ? delivery.then : () -> {
						if (server.getPlayerList().isOp(player.nameAndId())) {
							say(player, "The changed sounds are ready.");
						}
						if (asked != null && asked.loops()) {
							again(player, asked.name);
						}
					});
				}
			}
		}
	}

	/** Older packs, from this run or earlier ones. */
	private static void deleteOtherPacks(Path pack) {
		try (var old = Files.newDirectoryStream(AudioFiles.cache(folder()), "pack-*.zip")) {
			for (Path one : old) {
				if (pack == null || !one.getFileName().equals(pack.getFileName())) {
					Files.delete(one);
				}
			}
		} catch (IOException e) {
			// On Windows, one that's still being downloaded can't be deleted. The next reload gets it.
			DeepWorld.LOGGER.info("Deep World: couldn't delete an old audio pack: {}", e.toString());
		}
	}

	/** After a reload, what was looping by command starts again as it is now. */
	private static void again(ServerPlayer player, String name) {
		if (exists(name)) {
			begin(player, name);
		} else {
			listener(player).normal();
		}
	}

	private static boolean exists(String name) {
		return loaded.folder.settings().names().contains(name) || loaded.folder.files().containsKey(name);
	}

	// The pack --------------------------------------------------------------------------------------------

	private static void deliver(ServerPlayer player, Runnable then) {
		Delivery delivery = new Delivery();
		delivery.then = then;
		DELIVERIES.put(player.getUUID(), delivery);
	}

	private static void send(ServerPlayer player, Delivery delivery) {
		delivery.sent = true;
		delivery.waited = 0;
		delivery.hash = loaded.hash;
		player.connection.send(new ClientboundResourcePackPushPacket(PACK_ID, loaded.url, loaded.hash, false, Optional.of(Component.literal("Sounds for the deep."))));
	}

	/** From every resource pack response, ours or not (on the server thread). */
	public static void onResponse(ServerPlayer player, ServerboundResourcePackPacket packet) {
		UUID id = player.getUUID();
		boolean loadedIt = packet.action() == ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED;
		if (!packet.id().equals(PACK_ID)) {
			if (loadedIt) {
				// Loading any pack stops every sound.
				listener(player).lostSounds();
				if (has(player) && !DELIVERIES.containsKey(id)) {
					listener(player).restartBed();
				}
			}
			return;
		}
		Delivery delivery = DELIVERIES.get(id);
		switch (packet.action()) {
			case SUCCESSFULLY_LOADED -> {
				if (delivery != null && delivery.sent) {
					listener(player).lostSounds();
					HAS.put(id, delivery.hash);
					arrived(player, delivery);
				}
			}
			case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD -> {
				HAS.remove(id);
				if (delivery != null && delivery.sent) {
					refused(player, delivery, packet.action() == ServerboundResourcePackPacket.Action.DECLINED
						? "You declined the audio pack. To get it, set Server Resource Packs to Enabled for this server (Edit, in the server list) and rejoin."
						: "Your game couldn't load the audio pack from " + (loaded == null ? "the server" : loaded.url) + " (" + packet.action().name().toLowerCase(java.util.Locale.ROOT)
							+ "). Can this computer reach that address?");
				}
			}
			// Also sent for the old version when a new one replaces it, so it doesn't end a delivery.
			case DISCARDED -> HAS.remove(id);
			default -> {
			}
		}
	}

	// Playing ---------------------------------------------------------------------------------------------

	static void silence(ServerPlayer player) {
		listener(player).silence();
	}

	/** Back to what fits where the player is. */
	static void normal(ServerPlayer player) {
		listener(player).mix(Mix.NONE);
		listener(player).pretend(Double.NaN);
	}

	/** Something happened that a cue may go with (see AudioReader.EVENTS). On the server thread. */
	public static void event(String what, ServerLevel level, Vec3 at) {
		if (loaded == null || loaded.folder.settings().cues.isEmpty()) {
			return;
		}
		for (ServerPlayer player : level.players()) {
			if (has(player) && !DELIVERIES.containsKey(player.getUUID())) {
				listener(player).event(what, at, loaded.folder);
			}
		}
	}

	/** Null if nothing is in use. */
	static AudioFolder inUse() {
		return loaded == null ? null : loaded.folder;
	}

	static Listener of(ServerPlayer player) {
		return listener(player);
	}

	static boolean canHear(ServerPlayer player) {
		return has(player);
	}

	static void noDepth(ServerPlayer player) {
		listener(player).pretend(Double.NaN);
	}

	/** Pretends the player is at a depth. Null, or why not. */
	static String depth(ServerPlayer player, int y) {
		if (loaded == null || !loaded.folder.hasScenes() && loaded.folder.settings().cues.isEmpty()) {
			return "No scenes or cues that start by themselves are in use. Run /deepworld audio reload and see what it says.";
		}
		if (loaded.url.isEmpty()) {
			return NO_SERVER;
		}
		listener(player).pretend(y);
		if (!has(player)) {
			say(player, "Sending you the sounds first.");
			Delivery on = DELIVERIES.get(player.getUUID());
			if (on == null) {
				deliver(player, () -> { });
			} else if (on.then == null) {
				on.then = () -> { };
			}
		}
		return null;
	}

	static String now(ServerPlayer player) {
		return listener(player).describe(has(player) ? loaded.folder : null, DELIVERIES.containsKey(player.getUUID()));
	}

	/** Plays a scene, cue, bed or file to one player, sending the pack first if needed. Null, or why not. */
	static String play(ServerPlayer player, String name) {
		if (loaded == null) {
			return "No audio is in use. Run /deepworld audio reload and see what it says.";
		}
		AudioFolder folder = loaded.folder;
		AudioSettings settings = folder.settings();
		if (!exists(name)) {
			List<String> all = new ArrayList<>(settings.names());
			all.addAll(folder.files().keySet());
			return "There's nothing called \"" + name + "\"." + AudioReader.suggest(name, all) + (all.isEmpty() ? "" : " There are: " + String.join(", ", all));
		}
		if (loaded.url.isEmpty()) {
			return NO_SERVER;
		}
		if (has(player) && !DeepPack.isOnItsWay(player)) {
			begin(player, name);
		} else {
			say(player, "Sending you the sounds. \"" + name + "\" plays once they've loaded.");
			Delivery on = DELIVERIES.get(player.getUUID());
			if (on == null) {
				deliver(player, () -> start(player, name));
			} else {
				on.then = () -> start(player, name);
			}
		}
		return null;
	}

	/** A delivery later: a reload may have taken it away meanwhile. */
	private static void start(ServerPlayer player, String name) {
		if (exists(name)) {
			begin(player, name);
		} else {
			say(player, "\"" + name + "\" isn't there any more.");
		}
	}

	private static void begin(ServerPlayer player, String name) {
		Listener listener = listener(player);
		if (loaded.folder.settings().cues.get(name) instanceof AudioSettings.Cue cue) {
			// Over what's playing, to hear how they go together.
			player.sendSystemMessage(DebugChat.auto("Playing " + name + ": " + listener.cue(cue, null)));
			return;
		}
		// The game's own music, or a scene, would play over it.
		listener.silence();
		listener.normal();
		AudioFolder folder = loaded.folder;
		AudioSettings settings = folder.settings();
		StringBuilder said = new StringBuilder("Playing " + name);
		AudioPlayback playback;
		if (settings.scenes.get(name) instanceof Scene scene) {
			for (var layer : scene.layers()) {
				double level = layer.volume().loudest();
				said.append("\n").append(layer.file()).append(": ").append(level == Double.NEGATIVE_INFINITY ? "silent" : DeepConfig.text(level) + " dB")
					.append(!layer.volume().changes() ? "" : listener.pretends() ? " at most, now for Y " + DeepConfig.text(listener.pretendedDepth()) : ", its loudest")
					.append(folder.files().get(layer.file()).channels() == 2 ? ", stereo" : "");
			}
			said.append("\nuntil /deepworld audio play off");
			playback = AudioPlayback.scene(scene, folder.files(), player, listener::levelAsked, 0, sender);
		} else if (settings.beds.containsKey(name)) {
			said.append(", once through (in its biome it will loop without a seam)");
			playback = AudioPlayback.once(name, folder.files().get(settings.beds.get(name).file()), settings.beds.get(name).volume(), 1, SoundSource.AMBIENT, player, sender);
		} else {
			playback = AudioPlayback.once(name, folder.files().get(name), 0, 1, SoundSource.MUSIC, player, sender);
		}
		listener.ask(playback);
		player.sendSystemMessage(DebugChat.auto(said.toString()));
	}
}
