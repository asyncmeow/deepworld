package dev.deepworld.audio;

import dev.deepworld.DeepWorld;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.SceneChooser.Spot;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

/** Decides what one player hears: the scene that fits where they are, or what they asked for by command. On the server thread. */
final class Listener {
	/** The top of the deep world: no scene starts by itself above it. */
	private static final int TOP = -64;
	/** A scene has to fit this long before it takes over, so the edge between two biomes doesn't switch back and forth. */
	private static final int SETTLE_TICKS = 20;
	/** Scenes at once, one of them fading out: the client plays 8 streamed sounds at most. */
	private static final int MOST_SCENES = 2;
	/** Longer than any of the game's own songs in the deep biomes. */
	private static final int LONGEST_SONG = 20 * 60 * 6;

	/** Whether the client was told the deep biomes have no music (see BiomeMusic). */
	private final boolean silentBiomes;
	private ServerPlayer player;
	/** The depth to pretend, or not a number. Read from the audio thread too. */
	private volatile double pretend = Double.NaN;
	private final Map<String, AudioPlayback> running = new HashMap<>();
	/** The scene that should be playing, and the one that may replace it soon. */
	private String wanted;
	private String next;
	private long nextSince;
	/** For scenes left during a pause: the tick their pause is over, so going out and in doesn't skip it. */
	private final Map<String, Long> quietUntil = new HashMap<>();
	private AudioPlayback asked;
	private boolean silent;
	/** The biome's own music, played by us: when the next song may start, and the one playing. */
	private long nextSong = -1;
	private Identifier song;

	Listener(ServerPlayer player, boolean silentBiomes) {
		this.player = player;
		this.silentBiomes = silentBiomes;
	}

	// By command ----------------------------------------------------------------------------------------

	/** Plays this instead of everything else. */
	void ask(AudioPlayback playback) {
		asked = playback;
	}

	/** The command's playback while it goes on by itself, for starting it again after a reload. */
	AudioPlayback asked() {
		return asked;
	}

	void silence() {
		stopAll();
		stopMusic();
		silent = true;
	}

	/** Back to what fits. */
	void normal() {
		if (asked != null) {
			asked.stop();
			asked = null;
		}
		silent = false;
	}

	void pretend(double y) {
		pretend = y;
		normal();
	}

	boolean pretends() {
		return !Double.isNaN(pretend);
	}

	double pretendedDepth() {
		return pretend;
	}

	/** Everything of ours ends at once. */
	void stopAll() {
		running.values().forEach(AudioPlayback::stop);
		running.clear();
		wanted = null;
		next = null;
		if (asked != null) {
			asked.stop();
			asked = null;
		}
	}

	/** The client has stopped every sound (a pack was loaded). */
	void lostSounds() {
		stopAll();
		song = null;
	}

	/** Changed settings: what goes on with the same files keeps playing. */
	void update(Map<String, Scene> scenes) {
		running.values().removeIf(playback -> {
			if (playback.update(scenes.get(playback.name))) {
				return false;
			}
			playback.stop();
			if (playback.name.equals(wanted)) {
				wanted = null;
			}
			return true;
		});
	}

	// By itself -----------------------------------------------------------------------------------------

	/** folder: null if this player can't hear our sounds now. */
	void tick(ServerPlayer now, long tick, AudioFolder folder, ScheduledExecutorService thread) {
		if (now != player || running.values().stream().anyMatch(playback -> !playback.isIn(now))) {
			stopAll();
			player = now;
			song = null;
		}
		running.values().removeIf(AudioPlayback::over);
		if (asked != null && (asked.over() || !asked.isIn(now))) {
			asked.stop();
			asked = null;
		}
		if (asked != null || silent) {
			return;
		}
		Scene best = folder == null ? null : fitting(folder).stream().findFirst().orElse(null);
		String name = best == null ? null : best.name();
		if (!java.util.Objects.equals(name, next)) {
			next = name;
			nextSince = tick;
		}
		if (!java.util.Objects.equals(name, wanted) && (wanted == null || tick - nextSince >= SETTLE_TICKS)) {
			change(best, folder, tick, thread);
		}
		if (wanted == null && running.isEmpty()) {
			ownMusic(tick);
		} else if (!silentBiomes && tick % 20 == 0) {
			// This client may start its biome's music over ours.
			Music music = BiomeMusic.own(biome());
			if (music != null) {
				player.connection.send(new ClientboundStopSoundPacket(music.sound().value().location(), SoundSource.MUSIC));
			}
		}
	}

