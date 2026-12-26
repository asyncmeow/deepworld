package dev.deepworld.audio;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.io.ParsingException;
import com.electronwill.nightconfig.toml.TomlParser;
import dev.deepworld.audio.AudioSettings.Bed;
import dev.deepworld.audio.AudioSettings.Cue;
import dev.deepworld.audio.AudioSettings.Layer;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.AudioSettings.Volume;
import dev.deepworld.audio.AudioSettings.When;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads {@code audio.toml}, collecting every mistake with its line instead of stopping at the first. Knows nothing about the files themselves. */
final class AudioReader {
	static final double SHORTEST_FADE = 2;
	/** Leaving a scene without a fade_out: being cut off is hardly ever wanted. */
	private static final double USUAL_FADE_OUT = 4;
	private static final List<String> ZONES = List.of("faint", "strange", "alien");
	private static final List<String> PLACES = List.of("last_village", "other_hole");
	/** Not something that happens in the world: the first time a player is where the cue's when says. */
	static final String FIRST_VISIT = "first_visit";
	private static final List<String> EVENTS = List.of("engine_fires", "updraft_charge", "big_heart", FIRST_VISIT);
	/** Instead of a biome's name, for a bed. */
	private static final String OTHERS = "others";
	private static final Pattern HEADER = Pattern.compile("^\\s*(\\[\\[?)\\s*([^\\[\\]]+?)\\s*]]?\\s*(#.*)?$");
	private static final Pattern KEY = Pattern.compile("^\\s*(\"[^\"]*\"|'[^']*'|[A-Za-z0-9_-]+)\\s*=");
	private static final Pattern DB = Pattern.compile("([+-]?\\d+(?:\\.\\d+)?)\\s*dB", Pattern.CASE_INSENSITIVE);
	private static final Pattern TIME = Pattern.compile("(\\d+):([0-5]\\d(?:\\.\\d+)?)");

	private final List<AudioProblem> problems;
	private final Set<String> biomes;
	/** "scene.descent.layer#1/file" to its line; without the slash, the header's. */
	private final Map<String, Integer> lines = new HashMap<>();

	private AudioReader(List<AudioProblem> problems, Set<String> biomes) {
		this.problems = problems;
		this.biomes = biomes;
	}

	/** biomes: the names of Deep World's biomes, without the namespace. */
	static AudioSettings read(String text, Set<String> biomes, List<AudioProblem> problems) {
		AudioReader reader = new AudioReader(problems, biomes);
		AudioSettings settings = new AudioSettings();
		UnmodifiableConfig config;
		try {
			config = new TomlParser().parse(new StringReader(text));
		} catch (ParsingException | IllegalArgumentException | IllegalStateException e) {
			String said = String.valueOf(e.getMessage()).lines().findFirst().orElse("");
			problems.add(new AudioProblem(true, brokenLine(text), "can't be read from here on: " + said));
			return settings;
		}
		reader.index(text);
		Section root = reader.new Section("", config.valueMap());
		root.known("scene", "cue", "bed");
		root.children("scene").forEach((name, section) -> settings.scenes.put(name, reader.scene(name, section)));
		root.children("cue").forEach((name, section) -> settings.cues.put(name, reader.cue(name, section)));
		root.children("bed").forEach((name, section) -> settings.beds.put(name, reader.bed(name, section)));
		Map<String, String> bedOf = new HashMap<>();
		for (Bed bed : settings.beds.values()) {
			List<String> in = new ArrayList<>(bed.biomes());
			if (bed.others()) {
				in.add(OTHERS);
			}
			for (String biome : in) {
				String first = bedOf.putIfAbsent(biome, bed.name());
				if (first != null) {
					reader.error(reader.lines.getOrDefault("bed." + bed.name() + "/biome", bed.line()), "\"" + biome + "\" already has a bed, \"" + first + "\". A biome has one.");
				}
			}
		}
		List<String> names = settings.names();
		for (String name : new TreeSet<>(names)) {
			if (names.indexOf(name) != names.lastIndexOf(name)) {
				reader.error(0, "\"" + name + "\" is used twice, for different kinds of thing. Give one another name, or play couldn't tell them apart.");
			}
			if (name.equals("off")) {
				reader.error(0, "nothing can be called \"off\": play off means stop.");
			}
		}
		return settings;
	}

