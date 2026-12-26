package dev.deepworld.audio;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What {@code audio.toml} says (docs/audio-design.md). Read by {@link AudioReader}. Volumes are in dB; silence is negative infinity. */
public final class AudioSettings {
	public final Map<String, Scene> scenes = new LinkedHashMap<>();
	public final Map<String, Cue> cues = new LinkedHashMap<>();
	public final Map<String, Bed> beds = new LinkedHashMap<>();

	/** When a scene or cue applies. Null or empty: that part doesn't matter. depth is the shallower Y, then the deeper one. */
	public record When(double[] depth, List<String> biomes, String zone, String place) {
	}

	/** One level, or (points not empty) a level for each of some depths, top to bottom, with a straight line in dB between them. */
	public record Volume(double fixed, List<double[]> points) {
		public boolean changes() {
			return !points.isEmpty();
		}

		public double loudest() {
			return points.isEmpty() ? fixed : points.stream().mapToDouble(p -> p[1]).max().orElseThrow();
		}
	}

	/** line is where it's written, for messages. */
	public record Layer(String file, Volume volume, int line) {
	}

	/** Seconds. loopAt 0: at the end of the longest layer. pause null: none. */
	public record Scene(String name, When when, double fadeIn, double fadeOut, double loopAt, double[] pause, int priority, List<Layer> layers, int line) {
	}

	public record Cue(String name, When when, String on, double[] every, List<String> files, double[] pitch, boolean fromEvent, double[] distance,
		double range, double duck, double duckFor, int line) {
	}

	public record Bed(String name, List<String> biomes, String file, int line) {
	}

	/** Every file named, with a line that names it. */
	public Map<String, Integer> files() {
		Map<String, Integer> files = new LinkedHashMap<>();
		scenes.values().forEach(scene -> scene.layers.forEach(layer -> files.putIfAbsent(layer.file, layer.line)));
		cues.values().forEach(cue -> cue.files.forEach(file -> files.putIfAbsent(file, cue.line)));
		beds.values().forEach(bed -> files.putIfAbsent(bed.file, bed.line));
		return files;
	}

	public List<String> names() {
		List<String> names = new ArrayList<>(scenes.keySet());
		names.addAll(cues.keySet());
		names.addAll(beds.keySet());
		return names;
	}
}