	private void change(Scene to, AudioFolder folder, long tick, ScheduledExecutorService thread) {
		String leaves = wanted;
		if (wanted != null && running.get(wanted) != null) {
			double left = running.get(wanted).leave();
			if (left > 0) {
				quietUntil.put(wanted, tick + (long) (left * 20));
			}
		}
		wanted = to == null ? null : to.name();
		if (to == null) {
			return;
		}
		AudioPlayback before = running.get(wanted);
		if (before != null) {
			before.comeBack();
			return;
		}
		if (running.isEmpty()) {
			stopMusic();
		}
		if (running.size() >= MOST_SCENES) {
			// What was already on its way out goes now.
			running.values().stream().filter(playback -> !playback.name.equals(leaves)).forEach(AudioPlayback::stop);
			running.values().removeIf(AudioPlayback::over);
		}
		Long quiet = quietUntil.remove(wanted);
		double wait = quiet == null ? 0 : Math.max(0, (quiet - tick) / 20.0);
		running.put(wanted, AudioPlayback.scene(to, folder.files(), player, this::depth, wait, thread));
	}

	private double depth() {
		return Double.isNaN(pretend) ? player.getY() : pretend;
	}

	private Holder<Biome> biomeHolder() {
		return player.level().getBiome(player.blockPosition());
	}

	private Biome biome() {
		return biomeHolder().value();
	}

	private Spot spot() {
		String biome = biomeHolder().unwrapKey().filter(key -> key.identifier().getNamespace().equals(DeepWorld.MOD_ID)).map(key -> key.identifier().getPath()).orElse("");
		return new Spot(depth(), biome);
	}

	private boolean isDeep() {
		return player.level().dimension() == Level.OVERWORLD && player.getY() < TOP;
	}

	private List<Scene> fitting(AudioFolder folder) {
		return isDeep() || pretends() ? SceneChooser.fitting(folder.settings().scenes.values(), spot()) : List.of();
	}

	// The game's music ----------------------------------------------------------------------------------

	private void stopMusic() {
		player.connection.send(new ClientboundStopSoundPacket(null, SoundSource.MUSIC));
		song = null;
	}

	/** Where no scene plays, the biome's own music, now and then, as the client would have. */
	private void ownMusic(long tick) {
		if (!silentBiomes || !isDeep()) {
			return;
		}
		Music music = BiomeMusic.own(biome());
		if (music == null) {
			return;
		}
		if (nextSong < 0) {
			nextSong = tick + player.getRandom().nextInt(Math.max(1, music.minDelay() / 2));
		}
		if (tick >= nextSong) {
			song = music.sound().value().location();
			player.connection.send(new ClientboundSoundEntityPacket(music.sound(), SoundSource.MUSIC, player, 1, 1, player.getRandom().nextLong()));
			nextSong = tick + LONGEST_SONG + music.minDelay() + player.getRandom().nextInt(Math.max(1, music.maxDelay() - music.minDelay()));
		}
	}

	/** For {@code /deepworld audio now}. */
	String describe(AudioFolder folder, boolean onTheirWay) {
		Spot spot = spot();
		StringBuilder text = new StringBuilder("Y " + Math.round(spot.y()) + (pretends() ? " (pretended)" : "") + ", biome " + (spot.biome().isEmpty() ? "not a deep one" : spot.biome())
			+ (spot.y() < TOP ? ", zone " + spot.zone() : ""));
		if (silent) {
			return text + "\nSilenced by command, until /deepworld audio play off";
		}
		if (asked != null) {
			return text + "\nPlaying " + asked.name + ", by command" + asked.describe();
		}
		if (folder == null) {
			return text + (onTheirWay ? "\nThe sounds are on their way to your game." : "\nNo scenes: your game doesn't have the sounds. They're sent when you first go down after the deep has opened, or with play or depth.");
		}
		if (!isDeep() && !pretends()) {
			return text + "\nNo scenes up here. To hear them anyway: /deepworld audio depth -300";
		}
		List<Scene> fitting = fitting(folder);
		if (fitting.isEmpty()) {
			text.append("\nNo scene fits here").append(song == null ? "" : ". Last song of the game's own: " + song.getPath());
		} else {
			text.append("\nFits best: ").append(fitting.getFirst().name());
			if (fitting.size() > 1) {
				text.append(". Also fits: ").append(String.join(", ", fitting.subList(1, fitting.size()).stream().map(Scene::name).toList()));
			}
		}
		running.values().stream().sorted(java.util.Comparator.comparing(AudioPlayback::leaving)).forEach(playback -> text.append("\nscene ").append(playback.name).append(playback.describe()));
		return text.toString();
	}
}