	// Lines (the TOML library doesn't say where things were) --------------------------------------------------

	/** The line after the longest start of the file that can be read by itself. */
	private static int brokenLine(String text) {
		String[] all = text.split("\n", -1);
		for (int count = all.length - 1; count > 0; count--) {
			try {
				new TomlParser().parse(new StringReader(String.join("\n", List.of(all).subList(0, count)) + "\n"));
				return count + 1;
			} catch (RuntimeException e) {
				// Shorter, then.
			}
		}
		return 1;
	}

	private void index(String text) {
		lines.putAll(lines(text));
	}

	/** Where each table and each of its settings is written, for messages and for {@link TomlEdit}. */
	static Map<String, Integer> lines(String text) {
		Map<String, Integer> lines = new HashMap<>();
		Map<String, Integer> counts = new HashMap<>();
		String section = "";
		int number = 0;
		for (String line : text.split("\n", -1)) {
			number++;
			Matcher header = HEADER.matcher(line);
			if (header.matches()) {
				section = header.group(2).replaceAll("\\s*\\.\\s*", ".").replaceAll("[\"']", "");
				if (header.group(1).equals("[[")) {
					section += "#" + (counts.merge(section, 1, Integer::sum) - 1);
				}
				lines.put(section, number);
				continue;
			}
			Matcher key = KEY.matcher(line);
			if (key.find()) {
				lines.putIfAbsent(section + "/" + key.group(1).replaceAll("[\"']", ""), number);
			}
		}
		return lines;
	}

	private void error(int line, String text) {
		problems.add(new AudioProblem(true, line, text));
	}

	private void warn(int line, String text) {
		problems.add(new AudioProblem(false, line, text));
	}

	// The three kinds -------------------------------------------------------------------------------------

	private Scene scene(String name, Section s) {
		s.known("when", "fade_in", "fade_out", "loop_at", "pause", "priority", "layer");
		List<Layer> layers = new ArrayList<>();
		if (s.values.get("layer") instanceof List<?> list) {
			for (int i = 0; i < list.size(); i++) {
				if (list.get(i) instanceof UnmodifiableConfig one) {
					Section layer = new Section(s.path + ".layer#" + i, one.valueMap());
					layer.known("file", "volume");
					String file = layer.file("file");
					layers.add(new Layer(file == null ? "" : file, layer.volume("volume"), layer.line("file")));
				}
			}
		} else if (s.values.containsKey("layer")) {
			error(s.line("layer"), "a layer needs two pairs of brackets: [[scene." + name + ".layer]]");
		}
		if (layers.isEmpty()) {
			error(s.line(), "scene \"" + name + "\" has no layers. Add [[scene." + name + ".layer]] with a file.");
		} else if (layers.size() > 8) {
			error(s.line(), "scene \"" + name + "\" has " + layers.size() + " layers. The game plays 8 long files at most, its own music included.");
		} else if (layers.size() > 3) {
			warn(s.line(), "scene \"" + name + "\" has " + layers.size() + " layers. The game plays 8 long files at most, so with more than 3, two scenes may not fit while one fades into the other.");
		}
		When when = s.when("when");
		if (!s.values.containsKey("when")) {
			warn(s.line(), "scene \"" + name + "\" has no when, so it only plays by name.");
		}
		double[] pause = s.pair("pause", 0, 86400);
		if (pause != null && s.values.containsKey("loop_at")) {
			warn(s.line("loop_at"), "loop_at is ignored when there's a pause: the next play starts after the file ends and the pause.");
		}
		return new Scene(name, when, s.fade("fade_in", 0), s.fade("fade_out", USUAL_FADE_OUT),
			s.values.containsKey("fade_in") || s.values.containsKey("fade_out"), s.seconds("loop_at"), pause, (int) s.number("priority", 0, -1000, 1000), layers, s.line());
	}

