package dev.deepworld.audio;

import dev.deepworld.DeepWorld;
import dev.deepworld.mixin.BiomeAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.attribute.AmbientSounds;
import net.minecraft.world.attribute.BackgroundMusic;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * What clients are told the deep biomes sound like, while the server runs.
 *
 * <p>Clients play a biome's music by themselves, which would go over our scenes. So while scenes are in use, the deep biomes are sent
 * to joining players with a silent track instead, and {@link Listener} plays the biome's own music where no scene does. Silent rather
 * than none, and at full music volume: coming from a biome with music volume 0 (a pale garden), the client would otherwise leave the
 * whole Music category turned down, our scenes included (docs/audio-design.md, "Listening test results").
 *
 * <p>Beds are the biomes' own ambient loop: the client loops them exactly, and crossfades when the next biome has another.
 *
 * <p>Clients are only told about biomes when they join, so a change here reaches a player the next time they do.
 */
final class BiomeSounds {
	/** Every deep biome as the data files have it. */
	private static final Map<Biome, EnvironmentAttributeMap> ORIGINALS = new HashMap<>();
	private static boolean silenced;
	private static long silencedAt;
	private static Map<String, String> beds = Map.of();

	private BiomeSounds() {
	}

	/** Takes these settings. True if players have to rejoin for it. */
	static boolean apply(MinecraftServer server, AudioSettings settings, boolean silence) {
		Map<String, String> bedEvents = new HashMap<>();
		Map<String, Biome> biomes = new HashMap<>();
		server.registryAccess().lookupOrThrow(Registries.BIOME).entrySet().forEach(entry -> {
			if (entry.getKey().identifier().getNamespace().equals(DeepWorld.MOD_ID)) {
				String name = entry.getKey().identifier().getPath();
				biomes.put(name, entry.getValue());
				AudioSettings.Bed bed = settings.bedFor(name);
				if (bed != null) {
					bedEvents.put(name, AudioFolder.eventFor(bed));
				}
			}
		});
		if (silence == silenced && bedEvents.equals(beds)) {
			return false;
		}
		if (silence != silenced) {
			silencedAt = System.nanoTime();
		}
		silenced = silence;
		beds = bedEvents;
		BackgroundMusic nothing = new BackgroundMusic(new Music(sound(AudioFolder.SILENCE), 0, 20, false));
		biomes.forEach((name, biome) -> {
			BiomeAccessor access = (BiomeAccessor) (Object) biome;
			EnvironmentAttributeMap was = ORIGINALS.computeIfAbsent(biome, key -> access.deepworld$getAttributes());
			EnvironmentAttributeMap.Builder now = EnvironmentAttributeMap.builder().putAll(was);
			if (silence) {
				now.set(EnvironmentAttributes.BACKGROUND_MUSIC, nothing).set(EnvironmentAttributes.MUSIC_VOLUME, 1.0F);
			}
			if (bedEvents.containsKey(name)) {
				// The biome's cave noises and the like stay.
				AmbientSounds own = was.contains(EnvironmentAttributes.AMBIENT_SOUNDS) ? was.applyModifier(EnvironmentAttributes.AMBIENT_SOUNDS, AmbientSounds.EMPTY) : AmbientSounds.LEGACY_CAVE_SETTINGS;
				now.set(EnvironmentAttributes.AMBIENT_SOUNDS, new AmbientSounds(Optional.of(sound(bedEvents.get(name))), own.mood(), own.additions()));
			}
			access.deepworld$setAttributes(now.build());
		});
		return true;
	}

	/**
	 * Has a client start its bed over. It only starts one where the bed changes, and one it couldn't start (it hadn't the pack yet), or
	 * that a loading pack cut off, counts as playing until the client's player is made anew. A respawn in the same place does that: it
	 * keeps the world, and shows the loading screen for a moment. The rest is what the game sends after a change of dimension.
	 */
	static void restartBed(ServerPlayer player) {
		ServerLevel level = player.level();
		var players = level.getServer().getPlayerList();
		var connection = player.connection;
		connection.send(new ClientboundRespawnPacket(player.createCommonSpawnInfo(level), (byte) 3));
		var difficulty = level.getLevelData();
		connection.send(new ClientboundChangeDifficultyPacket(difficulty.getDifficulty(), difficulty.isDifficultyLocked()));
		players.sendPlayerPermissionLevel(player);
		connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
		connection.send(new ClientboundPlayerAbilitiesPacket(player.getAbilities()));
		players.sendLevelInfo(player, level);
		players.sendAllPlayerInfo(player);
		players.sendActivePlayerEffects(player);
		connection.send(new ClientboundSetExperiencePacket(player.experienceProgress, player.totalExperience, player.experienceLevel));
		if (player.getVehicle() != null) {
			connection.send(new ClientboundSetPassengersPacket(player.getVehicle()));
		}
		if (player.getCamera() != player) {
			connection.send(new ClientboundSetCameraPacket(player.getCamera()));
		}
	}

	private static Holder<SoundEvent> sound(String id) {
		return Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(AudioFolder.NAMESPACE, id)));
	}

	static boolean isSilenced() {
		return silenced;
	}

	/** The server is stopping: nothing of it is left for the next one. */
	static void reset() {
		ORIGINALS.clear();
		silenced = false;
		beds = Map.of();
	}

	/** Whether a player who has just joined was told of silent biomes. They're sent some time before the player counts as joined. */
	static boolean silentForNewcomer() {
		return silenced && System.nanoTime() - silencedAt > 10_000_000_000L;
	}

	/** The music a biome has without us, or null. */
	static Music own(Biome biome) {
		EnvironmentAttributeMap attributes = ORIGINALS.getOrDefault(biome, ((BiomeAccessor) (Object) biome).deepworld$getAttributes());
		if (!attributes.contains(EnvironmentAttributes.BACKGROUND_MUSIC)) {
			return null;
		}
		return attributes.applyModifier(EnvironmentAttributes.BACKGROUND_MUSIC, BackgroundMusic.EMPTY).defaultMusic().orElse(null);
	}
}
