package dev.deepworld.audio;

import dev.deepworld.DeepWorld;
import dev.deepworld.mixin.BiomeAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.attribute.BackgroundMusic;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;

import java.util.HashMap;
import java.util.Map;

/**
 * Clients play a biome's music by themselves, which would go over our scenes. So while scenes are in use, the deep biomes are sent
 * to joining players with a silent track instead, and {@link Listener} plays the biome's own music where no scene does.
 *
 * <p>Silent rather than none, and at full music volume: coming from a biome with music volume 0 (a pale garden), the client would
 * otherwise leave the whole Music category turned down, our scenes included (docs/audio-design.md, "Listening test results").
 *
 * <p>Clients are only told about biomes when they join, so a change here reaches a player the next time they do.
 */
final class BiomeMusic {
	private static final Map<Biome, EnvironmentAttributeMap> ORIGINALS = new HashMap<>();
	private static boolean silenced;
	private static long changedAt;

	private BiomeMusic() {
	}

	/** True if this changed anything. */
	static boolean silence(MinecraftServer server, boolean on) {
		if (on == silenced) {
			return false;
		}
		silenced = on;
		changedAt = System.nanoTime();
		if (!on) {
			ORIGINALS.forEach((biome, attributes) -> ((BiomeAccessor) (Object) biome).deepworld$setAttributes(attributes));
			ORIGINALS.clear();
			return true;
		}
		Holder<SoundEvent> silence = Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(AudioFolder.NAMESPACE, AudioFolder.SILENCE)));
		BackgroundMusic nothing = new BackgroundMusic(new Music(silence, 0, 20, false));
		server.registryAccess().lookupOrThrow(Registries.BIOME).entrySet().forEach(entry -> {
			if (entry.getKey().identifier().getNamespace().equals(DeepWorld.MOD_ID)) {
				BiomeAccessor biome = (BiomeAccessor) (Object) entry.getValue();
				EnvironmentAttributeMap was = biome.deepworld$getAttributes();
				ORIGINALS.put(entry.getValue(), was);
				biome.deepworld$setAttributes(EnvironmentAttributeMap.builder().putAll(was)
					.set(EnvironmentAttributes.BACKGROUND_MUSIC, nothing).set(EnvironmentAttributes.MUSIC_VOLUME, 1.0F).build());
			}
		});
		return true;
	}

	static boolean isSilenced() {
		return silenced;
	}

	/** The server is stopping: nothing of it is left for the next one. */
	static void reset() {
		ORIGINALS.clear();
		silenced = false;
	}

	/** Whether a player who has just joined was told of silent biomes. They're sent some time before the player counts as joined. */
	static boolean silentForNewcomer() {
		return silenced && System.nanoTime() - changedAt > 10_000_000_000L;
	}

	/** The music a biome has without us, or null. */
	static Music own(Biome biome) {
		EnvironmentAttributeMap attributes = ORIGINALS.getOrDefault(biome, ((BiomeAccessor) (Object) biome).deepworld$getAttributes());
		if (!attributes.contains(EnvironmentAttributes.BACKGROUND_MUSIC)) {
			return null;
		}
		Music music = attributes.applyModifier(EnvironmentAttributes.BACKGROUND_MUSIC, BackgroundMusic.EMPTY).defaultMusic().orElse(null);
		return music == null || music.sound().value().location().getNamespace().equals(AudioFolder.NAMESPACE) ? null : music;
	}
}