	private Cue cue(String name, Section s) {
		s.known("when", "on", "every", "files", "volume", "pitch", "from", "range", "duck");
		String on = s.choice("on", EVENTS);
		double[] every = s.pair("every", 0.5, 86400);
		if (!s.values.containsKey("on") && !s.values.containsKey("every")) {
			error(s.line(), "cue \"" + name + "\" never plays: give it on = \"...\" (an event) or every = [20, 90] (seconds).");
		}
		List<String> files = new ArrayList<>();
		for (String file : s.strings("files")) {
			String clean = s.clean("files", file);
			if (clean != null) {
				files.add(clean);
			}
		}
		if (files.isEmpty() && !s.values.containsKey("files")) {
			error(s.line(), "cue \"" + name + "\" has no files: files = [\"cues/...\"]");
		}
		boolean fromEvent = false;
		double[] distance = null;
		Object from = s.values.get("from");
		if (from instanceof UnmodifiableConfig table) {
			Section inner = new Section(s.path + "/from", table.valueMap(), s.line("from"));
			inner.known("distance");
			distance = inner.pair("distance", 0, 1000);
		} else if ("event".equals(from)) {
			fromEvent = true;
			if (!s.values.containsKey("on")) {
				error(s.line("from"), "from = \"event\" needs an event: on = \"...\"");
			}
		} else if (from != null) {
			error(s.line("from"), "from is either \"event\" or { distance = [6, 14] }.");
		}
		double duck = 0;
		double duckFor = 0;
		if (s.values.get("duck") instanceof UnmodifiableConfig table) {
			Section inner = new Section(s.path + "/duck", table.valueMap(), s.line("duck"));
			inner.known("scenes", "for");
			duck = inner.decibels("scenes", inner.values.get("scenes"));
			duckFor = inner.number("for", 0, 0, 3600);
		} else if (s.values.containsKey("duck")) {
			error(s.line("duck"), "duck looks like { scenes = \"-12 dB\", for = 8 }.");
		}
		if (FIRST_VISIT.equals(on)) {
			if (!s.values.containsKey("when")) {
				error(s.line("on"), "on = \"first_visit\" needs a when: the place, biome or depth someone reaches for the first time.");
			}
			if (fromEvent) {
				error(s.line("from"), "a first visit doesn't happen anywhere in particular. Leave from out, or use { distance = [6, 14] }.");
			}
		}
		// Twice as far as it can be, so it's still half as loud there.
		double range = s.number("range", distance != null ? Math.max(16, distance[1] * 2) : 64, 1, 1000);
		if (distance != null && distance[1] >= range) {
			warn(s.line("range"), "cue \"" + name + "\" can play " + text(distance[1]) + " blocks away, but is silent from " + text(range) + " (range).");
		}
		double[] pitch = s.pair("pitch", 0.5, 2);
		double volume = s.values.containsKey("volume") ? s.decibels("volume", s.values.get("volume")) : 0;
		return new Cue(name, s.when("when"), on, every, files, volume, pitch, fromEvent, distance, range, duck, duckFor, s.line());
	}

	private Bed bed(String name, Section s) {
		s.known("biome", "file", "volume");
		boolean others = s.strings("biome").contains(OTHERS);
		List<String> in = s.biomes("biome", OTHERS);
		if (!s.values.containsKey("biome")) {
			error(s.line(), "bed \"" + name + "\" needs a biome.");
		}
		String file = s.file("file");
		double volume = s.values.containsKey("volume") ? s.decibels("volume", s.values.get("volume")) : 0;
		return new Bed(name, in, others, volume, file == null ? "" : file, s.line("file"));
	}

	// Values ----------------------------------------------------------------------------------------------

	/** One table of the file, with its values and where it is. */
	private final class Section {
		final String path;
		final Map<String, Object> values;
		/** For a table written inside a line: that line, for everything in it. */
		final int within;

		Section(String path, Map<String, Object> values) {
			this(path, values, 0);
		}

		Section(String path, Map<String, Object> values, int within) {
			this.path = path;
			this.values = values;
			this.within = within;
		}

		int line() {
			return within > 0 ? within : lines.getOrDefault(path, 0);
		}

		int line(String key) {
			return within > 0 ? within : lines.getOrDefault(path + "/" + key, line());
		}

		void known(String... keys) {
			for (String key : values.keySet()) {
				if (!List.of(keys).contains(key)) {
					int line = lines.getOrDefault(path + "/" + key, lines.getOrDefault(path.isEmpty() ? key : path + "." + key, line()));
					if (line == 0) {
						line = lines.entrySet().stream().filter(e -> e.getKey().startsWith(key + ".")).mapToInt(Map.Entry::getValue).min().orElse(0);
					}
					error(line, "\"" + key + "\" isn't a setting" + (path.isEmpty() ? "" : " here") + "." + suggest(key, List.of(keys)));
				}
			}
		}

