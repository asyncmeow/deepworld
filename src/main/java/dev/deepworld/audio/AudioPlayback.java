package dev.deepworld.audio;

import dev.deepworld.audio.AudioFiles.Ready;
import dev.deepworld.audio.AudioSettings.Layer;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.AudioSettings.Volume;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * One scene, cue or file being played to one player. Each sound rides on an entity only that player's client knows, high above them:
 * farther is quieter (mono only). The entity follows the player, so their own movement changes nothing, and moves up and down for
 * fades. Packets go out from the audio thread, not on the server's tick, so a lagging server doesn't disturb loops or fades
 * (measured: docs/audio-design.md, "Listening test results").
 */
final class AudioPlayback {
	/** The closest an entity gets, at full level: overhead and centred. */
	private static final double NEAREST = 100;
	private static final long FRAME_MS = 50;
	/** A layer's volume changes no faster than from silent to full in this many seconds (falling, teleporting): faster is heard as steps. */
	private static final double SHORTEST_CHANGE = AudioReader.SHORTEST_FADE;

	/** How loud a layer should be now: 1 is the file as it is. Asked from the audio thread. */
	interface Levels {
		double level(String layer, Volume volume, boolean mono);
	}

	private static final class Voice {
		/** See Mix.key; "" for a cue or a file. */
		final String key;
		final Ready file;
		final float pitch;
		final SoundSource category;
		final Interaction entity;
		Volume volume;
		/** Now, before the fade: 1 is the file as it is. */
		double level;
		/** Whether the client knows the entity. */
		boolean there;

		Voice(String key, ServerPlayer player, Ready file, Volume volume, float pitch, SoundSource category) {
			this.key = key;
			this.file = file;
			this.volume = volume;
			this.pitch = pitch;
			this.category = category;
			this.entity = new Interaction(EntityTypes.INTERACTION, player.level());
		}

		boolean mono() {
			return file.channels() == 1;
		}
	}

	/** What was asked for. */
	final String name;
	/** Null for a cue or a file. */
	private Scene scene;
	private final ServerPlayer player;
	private final Level level;
	private final ScheduledExecutorService thread;
	private final List<Voice> voices = new ArrayList<>();
	private final Levels levels;
	private ScheduledFuture<?> frames;
	private ScheduledFuture<?> pass;
	private long lastFrame;
	private long nextPass;
	private long soundEnds;
	private double fade;
	private boolean leaving;
	private Vec3 at;
	private boolean over;

	private AudioPlayback(String name, Scene scene, ServerPlayer player, Levels levels, ScheduledExecutorService thread) {
		this.name = name;
		this.scene = scene;
		this.player = player;
		this.level = player.level();
		this.levels = levels;
		this.thread = thread;
		this.at = player.getEyePosition();
	}

	/** On the server thread, as are the others. wait: seconds before the first pass (the rest of a pause). */
	static AudioPlayback scene(Scene scene, Map<String, Ready> files, ServerPlayer player, Levels levels, double wait, ScheduledExecutorService thread) {
		AudioPlayback playback = new AudioPlayback(scene.name(), scene, player, levels, thread);
		for (Layer layer : scene.layers()) {
			playback.voices.add(new Voice(Mix.key(scene.name(), playback.voices.size()), player, files.get(layer.file()), layer.volume(), 1, SoundSource.MUSIC));
		}
		playback.fade = scene.fadeIn() > 0 ? 0 : 1;
		playback.start(wait);
		return playback;
	}

	static AudioPlayback once(String name, Ready file, double decibels, float pitch, SoundSource category, ServerPlayer player, ScheduledExecutorService thread) {
		AudioPlayback playback = new AudioPlayback(name, null, player, (layer, volume, mono) -> Volume.gain(decibels), thread);
		playback.voices.add(new Voice("", player, file, new Volume(0, List.of()), pitch, category));
		playback.fade = 1;
		playback.start(0);
		return playback;
	}

	private synchronized void start(double wait) {
		for (Voice voice : voices) {
			voice.level = wanted(voice);
			appear(voice);
		}
		lastFrame = System.nanoTime();
		nextPass = lastFrame + (long) (wait * 1e9);
		soundEnds = lastFrame;
		frames = thread.scheduleAtFixedRate(this::frame, FRAME_MS, FRAME_MS, TimeUnit.MILLISECONDS);
		schedulePass();
	}

	private void schedulePass() {
		pass = thread.schedule(this::pass, Math.max(0, nextPass - System.nanoTime()), TimeUnit.NANOSECONDS);
	}

	// Volume and place ----------------------------------------------------------------------------------

	private double wanted(Voice voice) {
		return levels.level(voice.key, voice.volume, voice.mono());
	}

	private Vec3 spot(Voice voice) {
		// The client ignores distance for stereo, whose level goes in the sound packet instead.
		return at.add(0, voice.mono() ? Math.max(NEAREST, AudioFolder.RANGE * (1 - voice.level * fade)) : NEAREST, 0);
	}

	private void appear(Voice voice) {
		Vec3 spot = spot(voice);
		player.connection.send(new ClientboundAddEntityPacket(voice.entity.getId(), voice.entity.getUUID(), spot.x, spot.y, spot.z, 0, 0, EntityTypes.INTERACTION, 0, Vec3.ZERO, 0));
		voice.there = true;
	}

	/** The client stops a sound when its entity goes. */
	private void vanish(Voice voice) {
		if (voice.there) {
			voice.there = false;
			player.connection.send(new ClientboundRemoveEntitiesPacket(voice.entity.getId()));
		}
	}

	private static double towards(double from, double to, double most) {
		return Math.abs(to - from) <= most ? to : from + Math.copySign(most, to - from);
	}

