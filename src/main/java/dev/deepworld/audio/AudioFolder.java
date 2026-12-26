package dev.deepworld.audio;

import dev.deepworld.audio.AudioFiles.Ready;
import dev.deepworld.audio.AudioSettings.Layer;
import dev.deepworld.audio.AudioSettings.Scene;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** One reading of {@code config/deepworld/audio/}: the settings, the files and everything wrong with them. Slow: never on the server thread. */
record AudioFolder(AudioSettings settings, Map<String, Ready> files, List<AudioProblem> problems) {
	/** The client refuses bigger packs. */
	private static final long BIGGEST_PACK = 250L * 1024 * 1024;
	/** How far away a mono sound is silent. Large, so the player's own movement doesn't change how loud it is (docs/audio-design.md). */
	static final int RANGE = 10000;
	/** Seconds. */
	private static final double LONG_CUE = 15;
	static final String NAMESPACE = "deepworld_audio";
	/** For BiomeSounds: ten minutes of nothing. */
	static final String SILENCE = "silence";

	/** Whether any scene starts by itself. */
	boolean hasScenes() {
		return settings.scenes.values().stream().anyMatch(SceneChooser::startsItself);
	}

	/** Whether players would hear anything without a command. */
	boolean hasAnything() {
		return hasScenes() || !settings.cues.isEmpty() || !settings.beds.isEmpty();
	}

	/** The name of a bed's sound event. Clients are told it with the biomes, before they have the pack, so it gives nothing away. */
	static String eventFor(AudioSettings.Bed bed) {
		return "b" + AudioFiles.hash(bed.name().getBytes(StandardCharsets.UTF_8)).substring(0, 12);
	}

	/** Each file of a cue has a sound event with that cue's range. */
	static String eventFor(AudioSettings.Cue cue, String file) {
		return "c" + AudioFiles.hash((cue.name() + "\n" + file).getBytes(StandardCharsets.UTF_8)).substring(0, 12);
	}

	boolean ok() {
		return problems.stream().noneMatch(AudioProblem::error);
	}

	static AudioFolder read(Path folder, Set<String> biomes) throws IOException, InterruptedException {
		List<AudioProblem> problems = new ArrayList<>();
		Path toml = folder.resolve("audio.toml");
		AudioSettings settings = Files.exists(toml) ? AudioReader.read(Files.readString(toml), biomes, problems) : new AudioSettings();
		if (!Files.exists(toml)) {
			problems.add(new AudioProblem(true, 0, "there's no audio.toml in " + folder + "."));
		}
		Map<String, Path> found = AudioFiles.list(folder);
		Map<String, Integer> named = settings.files();
		Map<String, Ready> ready = new TreeMap<>();
		for (Map.Entry<String, Path> file : found.entrySet()) {
			Integer line = named.get(file.getKey());
			try {
				ready.put(file.getKey(), AudioFiles.ready(folder, file.getKey(), file.getValue()));
			} catch (AudioFiles.BadFile e) {
				// Only wrong if something wants to play it.
				problems.add(new AudioProblem(line != null, line == null ? 0 : line, e.getMessage()));
			}
		}
		named.forEach((name, line) -> {
			if (!name.isEmpty() && !found.containsKey(name)) {
				problems.add(new AudioProblem(true, line, "no file \"" + name + "\"." + AudioReader.suggest(name, found.keySet())));
			}
		});
		List<String> unused = ready.keySet().stream().filter(name -> !named.containsKey(name)).toList();
		// With mistakes in the file, half of it may only look unused.
		if (!unused.isEmpty() && problems.stream().noneMatch(AudioProblem::error)) {
			problems.add(new AudioProblem(false, 0, "not used in audio.toml (you can still play them by name): " + String.join(", ", unused)));
		}
		for (Scene scene : settings.scenes.values()) {
			checkScene(scene, ready, problems);
		}
		settings.beds.values().forEach(bed -> {
			Ready file = ready.get(bed.file());
			if (file != null && file.channels() == 1) {
				problems.add(new AudioProblem(false, bed.line(), bed.file() + " is mono. It works, but a bed can be stereo."));
			}
		});
		for (AudioSettings.Cue cue : settings.cues.values()) {
			for (String name : cue.files()) {
				Ready file = ready.get(name);
				if (file != null && file.channels() == 2 && cue.placed()) {
					problems.add(new AudioProblem(false, cue.line(), name + " is stereo, so it can't come from a direction or get quieter further away. Export it in mono."));
				}
			}
		}
		return new AudioFolder(settings, ready, problems);
	}

