package dev.deepworld.audio;

import dev.deepworld.audio.AudioSettings.Layer;
import dev.deepworld.audio.AudioSettings.Scene;
import dev.deepworld.audio.AudioSettings.Volume;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** One player's own mix, for trying things out: layers soloed, muted, or at another volume than the file says. Never changed, only replaced: the audio thread reads it. */
record Mix(Set<String> solo, Set<String> muted, Map<String, Volume> tried) {
	static final Mix NONE = new Mix(Set.of(), Set.of(), Map.of());

	/** What a layer is called here: layers of two scenes can share a file. */
	static String key(String scene, int layer) {
		return scene + "#" + layer;
	}

	boolean silences(String key) {
		return muted.contains(key) || !solo.isEmpty() && !solo.contains(key);
	}

	Volume volume(String key, Volume own) {
		return tried.getOrDefault(key, own);
	}

	Mix withSolo(Collection<String> keys, boolean on) {
		return new Mix(changed(solo, keys, on), muted, tried);
	}

	Mix withMuted(Collection<String> keys, boolean on) {
		return new Mix(solo, changed(muted, keys, on), tried);
	}

	Mix withVolume(Collection<String> keys, Volume volume) {
		Map<String, Volume> now = new HashMap<>(tried);
		keys.forEach(key -> now.put(key, volume));
		return new Mix(solo, muted, Map.copyOf(now));
	}

	Mix withoutVolumes() {
		return new Mix(solo, muted, Map.of());
	}

	private static Set<String> changed(Set<String> set, Collection<String> keys, boolean on) {
		Set<String> now = new HashSet<>(set);
		if (on) {
			now.addAll(keys);
		} else {
			now.removeAll(keys);
		}
		return Set.copyOf(now);
	}

	/** Every layer that a typed name means: the file's path, its name, or its name without the ending. */
	static List<String> find(Collection<Scene> scenes, String typed) {
		List<String> found = new ArrayList<>();
		for (Scene scene : scenes) {
			for (int i = 0; i < scene.layers().size(); i++) {
				if (names(scene.layers().get(i)).contains(typed.strip().toLowerCase(Locale.ROOT))) {
					found.add(key(scene.name(), i));
				}
			}
		}
		return found;
	}

	/** The last is the shortest. */
	static List<String> names(Layer layer) {
		String path = layer.file().toLowerCase(Locale.ROOT);
		String name = path.substring(path.lastIndexOf('/') + 1);
		return List.of(path, name, name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name);
	}
}
