package dev.deepworld.audio;

import dev.deepworld.DeepWorld;
import dev.deepworld.audio.AudioFiles.Ready;
import dev.deepworld.audio.AudioPlayback.Voice;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.world.DeepPack;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;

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
 * Music and sound from {@code config/deepworld/audio/} (docs/audio-design.md; docs/audio-setup.md for whoever makes the sounds). So far:
 * reading and checking the folder, the audio resource pack, and playing things on command. Nothing plays by itself yet.
 *
 * <p>The audio is a pack of its own, so a new export doesn't resend the visuals. It's only sent to a player who's played something by
 * command, and only once the visual pack has settled: if two download together and one fails, the client throws both away.
 */
public final class DeepAudio {
	private static final UUID PACK_ID = UUID.fromString("5f1c7e0a-93d4-4a58-8d0e-61b2a7c4f3e9");
	private static final int PACK_TIMEOUT_TICKS = 20 * 120;

	/** The settings in use, and the pack that goes with them. */
	private record Loaded(AudioFolder folder, Path pack, String hash, String url) {
	}

	/** A pack on its way to a player, and what to do once it's there. sentAt 0: still waiting for the visual pack. */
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
	private static final Map<UUID, AudioPlayback> PLAYING = new HashMap<>();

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
		PLAYING.clear();
	}

	public static void onLeave(ServerPlayer player) {
		HAS.remove(player.getUUID());
		DELIVERIES.remove(player.getUUID());
		AudioPlayback playing = PLAYING.remove(player.getUUID());
		if (playing != null) {
			playing.stop();
		}
	}

	public static void tick(MinecraftServer server) {
		if (PLAYING.isEmpty() && DELIVERIES.isEmpty()) {
			return;
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			AudioPlayback playing = PLAYING.get(player.getUUID());
			if (playing != null && (playing.over() || playing.lost(player))) {
				playing.stop();
				PLAYING.remove(player.getUUID());
			}
			Delivery delivery = DELIVERIES.get(player.getUUID());
			if (delivery != null) {
				if (++delivery.waited > PACK_TIMEOUT_TICKS) {
					DELIVERIES.remove(player.getUUID());
					say(player, "Your game never answered about the audio pack. Try again.");
				} else if (!delivery.sent && !DeepPack.isOnItsWay(player)) {
					if (loaded.hash.equals(HAS.get(player.getUUID()))) {
						// Only the visual pack was in the way.
						DELIVERIES.remove(player.getUUID());
						delivery.then.run();
					} else if (loaded.url.isEmpty()) {
						DELIVERIES.remove(player.getUUID());
					} else {
						send(player, delivery);
					}
				}
			}
		}
	}

	private static void say(ServerPlayer player, String text) {
		player.sendSystemMessage(Component.literal(text));
	}

	// Reading the folder --------------------------------------------------------------------------------

	/** Reads the folder in the background and says what's wrong with it. use: also put it in use, if nothing is. */
	static void load(MinecraftServer server, boolean use, Consumer<Component> answer) {
		Set<String> biomes = server.registryAccess().lookupOrThrow(Registries.BIOME).keySet().stream()
			.filter(id -> id.getNamespace().equals(DeepWorld.MOD_ID)).map(id -> id.getPath()).collect(Collectors.toSet());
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
						use(server, folder, pack, hash);
					}
					AudioCommands.report(folder, use, answer);
				});
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (Exception e) {
				DeepWorld.LOGGER.error("Deep World: couldn't read the audio folder", e);
				server.execute(() -> answer.accept(Component.literal("Couldn't read the audio folder: " + e.getMessage()).withStyle(net.minecraft.ChatFormatting.RED)));
			}
		});
	}

	private static void use(MinecraftServer server, AudioFolder folder, Path pack, String hash) {
		Loaded before = loaded;
		// An unchanged pack is already being served, and the same path can't be added twice.
		boolean same = before != null && before.hash.equals(hash);
		String url = same ? before.url : pack == null ? "" : DeepPack.serve("/deepworld-audio-" + hash.substring(0, 12) + ".zip", pack);
		loaded = new Loaded(folder, pack, hash, url);
		deleteOtherPacks(pack);
		if (before == null) {
			return;
		}
		if (same) {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				again(player, PLAYING.get(player.getUUID()));
			}
			return;
		}
		if (before.pack != null) {
			DeepPack.stopServing("/deepworld-audio-" + before.hash.substring(0, 12) + ".zip");
		}
		// Whoever has, or is getting, the old sounds gets the new ones. Loading a pack stops every sound.
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Delivery delivery = DELIVERIES.get(player.getUUID());
			if (HAS.containsKey(player.getUUID()) || delivery != null && delivery.sent) {
				AudioPlayback playing = PLAYING.get(player.getUUID());
				silence(player);
				if (!url.isEmpty()) {
					deliver(player, delivery != null ? delivery.then : () -> {
						say(player, "The changed sounds are ready.");
						again(player, playing);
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

	/** After a reload, what was looping starts again as it is now. */
	private static void again(ServerPlayer player, AudioPlayback playing) {
		if (playing != null && playing.loops) {
			silence(player);
			if (exists(playing.name)) {
				begin(player, playing.name);
			}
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
				silence(player);
			}
			return;
		}
		Delivery delivery = DELIVERIES.get(id);
		switch (packet.action()) {
			case SUCCESSFULLY_LOADED -> {
				if (delivery != null && delivery.sent) {
					DELIVERIES.remove(id);
					HAS.put(id, delivery.hash);
					delivery.then.run();
				}
			}
			case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD -> {
				HAS.remove(id);
				if (delivery != null && delivery.sent) {
					DELIVERIES.remove(id);
					say(player, packet.action() == ServerboundResourcePackPacket.Action.DECLINED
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
		AudioPlayback playing = PLAYING.remove(player.getUUID());
		if (playing != null) {
			playing.stop();
		}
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
			return "The server can't send audio: it serves the pack itself, so resource_pack_url in config/deepworld.properties has to be empty (or see the log for why it couldn't).";
		}
		if (loaded.hash.equals(HAS.get(player.getUUID())) && !DeepPack.isOnItsWay(player)) {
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
		silence(player);
		AudioFolder folder = loaded.folder;
		AudioSettings settings = folder.settings();
		List<Voice> voices = new ArrayList<>();
		double loop = 0;
		StringBuilder said = new StringBuilder("Playing " + name);
		if (settings.scenes.get(name) instanceof Scene scene) {
			for (var layer : scene.layers()) {
				Ready file = folder.files().get(layer.file());
				double level = layer.volume().loudest();
				said.append("\n").append(layer.file()).append(": ").append(level == Double.NEGATIVE_INFINITY ? "silent" : dev.deepworld.world.DeepConfig.text(level) + " dB")
					.append(layer.volume().changes() ? ", its loudest (following depth comes later)" : "").append(file.channels() == 2 ? ", stereo" : "");
				voices.add(new Voice(file, level, 1, SoundSource.MUSIC));
			}
			if (scene.pause() == null) {
				loop = scene.loopAt() > 0 ? scene.loopAt() : voices.stream().mapToDouble(voice -> voice.file().seconds()).max().orElse(0);
				said.append("\nloops every ").append(AudioFolder.time(loop)).append(" until /deepworld audio play off");
			}
		} else if (settings.cues.containsKey(name)) {
			var cue = settings.cues.get(name);
			var random = player.getRandom();
			String file = cue.files().get(random.nextInt(cue.files().size()));
			float pitch = cue.pitch() == null ? 1 : (float) (cue.pitch()[0] + random.nextDouble() * (cue.pitch()[1] - cue.pitch()[0]));
			said.append(": ").append(file).append(String.format(java.util.Locale.ROOT, ", pitch %.2f", pitch));
			voices.add(new Voice(folder.files().get(file), 0, pitch, SoundSource.AMBIENT));
		} else if (settings.beds.containsKey(name)) {
			said.append(", once through (in its biome it will loop without a seam)");
			voices.add(new Voice(folder.files().get(settings.beds.get(name).file()), 0, 1, SoundSource.AMBIENT));
		} else {
			voices.add(new Voice(folder.files().get(name), 0, 1, SoundSource.MUSIC));
		}
		// The game's own music would play over it.
		player.connection.send(new net.minecraft.network.protocol.game.ClientboundStopSoundPacket(null, SoundSource.MUSIC));
		PLAYING.put(player.getUUID(), new AudioPlayback(name, player, voices, loop, sender));
		player.sendSystemMessage(dev.deepworld.worldgen.DebugChat.auto(said.toString()));
	}
}
