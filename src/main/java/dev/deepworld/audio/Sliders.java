package dev.deepworld.audio;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.deepworld.DeepWorld;
import dev.deepworld.audio.AudioFiles.Ready;
import dev.deepworld.audio.AudioSettings.Layer;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.AudioSettings.Volume;
import dev.deepworld.world.DeepConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * A page with sliders for {@code audio.toml}, served only once someone asks for it ({@code /deepworld audio sliders}). What they move
 * is heard at once, by them alone; saving writes the file and uses it.
 *
 * <p>It listens on this computer only, unless {@code audio_sliders_address} says otherwise. Every request about the audio needs the key
 * from the link, in a header, so no other web page can make one; the key stands for the player who asked.
 */
final class Sliders {
	private static final int MOST_BYTES = 64 * 1024;
	private static final Map<String, UUID> KEYS = new ConcurrentHashMap<>();
	/** What each kind of table lets the page change. */
	private static final Map<String, List<String>> CHANGEABLE = Map.of(
		"layer", List.of("volume"),
		"scene", List.of("fade_in", "fade_out", "loop_at", "pause", "priority"),
		"cue", List.of("volume", "every", "pitch", "range"),
		"bed", List.of("volume"));
	private static HttpServer http;
	private static ExecutorService threads;
	private static MinecraftServer server;
	private static String base;

	/** A request that can't be done, with what to tell the person. */
	private static final class Refused extends RuntimeException {
		Refused(String message) {
			super(message);
		}
	}

	private Sliders() {
	}

	/** The link for this player. */
	static String open(ServerPlayer player) throws IOException {
		if (http == null) {
			start(player.level().getServer());
		}
		byte[] bytes = new byte[16];
		new SecureRandom().nextBytes(bytes);
		String key = HexFormat.of().formatHex(bytes);
		KEYS.values().removeIf(player.getUUID()::equals);
		KEYS.put(key, player.getUUID());
		// After the #, so browsers don't send it anywhere by themselves.
		return base + "/#" + key;
	}

	private static void start(MinecraftServer on) throws IOException {
		Properties config = DeepConfig.load();
		String address = config.getProperty("audio_sliders_address", "").strip();
		int port = (int) DeepConfig.number(config, "audio_sliders_port", on.getPort() + 3, 1, 65535);
		InetAddress where = address.isEmpty() ? InetAddress.getLoopbackAddress() : InetAddress.getByName(address);
		http = HttpServer.create(new InetSocketAddress(where, port), 0);
		threads = Executors.newVirtualThreadPerTaskExecutor();
		http.setExecutor(threads);
		http.createContext("/", Sliders::handle);
		http.start();
		server = on;
		String host = address.isEmpty() ? "localhost" : address.contains(":") ? "[" + address + "]" : address;
		base = "http://" + host + ":" + port;
	}

	static void stop() {
		if (http != null) {
			http.stop(0);
			threads.shutdownNow();
			http = null;
		}
		KEYS.clear();
	}

	// Requests --------------------------------------------------------------------------------------------

