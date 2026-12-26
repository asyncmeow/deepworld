package dev.deepworld.audio;

import dev.deepworld.audio.AudioFiles.Ready;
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
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * What one player is being played. Each sound rides on an entity only that player's client knows, high above them: farther is quieter
 * (mono only). The entity follows the player, so their own movement changes nothing. Packets go out from the audio thread, not on the
 * server's tick, so a lagging server doesn't disturb loops (measured: docs/audio-design.md, "Listening test results").
 */
final class AudioPlayback {
	/** The closest an entity gets, at full level: overhead and centred. */
	private static final double NEAREST = 100;

	record Voice(Ready file, double decibels, float pitch, SoundSource category) {
	}

	/** What was asked for, and whether it goes on until it's stopped. */
	final String name;
	final boolean loops;
	private final ServerPlayer player;
	private final Level level;
	private final List<Voice> voices;
	private final List<Interaction> entities = new ArrayList<>();
	private final List<ScheduledFuture<?>> tasks = new ArrayList<>();
	private Vec3 at;
	private boolean over;

	/** On the server thread. loop: seconds from one pass to the next, or 0 for a single pass. */
	AudioPlayback(String name, ServerPlayer player, List<Voice> voices, double loop, ScheduledExecutorService thread) {
		this.name = name;
		this.loops = loop > 0;
		this.player = player;
		this.level = player.level();
		this.voices = voices;
		this.at = player.getEyePosition();
		for (Voice voice : voices) {
			entities.add(new Interaction(EntityTypes.INTERACTION, level));
		}
		// Before anything is scheduled: a sound sent before its entity would be lost.
		for (int i = 0; i < entities.size(); i++) {
			Vec3 spot = spot(i);
			player.connection.send(new ClientboundAddEntityPacket(entities.get(i).getId(), entities.get(i).getUUID(), spot.x, spot.y, spot.z, 0, 0,
				EntityTypes.INTERACTION, 0, Vec3.ZERO, 0));
		}
		synchronized (this) {
			tasks.add(thread.scheduleAtFixedRate(this::follow, 50, 50, TimeUnit.MILLISECONDS));
			if (loop > 0) {
				tasks.add(thread.scheduleAtFixedRate(this::pass, 0, (long) (loop * 1e9), TimeUnit.NANOSECONDS));
			} else {
				double longest = voices.stream().mapToDouble(voice -> voice.file.seconds() / voice.pitch).max().orElse(0);
				tasks.add(thread.schedule(this::pass, 0, TimeUnit.MILLISECONDS));
				tasks.add(thread.schedule(this::stop, (long) (longest * 1000) + 2000, TimeUnit.MILLISECONDS));
			}
		}
	}

	private static double gain(Voice voice) {
		return Math.pow(10, voice.decibels / 20);
	}

	private Vec3 spot(int voice) {
		// The client ignores distance for stereo, whose level goes in the sound packet instead.
		boolean mono = voices.get(voice).file.channels() == 1;
		return at.add(0, mono ? Math.max(NEAREST, AudioFolder.RANGE * (1 - gain(voices.get(voice)))) : NEAREST, 0);
	}

	private synchronized void pass() {
		if (over) {
			return;
		}
		for (int i = 0; i < voices.size(); i++) {
			Voice voice = voices.get(i);
			SoundEvent sound = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("deepworld_audio", voice.file.id()));
			float volume = voice.file.channels() == 1 ? 1 : (float) gain(voice);
			player.connection.send(new ClientboundSoundEntityPacket(Holder.direct(sound), voice.category, entities.get(i), volume, voice.pitch, 0));
		}
	}

	private synchronized void follow() {
		Vec3 now = player.getEyePosition();
		if (over || now.distanceToSqr(at) < 1) {
			return;
		}
		at = now;
		for (int i = 0; i < voices.size(); i++) {
			player.connection.send(new ClientboundEntityPositionSyncPacket(entities.get(i).getId(), PositionPath.of(spot(i)), 0, 0, 0, false));
		}
	}

	/** The client drops its entities when it changes dimension or respawns, and the sounds on them. */
	boolean lost(ServerPlayer now) {
		return now != player || now.level() != level;
	}

	synchronized boolean over() {
		return over;
	}

	/** The client stops a sound when its entity goes. */
	synchronized void stop() {
		if (over) {
			return;
		}
		over = true;
		tasks.forEach(task -> task.cancel(false));
		player.connection.send(new ClientboundRemoveEntitiesPacket(entities.stream().mapToInt(Interaction::getId).toArray()));
	}
}
