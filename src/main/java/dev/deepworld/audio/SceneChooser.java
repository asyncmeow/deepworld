package dev.deepworld.audio;

import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.AudioSettings.When;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** Which scene fits where a player is. */
final class SceneChooser {
	/** The top of each zone below the first. */
	private static final double STRANGE = -500;
	private static final double ALIEN = -1200;

	/** biome: without its namespace, or "" outside the deep biomes. */
	record Spot(double y, String biome) {
		String zone() {
			return y > STRANGE ? "faint" : y > ALIEN ? "strange" : "alien";
		}
	}

	private SceneChooser() {
	}

	/** Every scene that fits, the one to play first: the highest priority, then place over biome over depth, then the narrowest depths, then the first written. */
	static List<Scene> fitting(Collection<Scene> scenes, Spot spot) {
		return scenes.stream().filter(scene -> fits(scene.when(), spot))
			.sorted(Comparator.comparingInt((Scene scene) -> -scene.priority()).thenComparingInt(scene -> -exactness(scene.when()))
				.thenComparingDouble(scene -> height(scene.when()))).toList();
	}

	/** Whether a scene can start by itself. Places come later (step 6 of the plan). */
	static boolean startsItself(Scene scene) {
		return exactness(scene.when()) > 0 && scene.when().place() == null;
	}

	private static boolean fits(When when, Spot spot) {
		return exactness(when) > 0 && when.place() == null
			&& (when.depth() == null || spot.y <= when.depth()[0] && spot.y >= when.depth()[1])
			&& (when.zone() == null || when.zone().equals(spot.zone()))
			&& (when.biomes().isEmpty() || when.biomes().contains(spot.biome));
	}

	private static int exactness(When when) {
		return (when.place() == null ? 0 : 4) + (when.biomes().isEmpty() ? 0 : 2) + (when.depth() == null && when.zone() == null ? 0 : 1);
	}

	private static double height(When when) {
		if (when.depth() != null) {
			return when.depth()[0] - when.depth()[1];
		}
		return when.zone() == null ? Double.MAX_VALUE : switch (when.zone()) {
			case "faint" -> -64 - STRANGE;
			case "strange" -> STRANGE - ALIEN;
			default -> ALIEN + 2032;
		};
	}
}