	private synchronized void frame() {
		if (over) {
			return;
		}
		long now = System.nanoTime();
		double seconds = (now - lastFrame) / 1e9;
		lastFrame = now;
		double fadeWas = fade;
		double length = scene == null ? 0 : leaving ? scene.fadeOut() : scene.fadeIn();
		fade = towards(fade, leaving ? 0 : 1, length > 0 ? seconds / length : 1);
		if (leaving && fade == 0) {
			stop();
			return;
		}
		Vec3 eye = player.getEyePosition();
		boolean moved = eye.distanceToSqr(at) >= 1;
		if (moved) {
			at = eye;
		}
		for (Voice voice : voices) {
			double was = voice.level;
			voice.level = voice.mono() ? towards(was, wanted(voice), seconds / SHORTEST_CHANGE) : wanted(voice);
			if (!voice.mono() && voice.level == 0) {
				// Muted: it can't be turned down, only stopped. It's back from the next pass.
				vanish(voice);
			}
			if (voice.there && (moved || voice.mono() && (voice.level != was || fade != fadeWas))) {
				player.connection.send(new ClientboundEntityPositionSyncPacket(voice.entity.getId(), PositionPath.of(spot(voice)), 0, 0, 0, false));
			}
		}
	}

	// Passes --------------------------------------------------------------------------------------------

	private double longest() {
		return voices.stream().mapToDouble(voice -> voice.file.seconds() / voice.pitch).max().orElse(0);
	}

	private synchronized void pass() {
		if (over) {
			return;
		}
		if (!leaving) {
			for (Voice voice : voices) {
				if (!voice.mono() && voice.level == 0) {
					continue;
				}
				if (!voice.there) {
					appear(voice);
				}
				SoundEvent sound = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(AudioFolder.NAMESPACE, voice.file.id()));
				float volume = voice.mono() ? 1 : (float) voice.level;
				player.connection.send(new ClientboundSoundEntityPacket(Holder.direct(sound), voice.category, voice.entity, volume, voice.pitch, 0));
			}
			soundEnds = System.nanoTime() + (long) (longest() * 1e9);
		}
		if (scene == null) {
			pass = thread.schedule(this::stop, (long) (longest() * 1000) + 2000, TimeUnit.MILLISECONDS);
			return;
		}
		// From when it was due, not from now, so errors don't add up.
		double[] pause = scene.pause();
		nextPass += (long) (1e9 * (pause != null ? longest() + pause[0] + ThreadLocalRandom.current().nextDouble() * (pause[1] - pause[0])
			: scene.loopAt() > 0 ? scene.loopAt() : longest()));
		schedulePass();
	}

	// From the server thread ------------------------------------------------------------------------------

	/** Fades out, then stops. Stereo can't fade, so it stops here. Returns how many seconds of a pause were left, or 0. */
	synchronized double leave() {
		double left = scene.pause() != null && System.nanoTime() > soundEnds ? Math.max(0, (nextPass - System.nanoTime()) / 1e9) : 0;
		leaving = true;
		voices.stream().filter(voice -> !voice.mono()).forEach(this::vanish);
		return left;
	}

	/** Fades back in from wherever it had got to. Stereo is back from the next pass. */
	synchronized void comeBack() {
		leaving = false;
	}

	/** Takes changed volumes and fades without starting again. False if more than that has changed. */
	synchronized boolean update(Scene now) {
		if (over || scene == null || now == null || now.loopAt() != scene.loopAt() || !Arrays.equals(now.pause(), scene.pause())
			|| !now.layers().stream().map(Layer::file).toList().equals(scene.layers().stream().map(Layer::file).toList())) {
			return false;
		}
		for (int i = 0; i < voices.size(); i++) {
			voices.get(i).volume = now.layers().get(i).volume();
		}
		scene = now;
		return true;
	}

	boolean loops() {
		return scene != null;
	}

	/** The client drops its entities when it changes dimension or respawns, and the sounds on them. */
	boolean isIn(ServerPlayer now) {
		return now == player && now.level() == level;
	}

	synchronized boolean over() {
		return over;
	}

	synchronized boolean leaving() {
		return leaving;
	}

	synchronized void stop() {
		if (over) {
			return;
		}
		over = true;
		frames.cancel(false);
		pass.cancel(false);
		voices.forEach(this::vanish);
	}

	/** Each layer's level right now, in dB (silence: -120). */
	synchronized void levels(Map<String, Double> into) {
		for (Voice voice : voices) {
			double level = now(voice);
			into.merge(voice.key, level < 1e-6 ? -120 : 20 * Math.log10(level), Math::max);
		}
	}

	private double now(Voice voice) {
		return System.nanoTime() > soundEnds ? 0 : voice.mono() ? voice.level * fade : voice.there ? voice.level : 0;
	}

	/** Lines for {@code /deepworld audio now}. */
	synchronized String describe() {
		StringBuilder text = new StringBuilder();
		long now = System.nanoTime();
		if (leaving) {
			text.append("\nfading out: ").append(Math.round(fade * 100)).append("% left");
		} else if (fade < 1) {
			text.append("\nfading in: ").append(Math.round(fade * 100)).append("% there");
		}
		for (Voice voice : voices) {
			text.append("\n").append(voice.file.name()).append(": ").append(decibels(voice.mono() ? voice.level * fade : voice.there ? voice.level : 0));
		}
		if (scene != null && !leaving) {
			text.append(now > soundEnds ? "\nquiet for " : "\nstarts again in ").append(AudioFolder.time(Math.max(0, (nextPass - now) / 1e9)));
		}
		return text.toString();
	}

	private static String decibels(double level) {
		return level < 0.001 ? "silent" : String.format(Locale.ROOT, "%.1f dB", Math.min(0, 20 * Math.log10(level)) + 0.0);
	}
}