		Map<String, Section> children(String key) {
			Map<String, Section> out = new java.util.LinkedHashMap<>();
			if (values.get(key) instanceof UnmodifiableConfig table) {
				table.valueMap().forEach((name, value) -> {
					if (value instanceof UnmodifiableConfig one) {
						out.put(name, new Section(key + "." + name, one.valueMap()));
					} else {
						error(lines.getOrDefault(key + "/" + name, 0), "write [" + key + "." + name + "] on a line of its own, with its settings under it.");
					}
				});
			} else if (values.containsKey(key)) {
				error(line(key), "a " + key + " needs a name: [" + key + ".some_name]");
			}
			return out;
		}

		String string(String key) {
			Object value = values.get(key);
			if (value == null || value instanceof String) {
				return (String) value;
			}
			error(line(key), key + " needs text in quotes.");
			return null;
		}

		/** One text or a list of them. */
		List<String> strings(String key) {
			Object value = values.get(key);
			if (value instanceof String one) {
				return List.of(one);
			}
			if (value instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(String.class::isInstance)) {
				return list.stream().map(String.class::cast).toList();
			}
			if (value != null) {
				error(line(key), key + " needs text in quotes, or a list like [\"one\", \"two\"].");
			}
			return List.of();
		}

		String choice(String key, List<String> from) {
			String value = string(key);
			if (value != null && !from.contains(value)) {
				error(line(key), "there's no " + (key.equals("on") ? "event" : key) + " \"" + value + "\"." + suggest(value, from) + " There are: " + String.join(", ", from) + ".");
				return null;
			}
			return value;
		}

		/** except: names that may be there without being a biome; they're left out. */
		List<String> biomes(String key, String... except) {
			List<String> found = strings(key).stream().filter(name -> !List.of(except).contains(name)).toList();
			for (String biome : found) {
				if (!biomes.contains(biome)) {
					error(line(key), "there's no deep biome \"" + biome + "\"." + suggest(biome, biomes));
				}
			}
			return found;
		}

		double number(String key, double fallback, double least, double most) {
			Object value = values.get(key);
			if (value == null) {
				return fallback;
			}
			if (value instanceof Number number && number.doubleValue() >= least && number.doubleValue() <= most) {
				return number.doubleValue();
			}
			error(line(key), key + " needs a number from " + text(least) + " to " + text(most) + ".");
			return fallback;
		}

		/** Two numbers, the first no bigger than the second; or null. */
		double[] pair(String key, double least, double most) {
			double[] pair = twoNumbers(key);
			if (pair != null && (pair[0] < least || pair[1] > most || pair[0] > pair[1])) {
				error(line(key), key + " needs the smaller number first, both from " + text(least) + " to " + text(most) + ".");
				return null;
			}
			return pair;
		}

		double[] twoNumbers(String key) {
			Object value = values.get(key);
			if (value == null) {
				return null;
			}
			if (value instanceof List<?> list && list.size() == 2 && list.get(0) instanceof Number a && list.get(1) instanceof Number b) {
				return new double[] {a.doubleValue(), b.doubleValue()};
			}
			error(line(key), key + " needs two numbers, like [1, 2].");
			return null;
		}

		/** Seconds, or minutes and seconds in quotes ("2:00"). */
		double seconds(String key) {
			Object value = values.get(key);
			if (value == null) {
				return 0;
			}
			if (value instanceof Number number && number.doubleValue() > 0) {
				return number.doubleValue();
			}
			if (value instanceof String string) {
				Matcher time = TIME.matcher(string.strip());
				if (time.matches()) {
					double seconds = Integer.parseInt(time.group(1)) * 60 + Double.parseDouble(time.group(2));
					if (seconds > 0) {
						return seconds;
					}
				}
			}
			error(line(key), key + " needs seconds (120) or minutes and seconds in quotes (\"2:00\").");
			return 0;
		}

		double fade(String key, double usual) {
			double fade = number(key, usual, 0, 600);
			if (fade > 0 && fade < SHORTEST_FADE) {
				warn(line(key), key + " is under 2 seconds, which can be heard as steps. Make it 2 or more, or fade inside the audio file.");
			}
			return fade;
		}