	private static void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			String path = exchange.getRequestURI().getPath();
			if (path.equals("/")) {
				try (var page = Sliders.class.getResourceAsStream("/deepworld_audio/sliders.html")) {
					answer(exchange, 200, "text/html; charset=utf-8", page.readAllBytes());
				}
				return;
			}
			String key = exchange.getRequestHeaders().getFirst("X-Deepworld-Key");
			UUID player = key == null ? null : KEYS.get(key);
			if (player == null) {
				json(exchange, 403, problem("This link is out of date. Run /deepworld audio sliders again for a new one."));
				return;
			}
			if (!exchange.getRequestMethod().equals("POST")) {
				json(exchange, 405, problem("POST only"));
				return;
			}
			try {
				byte[] body = exchange.getRequestBody().readNBytes(MOST_BYTES + 1);
				if (body.length > MOST_BYTES) {
					throw new Refused("Too much at once.");
				}
				JsonObject asked = body.length == 0 ? new JsonObject() : JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
				json(exchange, 200, switch (path) {
					case "/state" -> onServer(player, Sliders::state);
					case "/now" -> onServer(player, Sliders::now);
					case "/do" -> onServer(player, who -> act(who, asked));
					case "/save" -> save(asked);
					default -> throw new Refused("There's no " + path);
				});
			} catch (Refused e) {
				json(exchange, 400, problem(e.getMessage()));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (Exception e) {
				Throwable cause = e.getCause() == null ? e : e.getCause();
				if (cause instanceof Refused) {
					json(exchange, 400, problem(cause.getMessage()));
				} else {
					DeepWorld.LOGGER.warn("Deep World: the audio sliders page asked for something that failed", e);
					json(exchange, 500, problem("That failed; the server's log says why."));
				}
			}
		}
	}

	private static JsonObject onServer(UUID id, Function<ServerPlayer, JsonObject> what) throws Exception {
		return server.submit(() -> {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null) {
				throw new Refused("You're not on the server. Join it, and this page carries on.");
			}
			if (!server.getPlayerList().isOp(player.nameAndId())) {
				throw new Refused("You're not an operator any more.");
			}
			return what.apply(player);
		}).get(20, TimeUnit.SECONDS);
	}

	private static JsonObject problem(String text) {
		JsonObject json = new JsonObject();
		json.addProperty("problem", text);
		return json;
	}

	private static void json(HttpExchange exchange, int status, JsonObject json) throws IOException {
		answer(exchange, status, "application/json; charset=utf-8", json.toString().getBytes(StandardCharsets.UTF_8));
	}

	private static void answer(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
		var headers = exchange.getResponseHeaders();
		headers.add("Content-Type", type);
		headers.add("Cache-Control", "no-store");
		headers.add("X-Content-Type-Options", "nosniff");
		headers.add("Referrer-Policy", "no-referrer");
		headers.add("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
		exchange.sendResponseHeaders(status, body.length);
		exchange.getResponseBody().write(body);
	}

	// What there is ---------------------------------------------------------------------------------------

	private static AudioFolder inUse() {
		AudioFolder folder = DeepAudio.inUse();
		if (folder == null) {
			throw new Refused("No audio is in use yet. Run /deepworld audio reload in the game and see what it says.");
		}
		return folder;
	}

	private static JsonObject state(ServerPlayer player) {
		AudioFolder folder = inUse();
		AudioSettings settings = folder.settings();
		JsonObject json = new JsonObject();
		JsonArray scenes = new JsonArray();
		for (Scene scene : settings.scenes.values()) {
			JsonObject one = new JsonObject();
			one.addProperty("name", scene.name());
			one.addProperty("when", describe(scene.when()));
			one.addProperty("fade_in", scene.fadeIn());
			one.addProperty("fade_out", scene.fadeOut());
			one.addProperty("priority", scene.priority());
			if (scene.pause() != null) {
				one.add("pause", numbers(scene.pause()));
			} else if (scene.loopAt() > 0) {
				one.addProperty("loop_at", scene.loopAt());
			}
			JsonArray layers = new JsonArray();
			for (int i = 0; i < scene.layers().size(); i++) {
				Layer layer = scene.layers().get(i);
				Ready file = folder.files().get(layer.file());
				JsonObject part = new JsonObject();
				part.addProperty("key", Mix.key(scene.name(), i));
				part.addProperty("file", layer.file());
				part.addProperty("seconds", file.seconds());
				part.addProperty("stereo", file.channels() == 2);
				part.add("volume", volume(layer.volume()));
				layers.add(part);
			}
			one.add("layers", layers);
			scenes.add(one);
		}
		json.add("scenes", scenes);
		JsonArray cues = new JsonArray();
		settings.cues.values().forEach(cue -> {
			JsonObject one = new JsonObject();
			one.addProperty("name", cue.name());
			one.addProperty("when", (cue.on() == null ? "" : cue.on() + " ") + describe(cue.when()));
			one.addProperty("files", String.join(", ", cue.files()));
			one.add("volume", volume(new Volume(cue.volume(), List.of())));
			one.addProperty("range", cue.range());
			one.addProperty("placed", cue.placed() || cue.on() != null);
			if (cue.every() != null) {
				one.add("every", numbers(cue.every()));
			}
			one.add("pitch", numbers(cue.pitch() == null ? new double[] {1, 1} : cue.pitch()));
			cues.add(one);
		});
		json.add("cues", cues);
		JsonArray beds = new JsonArray();
		settings.beds.values().forEach(bed -> {
			JsonObject one = new JsonObject();
			one.addProperty("name", bed.name());
			List<String> in = new ArrayList<>(bed.biomes());
			if (bed.others()) {
				in.add("others");
			}
			one.addProperty("when", String.join(", ", in));
			one.addProperty("files", bed.file());
			one.add("volume", volume(new Volume(bed.volume(), List.of())));
			beds.add(one);
		});
		json.add("beds", beds);
		return json;
	}

	private static String describe(AudioSettings.When when) {
		List<String> parts = new ArrayList<>();
		if (when.place() != null) {
			parts.add("in " + when.place());
		}
		if (!when.biomes().isEmpty()) {
			parts.add(String.join(", ", when.biomes()));
		}
		if (when.zone() != null) {
			parts.add(when.zone());
		}
		if (when.depth() != null) {
			parts.add("Y " + DeepConfig.text(when.depth()[0]) + " to " + DeepConfig.text(when.depth()[1]));
		}
		return String.join(", ", parts);
	}

	private static JsonArray numbers(double[] values) {
		JsonArray array = new JsonArray();
		for (double value : values) {
			array.add(value);
		}
		return array;
	}

	/** A number of dB, "silent", or [[depth, one of those], ...]. */
	private static JsonElement volume(Volume volume) {
		if (!volume.changes()) {
			return level(volume.fixed());
		}
		JsonArray points = new JsonArray();
		for (double[] point : volume.points()) {
			JsonArray one = new JsonArray();
			one.add(point[0]);
			one.add(level(point[1]));
			points.add(one);
		}
		return points;
	}

	private static JsonElement level(double decibels) {
		return Double.isInfinite(decibels) ? new com.google.gson.JsonPrimitive("silent") : new com.google.gson.JsonPrimitive(decibels);
	}

	private static JsonObject now(ServerPlayer player) {
		Listener listener = DeepAudio.of(player);
		JsonObject json = new JsonObject();
		json.addProperty("hears", DeepAudio.canHear(player));
		json.addProperty("y", listener.y());
		json.addProperty("pretends", listener.pretends());
		json.addProperty("playing", listener.playing());
		JsonObject levels = new JsonObject();
		listener.levels().forEach(levels::addProperty);
		json.add("levels", levels);
		json.add("solo", strings(listener.mix().solo()));
		json.add("muted", strings(listener.mix().muted()));
		return json;
	}

	private static JsonArray strings(Iterable<String> values) {
		JsonArray array = new JsonArray();
		values.forEach(array::add);
		return array;
	}

	// What it does ----------------------------------------------------------------------------------------

	private static JsonObject act(ServerPlayer player, JsonObject asked) {
		inUse();
		Listener listener = DeepAudio.of(player);
		String problem = null;
		switch (text(asked, "what")) {
			case "play" -> problem = DeepAudio.play(player, text(asked, "name"));
			case "off" -> DeepAudio.normal(player);
			case "stop" -> DeepAudio.silence(player);
			case "depth" -> problem = DeepAudio.depth(player, (int) Math.clamp(number(asked.get("y")), -2032, -65));
			case "nodepth" -> DeepAudio.noDepth(player);
			case "solo" -> listener.mix(listener.mix().withSolo(List.of(text(asked, "key")), asked.get("on").getAsBoolean()));
			case "mute" -> listener.mix(listener.mix().withMuted(List.of(text(asked, "key")), asked.get("on").getAsBoolean()));
			case "try" -> listener.mix(listener.mix().withVolume(List.of(text(asked, "key")), parseVolume(asked.get("volume"))));
			case "untry" -> listener.mix(listener.mix().withoutVolumes());
			default -> throw new Refused("That isn't something the page can do.");
		}
		if (problem != null) {
			throw new Refused(problem);
		}
		return now(player);
	}

	private static String text(JsonObject json, String key) {
		if (json.get(key) == null || !json.get(key).isJsonPrimitive()) {
			throw new Refused(key + " is missing.");
		}
		return json.get(key).getAsString();
	}

	private static double number(JsonElement json) {
		try {
			double number = json.getAsDouble();
			if (Double.isFinite(number)) {
				// Sliders give numbers like 0.30000000000000004.
				return Math.round(number * 100) / 100.0;
			}
		} catch (RuntimeException e) {
			// Refused, then.
		}
		throw new Refused("A number is needed.");
	}

	private static double parseLevel(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsString().equals("silent")) {
			return Double.NEGATIVE_INFINITY;
		}
		return Math.min(0, number(json));
	}

	private static Volume parseVolume(JsonElement json) {
		if (json == null || !json.isJsonArray()) {
			return new Volume(parseLevel(json), List.of());
		}
		List<double[]> points = new ArrayList<>();
		for (JsonElement one : json.getAsJsonArray()) {
			points.add(new double[] {number(one.getAsJsonArray().get(0)), parseLevel(one.getAsJsonArray().get(1))});
		}
		if (points.size() < 2) {
			throw new Refused("A volume that follows depth needs at least two depths.");
		}
		points.sort(java.util.Comparator.comparingDouble(point -> -point[0]));
		return new Volume(0, points);
	}

	/** As audio.toml has it. */
	static String write(Volume volume) {
		if (!volume.changes()) {
			return writeLevel(volume.fixed());
		}
		List<String> points = new ArrayList<>();
		for (double[] point : volume.points()) {
			points.add("at_" + DeepConfig.text(Math.rint(point[0])) + " = " + writeLevel(point[1]));
		}
		return "{ " + String.join(", ", points) + " }";
	}

	private static String writeLevel(double decibels) {
		return Double.isInfinite(decibels) ? "\"silent\"" : "\"" + DeepConfig.text(decibels) + " dB\"";
	}

	/** changes: [{table, key, value}], table as in TomlEdit. */
	private static synchronized JsonObject save(JsonObject asked) throws Exception {
		Path file = DeepAudio.folder().resolve("audio.toml");
		String text = Files.readString(file);
		if (asked.get("changes") == null || !asked.get("changes").isJsonArray()) {
			throw new Refused("changes is missing.");
		}
		for (JsonElement one : asked.getAsJsonArray("changes")) {
			JsonObject change = one.getAsJsonObject();
			String table = text(change, "table");
			String key = text(change, "key");
			String kind = table.matches("scene\\..+\\.layer#\\d+") ? "layer" : table.contains(".") ? table.substring(0, table.indexOf('.')) : "";
			if (!CHANGEABLE.getOrDefault(kind, List.of()).contains(key)) {
				throw new Refused("The page can't change " + key + " of " + table + ".");
			}
			JsonElement value = change.get("value");
			String written;
			if (key.equals("volume")) {
				written = write(parseVolume(value));
			} else if (value != null && value.isJsonArray() && value.getAsJsonArray().size() == 2) {
				written = "[" + DeepConfig.text(number(value.getAsJsonArray().get(0))) + ", " + DeepConfig.text(number(value.getAsJsonArray().get(1))) + "]";
			} else {
				written = DeepConfig.text(number(value));
			}
			try {
				text = TomlEdit.set(text, table, key, written);
			} catch (IllegalArgumentException e) {
				throw new Refused(e.getMessage());
			}
		}
		List<AudioProblem> problems = new ArrayList<>();
		AudioReader.read(text, DeepAudio.biomes(server), problems);
		List<String> mistakes = problems.stream().filter(AudioProblem::error).map(AudioProblem::toString).toList();
		if (!mistakes.isEmpty()) {
			throw new Refused("Not saved. " + String.join(" ", mistakes));
		}
		Path part = file.resolveSibling(".audio.toml.part");
		Files.writeString(part, text);
		Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);

		CompletableFuture<JsonObject> done = new CompletableFuture<>();
		server.execute(() -> DeepAudio.load(server, true, said -> DeepWorld.LOGGER.info("Deep World audio: {}", said.getString()), folder -> {
			JsonObject json = new JsonObject();
			json.addProperty("saved", true);
			json.add("problems", strings(folder == null ? List.of("Saved, but the folder couldn't be read: see the server's log.") : folder.problems().stream().map(AudioProblem::toString).toList()));
			if (folder != null && folder.ok()) {
				// The file has them now.
				KEYS.values().forEach(id -> {
					ServerPlayer player = server.getPlayerList().getPlayer(id);
					if (player != null) {
						DeepAudio.of(player).mix(DeepAudio.of(player).mix().withoutVolumes());
					}
				});
			}
			done.complete(json);
		}));
		return done.get(2, TimeUnit.MINUTES);
	}

	/** The link as something to click. */
	static Component link(String url) {
		return Component.literal(url).withStyle(style -> style.withUnderlined(true).withColor(net.minecraft.ChatFormatting.AQUA)
			.withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create(url))));
	}
}
