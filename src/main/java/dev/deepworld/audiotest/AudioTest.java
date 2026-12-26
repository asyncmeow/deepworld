package dev.deepworld.audiotest;

import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * THROWAWAY: the audio listening test (step 1 of docs/audio-design.md). Never merge this to main.
 *
 * <p>Does nothing unless the server runs with DW_AUDIOTEST=&lt;folder holding pack.zip&gt; in its environment. Then
 * {@code /audiotest <scenario> [tick|thread]} plays a scenario to the first player. "tick" sends packets at the end of
 * server ticks, "thread" from a thread of our own at the exact time.
 */
public final class AudioTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("audiotest");
	private static final int PORT = 25571;
	/** Matches attenuation_distance in the pack's sounds.json: at this distance a sound is silent. */
	private static final double RANGE = 10000;

	private record Step(double ms, Runnable run) {
	}

	private static ScheduledExecutorService own;
	private static final List<Step> PENDING = new ArrayList<>();
	private static long startedAt;
	private static int lagMs;
	private static int ticks;

	private AudioTest() {
	}

	public static void register() {
		String folder = System.getenv("DW_AUDIOTEST");
		if (folder == null) {
			return;
		}
		own = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "audiotest");
			thread.setDaemon(true);
			thread.setPriority(Thread.MAX_PRIORITY);
			return thread;
		});
		CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(Commands.literal("audiotest")
			.then(Commands.argument("what", StringArgument.word())
				.executes(c -> run(c.getSource().getServer(), Path.of(folder), StringArgument.getString(c, "what"), "tick"))
				.then(Commands.argument("how", StringArgument.word())
					.executes(c -> run(c.getSource().getServer(), Path.of(folder), StringArgument.getString(c, "what"), StringArgument.getString(c, "how")))))));
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			// A pretend laggy server: one tick in 10 takes this long.
			if (lagMs > 0 && ++ticks % 10 == 0) {
				try {
					Thread.sleep(lagMs);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			while (!PENDING.isEmpty() && (System.nanoTime() - startedAt) / 1e6 >= PENDING.getFirst().ms) {
				PENDING.removeFirst().run.run();
			}
		});
		ServerLifecycleEvents.SERVER_STARTED.register(server -> serve(Path.of(folder)));
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> own.shutdownNow());
	}

	private static void serve(Path folder) {
		try {
			HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 0);
			http.createContext("/", exchange -> {
				byte[] zip = Files.readAllBytes(folder.resolve("pack.zip"));
				exchange.sendResponseHeaders(200, zip.length);
				try (var out = exchange.getResponseBody()) {
					out.write(zip);
				}
			});
			http.setExecutor(Executors.newCachedThreadPool(task -> {
				Thread thread = new Thread(task, "audiotest-http");
				thread.setDaemon(true);
				return thread;
			}));
			http.start();
			ServerLifecycleEvents.SERVER_STOPPING.register(server -> http.stop(0));
		} catch (Exception e) {
			LOGGER.error("audiotest: no pack server", e);
		}
	}

	/** A packet-only entity that carries one sound. Only this player's client knows it. */
	private static final class Fader {
		private final ServerPlayer player;
		private final Interaction entity;
		private final Vec3 ear;

		Fader(ServerPlayer player, Vec3 offset) {
			this.player = player;
			this.ear = player.getEyePosition();
			this.entity = new Interaction(EntityTypes.INTERACTION, player.level());
			entity.setPos(ear.add(offset));
			player.connection.send(new ClientboundAddEntityPacket(entity, 0, BlockPos.containing(entity.position())));
		}

		/** Straight up, so the sound stays centred. gain is the amplitude (1 = full). */
		static Vec3 above(double gain) {
			return new Vec3(0, RANGE * (1 - gain), 0);
		}

		void to(Vec3 offset) {
			entity.setPos(ear.add(offset));
			player.connection.send(ClientboundEntityPositionSyncPacket.of(entity));
		}

		void gain(double gain) {
			to(above(Math.clamp(gain, 0, 0.99)));
		}

		void play(String sound, SoundSource category) {
			LOGGER.info("play {} at {}", sound, now());
			player.connection.send(new ClientboundSoundEntityPacket(event(sound), category, entity, 1, 1, 0));
		}

		void remove() {
			player.connection.send(new ClientboundRemoveEntitiesPacket(entity.getId()));
		}
	}

	/** Wall clock in ms with decimals, to line the log up with the recording. */
	private static String now() {
		java.time.Instant now = java.time.Instant.now();
		return "%.3f".formatted(now.getEpochSecond() * 1e3 + now.getNano() / 1e6);
	}

	private static Holder<SoundEvent> event(String name) {
		return Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("audiotest", name)));
	}

	/** Collects steps, then plays them on the server tick or on our own thread. */
	private static final class Timeline {
		final List<Step> steps = new ArrayList<>();
		final String name;

		Timeline(String name) {
			this.name = name;
		}

		Timeline at(double seconds, Runnable run) {
			steps.add(new Step(seconds * 1000, run));
			return this;
		}

		Timeline note(double seconds, String text) {
			return at(seconds, () -> LOGGER.info("{} note {} at {}", name, text, now()));
		}

		/** Amplitude goes from a to b in even steps of a tick, in amplitude or (db) in decibels down to -60. */
		Timeline fade(double from, double seconds, double a, double b, boolean db, Fader... faders) {
			int count = (int) Math.round(seconds * 20);
			for (int i = 1; i <= count; i++) {
				double x = a + (b - a) * i / count;
				double gain = !db ? x : x <= 0 ? 0 : Math.pow(10, -60 * (1 - x) / 20);
				at(from + i * 0.05, () -> {
					for (Fader fader : faders) {
						fader.gain(gain);
					}
				});
			}
			return this;
		}

		void start(String how, double length, Runnable end) {
			at(length, () -> {
				end.run();
				LOGGER.info("{} {} END at {}", name, how, now());
			});
			steps.sort(Comparator.comparingDouble(Step::ms));
			LOGGER.info("{} {} START at {}", name, how, now());
			startedAt = System.nanoTime();
			if (how.equals("thread")) {
				for (Step step : steps) {
					own.schedule(() -> {
						try {
							step.run.run();
						} catch (Throwable t) {
							LOGGER.error("audiotest step", t);
						}
					}, (long) (step.ms * 1e6), TimeUnit.NANOSECONDS);
				}
			} else {
				PENDING.clear();
				PENDING.addAll(steps);
			}
		}
	}

	private static void command(MinecraftServer server, String text) {
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), text);
	}

	private static int run(MinecraftServer server, Path folder, String what, String how) {
		if (what.startsWith("lag")) {
			lagMs = Integer.parseInt(what.substring(3));
			LOGGER.info("lag {} ms", lagMs);
			return 1;
		}
		if (server.getPlayerList().getPlayers().isEmpty()) {
			LOGGER.info("no player");
			return 0;
		}
		ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
		switch (what) {
			case "world" -> {
				command(server, "execute in audiotest:flat run forceload add 0 -16 143 15");
				command(server, "gamemode creative " + player.getScoreboardName());
				command(server, "execute in audiotest:flat run tp " + player.getScoreboardName() + " 8 2 0 -90 0");
			}
			case "biomes" -> {
				String[] stripes = {"plain", "bed_one", "bed_two", "place", "music", "quiet", "holder", "listen_one", "listen_two"};
				for (int i = 0; i < stripes.length; i++) {
					command(server, "execute in audiotest:flat run fillbiome %d 0 -16 %d 31 15 audiotest:%s".formatted(i * 16, i * 16 + 15, stripes[i]));
				}
			}
			case "pack" -> {
				try {
					String sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(folder.resolve("pack.zip"))));
					player.connection.send(new ClientboundResourcePackPushPacket(UUID.randomUUID(), "http://localhost:" + PORT + "/" + sha1 + ".zip", sha1, true, Optional.empty()));
				} catch (Exception e) {
					LOGGER.error("audiotest: no pack", e);
				}
			}
			// One steady tone: 6 s in and 6 s out in even amplitude steps, the same in decibels, then two jumps.
			case "fade" -> {
				Fader f = new Fader(player, Fader.above(0));
				new Timeline("fade").at(0, () -> f.play("tone", SoundSource.MUSIC))
					.fade(2, 6, 0, 1, false, f).fade(9, 6, 1, 0, false, f)
					.fade(16, 6, 0, 1, true, f).fade(23, 6, 1, 0, true, f)
					.at(30, () -> f.gain(1)).at(31, () -> f.gain(0))
					.start(how, 33, f::remove);
			}
			// Fades that are short on purpose, to hear where the steps show.
			case "short" -> {
				Fader f = new Fader(player, Fader.above(0));
				new Timeline("short").at(0, () -> f.play("tone", SoundSource.MUSIC))
					.fade(2, 0.25, 0, 1, false, f).fade(4, 0.25, 1, 0, false, f).fade(6, 0.5, 0, 1, false, f).fade(8, 0.5, 1, 0, false, f)
					.fade(10, 1, 0, 1, false, f).fade(12, 1, 1, 0, false, f).fade(14, 2, 0, 1, false, f).fade(17, 1, 1, 0, false, f)
					.start(how, 19, f::remove);
			}
			// Two layers sent together, 12 times.
			case "layers" -> {
				Timeline t = new Timeline("layers");
				for (int i = 0; i < 12; i++) {
					t.at(i * 3.03, () -> {
						Fader a = new Fader(player, Fader.above(0.99));
						Fader b = new Fader(player, Fader.above(0.99));
						a.play("noise_a", SoundSource.MUSIC);
						b.play("noise_b", SoundSource.MUSIC);
						own.schedule(() -> {
							a.remove();
							b.remove();
						}, 2800, TimeUnit.MILLISECONDS);
					});
				}
				t.start(how, 38, () -> { });
			}
			// A 5 s loop whose file rings out for 1 s more, 10 passes, each started by the server.
			case "seam" -> {
				Fader f = new Fader(player, Fader.above(0.99));
				Timeline t = new Timeline("seam");
				for (int i = 0; i < 10; i++) {
					t.at(i * 5, () -> f.play("seam", SoundSource.MUSIC));
				}
				t.start(how, 52, f::remove);
			}
			// Two mono files on two entities, left and right of someone facing east (+x): left is north (-z).
			case "pair" -> {
				Fader l = new Fader(player, new Vec3(0, 0, -100));
				Fader r = new Fader(player, new Vec3(0, 0, 100));
				new Timeline("pair").at(0, () -> {
						l.play("noise_a_long", SoundSource.MUSIC);
						r.play("noise_b_long", SoundSource.MUSIC);
					})
					.note(5, "wider apart in front: 45 degrees")
					.at(5, () -> {
						l.to(new Vec3(70.7, 0, -70.7));
						r.to(new Vec3(70.7, 0, 70.7));
					})
					// The player turns round; the entities follow 100 ms later, as a server that waits for the turn would do.
					.at(10, () -> server.execute(() -> command(server, "execute as " + player.getScoreboardName() + " at @s run tp @s ~ ~ ~ 90 0")))
					.at(10.1, () -> {
						l.to(new Vec3(-70.7, 0, 70.7));
						r.to(new Vec3(-70.7, 0, -70.7));
					})
					.start(how, 14, () -> {
						l.remove();
						r.remove();
					});
			}
			// A steady tone for the Music slider and music_volume tests; the client or the player's position does the rest.
			case "hold" -> {
				Fader f = new Fader(player, Fader.above(0.99));
				Fader g = new Fader(player, Fader.above(0.99));
				new Timeline("hold").at(0, () -> {
					f.play("tone", SoundSource.MUSIC);
					g.play("tone_record", SoundSource.RECORDS);
				}).start(how, 38, () -> {
					f.remove();
					g.remove();
				});
			}
			case "stopmusic" -> player.connection.send(new ClientboundStopSoundPacket(null, SoundSource.MUSIC));
			// For listening: layers over a bed, moved by a pretend dive.
			case "descent" -> {
				Fader low = new Fader(player, Fader.above(0));
				Fader high = new Fader(player, Fader.above(0));
				new Timeline("descent").at(0, () -> {
						low.play("listen_low", SoundSource.MUSIC);
						high.play("listen_high", SoundSource.MUSIC);
					})
					.fade(4, 8, 0, 1, false, low).fade(16, 10, 0, 1, false, high)
					.at(30, () -> {
						low.play("listen_low", SoundSource.MUSIC);
						high.play("listen_high", SoundSource.MUSIC);
					})
					.fade(34, 8, 1, 0, false, low).fade(44, 8, 1, 0, false, high)
					.start(how, 56, () -> {
						low.remove();
						high.remove();
					});
			}
			default -> {
				LOGGER.info("unknown scenario {}", what);
				return 0;
			}
		}
		return 1;
	}
}