		When when(String key) {
			Object value = values.get(key);
			if (!(value instanceof UnmodifiableConfig table)) {
				if (value != null) {
					error(line(key), "when looks like { depth = [-64, -500] } or { biome = \"lattice\" }.");
				}
				return new When(null, List.of(), null, null);
			}
			Section inner = new Section(path + "/" + key, table.valueMap(), line(key));
			inner.known("depth", "biome", "zone", "place");
			double[] depth = inner.twoNumbers("depth");
			if (depth != null) {
				depth = new double[] {Math.max(depth[0], depth[1]), Math.min(depth[0], depth[1])};
				if (depth[0] > -64 || depth[1] < -2032 || depth[0] == depth[1]) {
					error(line(key), "depth goes from -64 (the top of the deep world) to -2032 (its floor).");
				}
			}
			return new When(depth, inner.biomes("biome"), inner.choice("zone", ZONES), inner.choice("place", PLACES));
		}

		String file(String key) {
			String file = string(key);
			if (file == null) {
				if (!values.containsKey(key)) {
					error(line(), "file is missing.");
				}
				return null;
			}
			return clean(key, file);
		}

		/** The path as it's used everywhere else: forward slashes, inside the audio folder. */
		String clean(String key, String file) {
			String clean = file.strip().replace('\\', '/');
			if (clean.isEmpty() || clean.startsWith("/") || clean.contains(":") || List.of(clean.split("/")).contains("..")) {
				error(line(key), "\"" + file + "\" isn't inside the audio folder. Write it from there, like \"music/name.wav\".");
				return null;
			}
			return clean;
		}

		double decibels(String key, Object value) {
			if (value instanceof String string) {
				if (string.strip().equalsIgnoreCase("silent")) {
					return Double.NEGATIVE_INFINITY;
				}
				Matcher db = DB.matcher(string.strip());
				if (db.matches()) {
					double level = Double.parseDouble(db.group(1));
					if (level <= 0) {
						return level;
					}
					error(line(key), "\"" + string + "\" is louder than the file, which the game can't do. 0 dB is the most: make the file louder.");
					return 0;
				}
			}
			error(line(key), key + " needs a level in quotes, like \"-6 dB\" or \"silent\".");
			return 0;
		}

		Volume volume(String key) {
			Object value = values.get(key);
			if (value == null) {
				return new Volume(0, List.of());
			}
			if (!(value instanceof UnmodifiableConfig table)) {
				return new Volume(decibels(key, value), List.of());
			}
			List<double[]> points = new ArrayList<>();
			table.valueMap().forEach((at, level) -> {
				if (at.matches("at_-\\d{1,4}")) {
					double y = Double.parseDouble(at.substring(3));
					if (y > -64 || y < -2032) {
						error(line(key), at + ": depths go from -64 to -2032.");
					}
					points.add(new double[] {y, decibels(key, level)});
				} else {
					error(line(key), "\"" + at + "\" isn't a depth. Write it like at_-150 = \"-6 dB\".");
				}
			});
			if (points.size() < 2) {
				error(line(key), "a volume that follows depth needs at least two depths.");
				return new Volume(0, List.of());
			}
			points.sort(Comparator.comparingDouble(point -> -point[0]));
			return new Volume(0, points);
		}
	}

	private static String text(double number) {
		return dev.deepworld.world.DeepConfig.text(number);
	}

	/** " Did you mean ...?", or nothing if nothing is close. */
	static String suggest(String typed, Collection<String> from) {
		String best = null;
		int least = Math.max(2, typed.length() / 3) + 1;
		for (String one : from) {
			int distance = distance(typed.toLowerCase(java.util.Locale.ROOT), one.toLowerCase(java.util.Locale.ROOT));
			if (distance < least) {
				least = distance;
				best = one;
			}
		}
		return best == null ? "" : " Did you mean \"" + best + "\"?";
	}

	private static int distance(String a, String b) {
		int[] row = new int[b.length() + 1];
		for (int j = 0; j < row.length; j++) {
			row[j] = j;
		}
		for (int i = 1; i <= a.length(); i++) {
			int corner = row[0];
			row[0] = i;
			for (int j = 1; j < row.length; j++) {
				int above = row[j];
				row[j] = Math.min(Math.min(row[j], row[j - 1]) + 1, corner + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
				corner = above;
			}
		}
		return row[b.length()];
	}
}
