package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/** {@code config/deepworld.properties}. An empty value means the mod's own default, so a later version can change it. */
public final class DeepConfig {
	private static final Map<String, String> KEYS = Map.of(
		"resource_pack_url", "",
		"resource_pack_host", "",
		"resource_pack_port", "0",
		"audio_sliders_address", "",
		"audio_sliders_port", "",
		"charge_energy", "",
		"charge_softest", "",
		"charge_reach", "");
	private static final String HEADER = "Deep World. resource_pack_url: where clients download the pack (leave empty to serve it"
		+ " from the mod itself, on resource_pack_host:resource_pack_port; port 0 = game port + 2)."
		+ " audio_sliders_address, audio_sliders_port: where /deepworld audio sliders serves its page (empty = this computer only, game port + 3)."
		+ " charge_energy, charge_softest, charge_reach: updraft charge strength (empty = default; /deepworld charge sets them).";

	private DeepConfig() {
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("deepworld.properties");
	}

	/** The file's values, with any missing key added (and the file written if it lacked some). */
	public static synchronized Properties load() {
		try {
			return read();
		} catch (IOException | IllegalArgumentException e) {
			DeepWorld.LOGGER.warn("Deep World: couldn't read or write {}; using the defaults", file(), e);
			Properties properties = new Properties();
			properties.putAll(KEYS);
			return properties;
		}
	}

	private static Properties read() throws IOException {
		Properties properties = new Properties();
		if (Files.exists(file())) {
			try (var reader = Files.newBufferedReader(file())) {
				properties.load(reader);
			}
		}
		boolean missing = false;
		for (Map.Entry<String, String> key : KEYS.entrySet()) {
			missing |= properties.putIfAbsent(key.getKey(), key.getValue()) == null;
		}
		if (missing) {
			store(properties);
		}
		return properties;
	}

	/** Changes these values in the file, leaving the rest. False if it couldn't be read or written (it's left as it was). */
	public static synchronized boolean save(Map<String, String> values) {
		try {
			Properties properties = read();
			properties.putAll(values);
			store(properties);
			return true;
		} catch (IOException | IllegalArgumentException e) {
			DeepWorld.LOGGER.warn("Deep World: couldn't change {}", file(), e);
			return false;
		}
	}

	private static void store(Properties properties) throws IOException {
		Files.createDirectories(file().getParent());
		try (var writer = Files.newBufferedWriter(file())) {
			properties.store(writer, HEADER);
		}
	}

	/** A number from the config, or the default if it's empty, not a number or out of range. */
	public static double number(Properties properties, String key, double fallback, double least, double most) {
		String text = properties.getProperty(key, "").strip();
		if (text.isEmpty()) {
			return fallback;
		}
		try {
			double value = Double.parseDouble(text);
			if (value >= least && value <= most) {
				return value;
			}
		} catch (NumberFormatException ignored) {
			// Reported below.
		}
		DeepWorld.LOGGER.warn("Deep World: {}={} in the config isn't a number from {} to {}; using {}", key, text, least, most, fallback);
		return fallback;
	}

	/** A number as the config writes it: no needless decimals. */
	public static String text(double value) {
		return value == Math.rint(value) ? String.format(Locale.ROOT, "%.0f", value) : Double.toString(value);
	}
}
