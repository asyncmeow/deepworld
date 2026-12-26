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

	/** One level, or (points not empty) a level for each of some depths, top to bottom, and smooth in between. */
	public record Volume(double fixed, List<double[]> points) {
		public boolean changes() {
			return !points.isEmpty();
		}

		public double loudest() {
			return points.isEmpty() ? fixed : points.stream().mapToDouble(p -> p[1]).max().orElseThrow();
		}

		/** The level at a depth, 1 being the file as it is. Even steps in dB between two levels; from silence, which has no dB, a straight line. */
		double gainAt(double y) {
			if (points.isEmpty()) {
				return gain(fixed);
			}
			double[] above = points.getFirst();
			for (double[] point : points) {
				if (y > point[0]) {
					double part = above == point ? 1 : (above[0] - y) / (above[0] - point[0]);
					if (Double.isInfinite(above[1]) || Double.isInfinite(point[1])) {
						return gain(above[1]) + part * (gain(point[1]) - gain(above[1]));
					}
					return gain(above[1] + part * (point[1] - above[1]));
				}
				above = point;
			}
			return gain(above[1]);
		}

		static double gain(double decibels) {
			return Math.pow(10, decibels / 20);
		}
	}

	/** line is where it's written, for messages. */
	public record Layer(String file, Volume volume, int line) {
	}

	/** Seconds. loopAt 0: at the end of the longest layer. pause null: none. asksToFade: a fade is written in the file, not just the usual one. */
	public record Scene(String name, When when, double fadeIn, double fadeOut, boolean asksToFade, double loopAt, double[] pause, int priority, List<Layer> layers, int line) {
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
