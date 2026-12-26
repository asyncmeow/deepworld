package dev.deepworld.audio;

import dev.deepworld.DeepWorld;
import dev.deepworld.audio.AudioSettings.Cue;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.AudioSettings.Volume;
import dev.deepworld.audio.SceneChooser.Spot;
import dev.deepworld.world.DeepWorldState;
import dev.deepworld.worldgen.Places;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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

	/** Whether the client was told the deep biomes have no music (see BiomeSounds). */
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
	private volatile Mix mix = Mix.NONE;
	/** A cue turning the scenes down: how much, and until when. */
	private volatile double duck = 1;
	private volatile long duckUntil;
	/** When each cue that plays at random is next due. */
	private final Map<String, Long> nextCue = new HashMap<>();
	/** Whether this client has been where there's a bed since its player was made: see BiomeSounds.restartBed. */
	private boolean metBed;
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

	Mix mix() {
		return mix;
	}

	void mix(Mix now) {
		mix = now;
	}

	/** For scenes that play by themselves. */
	private double level(String layer, Volume volume, boolean mono) {
		return level(layer, volume, mono, depth());
	}

	/** For a scene played by command: at its loudest, unless a depth is pretended. */
	double levelAsked(String layer, Volume volume, boolean mono) {
		return level(layer, volume, mono, pretend);
	}

	private double level(String layer, Volume own, boolean mono, double y) {
		Mix now = mix;
		if (now.silences(layer)) {
			return 0;
		}
		Volume volume = now.volume(layer, own);
		double level = Double.isNaN(y) ? Volume.gain(volume.loudest()) : volume.gainAt(y);
		// Stereo keeps the level it starts with, so it would stay down until the next pass.
		return mono && System.nanoTime() < duckUntil ? level * duck : level;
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

	/** Whatever the player has: this is about what the client was told. */
	private boolean inBed() {
		AudioFolder used = DeepAudio.inUse();
		if (used == null || used.settings().beds.isEmpty()) {
			return false;
		}
		String biome = spot().biome();
		return !biome.isEmpty() && used.settings().bedFor(biome) != null;
	}

	/** The pack is there, and no other is on its way. */
	void restartBed() {
		if ((metBed || inBed()) && !player.isDeadOrDying() && !player.isRemoved()) {
			metBed = false;
			BiomeSounds.restartBed(player);
		}
	}

	/** Changed settings: what goes on with the same files keeps playing. */
	void update(Map<String, Scene> scenes) {
		nextCue.clear();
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
		metBed = metBed || inBed();
		if (asked != null && (asked.over() || !asked.isIn(now))) {
			asked.stop();
			asked = null;
		}
		if (asked != null || silent) {
			return;
		}
		if (folder != null) {
			cues(folder, tick);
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
			Music music = BiomeSounds.own(biome());
			if (music != null) {
				player.connection.send(new ClientboundStopSoundPacket(music.sound().value().location(), SoundSource.MUSIC));
			}
		}
	}

	// Cues ----------------------------------------------------------------------------------------------

	private void cues(AudioFolder folder, long tick) {
		if (folder.settings().cues.isEmpty() || !isDeep() && !pretends()) {
			return;
		}
		Spot spot = spot();
		for (Cue cue : folder.settings().cues.values()) {
			boolean fits = SceneChooser.fits(cue.when(), spot);
			if (cue.every() != null) {
				if (!fits) {
					nextCue.remove(cue.name());
				} else if (tick >= nextCue.computeIfAbsent(cue.name(), name -> tick + wait(cue))) {
					nextCue.put(cue.name(), tick + wait(cue));
					cue(cue, null);
				}
			}
			if (fits && AudioReader.FIRST_VISIT.equals(cue.on()) && !pretends()) {
				DeepWorldState state = DeepWorldState.get(player.level().getServer().overworld());
				String visit = "audio_visit:" + cue.name() + ":" + player.getUUID();
				if (state.anchorPlacements(visit).isEmpty()) {
					state.addAnchorPlacement(visit, 1L);
					cue(cue, null);
				}
			}
		}
	}

	private long wait(Cue cue) {
		return (long) (20 * between(cue.every()));
	}

	private double between(double[] range) {
		return range[0] + player.getRandom().nextDouble() * (range[1] - range[0]);
	}

	/** Something happened in the world. */
	void event(String what, Vec3 at, AudioFolder folder) {
		if (silent || asked != null) {
			return;
		}
		for (Cue cue : folder.settings().cues.values()) {
			if (what.equals(cue.on()) && player.getEyePosition().distanceTo(at) <= cue.range() && SceneChooser.fits(cue.when(), spot())) {
				cue(cue, at);
			}
		}
	}

	/** Plays a cue once. at: where it happened, or null. Returns what was played, for messages. */
	String cue(Cue cue, Vec3 at) {
		RandomSource random = player.getRandom();
		String file = cue.files().get(random.nextInt(cue.files().size()));
		float pitch = cue.pitch() == null ? 1 : (float) between(cue.pitch());
		float volume = (float) Volume.gain(cue.volume());
		Holder<SoundEvent> sound = Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(AudioFolder.NAMESPACE, AudioFolder.eventFor(cue, file))));
		String where = "";
		Vec3 from = null;
		if (cue.distance() != null) {
			double yaw = random.nextDouble() * Math.PI * 2;
			double up = random.nextDouble() - 0.5;
			double flat = Math.sqrt(1 - up * up);
			double away = between(cue.distance());
			from = player.getEyePosition().add(new Vec3(Math.cos(yaw) * flat, up, Math.sin(yaw) * flat).scale(away));
			where = String.format(Locale.ROOT, ", %.0f blocks away", away);
		} else if (cue.fromEvent()) {
			// By command, nothing has happened: a few blocks ahead.
			from = at != null ? at : player.getEyePosition().add(player.getLookAngle().scale(Math.min(8, cue.range() / 4)));
			where = String.format(Locale.ROOT, ", %.0f blocks away", from.distanceTo(player.getEyePosition()));
		}
		player.connection.send(from == null ? new ClientboundSoundEntityPacket(sound, SoundSource.AMBIENT, player, volume, pitch, 0)
			: new ClientboundSoundPacket(sound, SoundSource.AMBIENT, from.x, from.y, from.z, volume, pitch, 0));
		if (cue.duckFor() > 0) {
			duck = Volume.gain(cue.duck());
			duckUntil = System.nanoTime() + (long) (cue.duckFor() * 1e9);
		}
		return file + String.format(Locale.ROOT, ", pitch %.2f", pitch) + where;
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
		running.put(wanted, AudioPlayback.scene(to, folder.files(), player, this::level, wait, thread));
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
		return new Spot(depth(), biome, player.level() instanceof ServerLevel level ? Places.at(level, player.position()) : "");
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
		Music music = BiomeSounds.own(biome());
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

	/** For the sliders page: what's playing, and each layer's level in dB. */
	Map<String, Double> levels() {
		Map<String, Double> levels = new HashMap<>();
		running.values().forEach(playback -> playback.levels(levels));
		if (asked != null) {
			asked.levels(levels);
		}
		return levels;
	}

	double y() {
		return depth();
	}

	String playing() {
		return silent ? "silence" : asked != null ? asked.name + " (by command)" : wanted == null ? "" : wanted;
	}

	/** For {@code /deepworld audio now}. */
	String describe(AudioFolder folder, boolean onTheirWay) {
		Spot spot = spot();
		StringBuilder text = new StringBuilder("Y " + Math.round(spot.y()) + (pretends() ? " (pretended)" : "") + ", biome " + (spot.biome().isEmpty() ? "not a deep one" : spot.biome())
			+ (spot.y() < TOP ? ", zone " + spot.zone() : "") + (spot.place().isEmpty() ? "" : ", in " + spot.place()));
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
		if (folder.settings().bedFor(spot.biome()) instanceof AudioSettings.Bed bed && !spot.biome().isEmpty()) {
			text.append("\nbed ").append(bed.name()).append(": ").append(bed.file());
		}
		long tick = player.level().getServer().getTickCount();
		nextCue.forEach((name, due) -> text.append("\ncue ").append(name).append(" in ").append(AudioFolder.time(Math.max(0, (due - tick) / 20))));
		running.values().stream().sorted(java.util.Comparator.comparing(AudioPlayback::leaving)).forEach(playback -> text.append("\nscene ").append(playback.name).append(playback.describe()));
		return text.toString();
	}
}