	private static void checkScene(Scene scene, Map<String, Ready> ready, List<AudioProblem> problems) throws IOException, InterruptedException {
		List<Ready> files = new ArrayList<>();
		for (Layer layer : scene.layers()) {
			Ready file = ready.get(layer.file());
			if (file == null) {
				continue;
			}
			files.add(file);
			if (file.channels() == 2 && layer.volume().changes()) {
				problems.add(new AudioProblem(true, layer.line(), layer.file()
					+ " is stereo, but its layer changes volume, which only works in mono. Export it in mono or keep the volume fixed."));
			} else if (file.channels() == 2 && scene.asksToFade()) {
				problems.add(new AudioProblem(false, layer.line(), layer.file() + " is stereo, so it can't fade: it starts and stops at once. Export it in mono if it should fade."));
			}
			if (scene.loopAt() > 0 && scene.pause() == null) {
				if (scene.loopAt() > file.seconds() + 0.05) {
					problems.add(new AudioProblem(false, layer.line(), layer.file() + " is " + time(file.seconds()) + " long, so it's silent until loop_at, " + time(scene.loopAt()) + "."));
				} else if (file.seconds() > scene.loopAt() * 2) {
					problems.add(new AudioProblem(false, layer.line(), layer.file() + " is " + time(file.seconds()) + " long, more than twice loop_at (" + time(scene.loopAt())
						+ "), so three or more passes play at once."));
				} else {
					double louder = AudioFiles.louderAtSeam(file, scene.loopAt());
					if (louder > 2) {
						problems.add(new AudioProblem(false, layer.line(), String.format(Locale.ROOT, "%s gets about %.0f dB louder where it loops, because what comes after %s plays over the start. "
							+ "Fade the start in over the same %s as the end fades out.", layer.file(), louder, time(scene.loopAt()), time(file.seconds() - scene.loopAt()))));
					}
				}
			}
		}
		if (scene.loopAt() == 0 && scene.pause() == null && files.size() > 1) {
			Ready shortest = files.stream().min(java.util.Comparator.comparingDouble(Ready::seconds)).orElseThrow();
			Ready longest = files.stream().max(java.util.Comparator.comparingDouble(Ready::seconds)).orElseThrow();
			if (longest.seconds() - shortest.seconds() > 0.05) {
				problems.add(new AudioProblem(false, scene.line(), scene.name() + ": layers are " + time(shortest.seconds()) + " and " + time(longest.seconds())
					+ " long. They start together, so the shorter one is silent at the end of each pass; set loop_at to choose where the next pass starts."));
			}
		}
	}

	/** "2:04", or "0:07.5" when the tenths matter. */
	static String time(double seconds) {
		long tenths = Math.round(seconds * 10);
		String text = tenths / 600 + ":" + String.format(Locale.ROOT, "%02d", tenths / 10 % 60);
		return tenths % 10 == 0 ? text : text + "." + tenths % 10;
	}

	/** The resource pack with every file that can be played. The same files always give the same bytes. */
	Path buildPack(Path folder) throws IOException {
		Path part = AudioFiles.cache(folder).resolve("pack.part");
		StringBuilder sounds = new StringBuilder("{");
		try (ZipOutputStream zip = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(part)))) {
			for (Ready file : files.values()) {
				add(zip, "assets/deepworld_audio/sounds/" + file.id() + ".ogg", Files.readAllBytes(file.ogg()));
				sounds.append(sounds.length() > 1 ? "," : "").append("\"").append(file.id()).append("\":{\"sounds\":[{\"name\":\"deepworld_audio:").append(file.id())
					.append("\",\"stream\":true,\"attenuation_distance\":").append(RANGE).append("}]}");
			}
			for (AudioSettings.Bed bed : settings.beds.values()) {
				// The game wants a volume above 0 here.
				double volume = Math.max(1e-6, AudioSettings.Volume.gain(bed.volume()));
				event(sounds, eventFor(bed), files.get(bed.file()), true, RANGE, volume);
			}
			for (AudioSettings.Cue cue : settings.cues.values()) {
				for (String name : new java.util.LinkedHashSet<>(cue.files())) {
					// Short ones are kept in memory: only 8 files can be streamed at once, and the music needs those.
					event(sounds, eventFor(cue, name), files.get(name), files.get(name).seconds() > LONG_CUE, cue.placed() ? (int) Math.ceil(cue.range()) : RANGE, 1);
				}
			}
			try (var silence = AudioFolder.class.getResourceAsStream("/deepworld_audio/silence.ogg")) {
				add(zip, "assets/deepworld_audio/sounds/silence.ogg", silence.readAllBytes());
			}
			sounds.append(",\"silence\":{\"sounds\":[{\"name\":\"deepworld_audio:silence\",\"stream\":true}]}");
			// The game names the music that's playing in its pause menu, if someone turned that on.
			add(zip, "assets/deepworld_audio/lang/en_us.json", "{\"deepworld_audio.silence\":\"...\"}".getBytes(StandardCharsets.UTF_8));
			add(zip, "assets/deepworld_audio/sounds.json", sounds.append("}").toString().getBytes(StandardCharsets.UTF_8));
			add(zip, "pack.mcmeta", "{\"pack\":{\"description\":\"Deep World audio\",\"min_format\":104,\"max_format\":104}}".getBytes(StandardCharsets.UTF_8));
		}
		if (Files.size(part) > BIGGEST_PACK) {
			long size = Files.size(part) >> 20;
			Files.delete(part);
			throw new IOException("the sounds come to " + size + " MB, and the game takes 250 MB at most");
		}
		Path pack = part.resolveSibling("pack-" + AudioFiles.hash(part) + ".zip");
		Files.move(part, pack, StandardCopyOption.REPLACE_EXISTING);
		return pack;
	}

	private static void event(StringBuilder sounds, String id, Ready file, boolean stream, int range, double volume) {
		sounds.append(",\"").append(id).append("\":{\"sounds\":[{\"name\":\"deepworld_audio:").append(file.id()).append("\",\"stream\":").append(stream)
			.append(",\"attenuation_distance\":").append(range).append(",\"volume\":").append(String.format(Locale.ROOT, "%.6f", volume)).append("}]}");
	}

	private static void add(ZipOutputStream zip, String name, byte[] data) throws IOException {
		ZipEntry entry = new ZipEntry(name);
		CRC32 crc = new CRC32();
		crc.update(data);
		// Ogg doesn't get smaller, and a fixed date keeps the pack's hash the same.
		entry.setMethod(ZipEntry.STORED);
		entry.setSize(data.length);
		entry.setCrc(crc.getValue());
		entry.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
		zip.putNextEntry(entry);
		zip.write(data);
		zip.closeEntry();
	}
}
