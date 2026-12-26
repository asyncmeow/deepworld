package dev.deepworld.audio;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * The audio folder's files. Minecraft only plays Ogg Vorbis, so other formats are converted with ffmpeg or oggenc if the machine has
 * one, into {@code .cache/} (by content, so each version of a file is converted once). Slow: never on the server thread.
 */
final class AudioFiles {
	private static final List<String> CONVERTED = List.of(".wav", ".aif", ".aiff", ".flac");
	private static final List<String> OTHER_AUDIO = List.of(".mp3", ".m4a", ".opus", ".wma", ".aac");
	private static final int WINDOWS_A_SECOND = 20;

	/** A file ready for the game: ogg is the Ogg Vorbis to use. id is its name in the pack, which gives nothing away. */
	record Ready(String name, String id, Path ogg, int channels, double seconds) {
	}

	static final class BadFile extends Exception {
		BadFile(String message) {
			super(message);
		}
	}

	private AudioFiles() {
	}

	/** Every audio file in the folder, by its path from there. */
	static Map<String, Path> list(Path folder) throws IOException {
		Map<String, Path> found = new TreeMap<>();
		try (var paths = Files.walk(folder)) {
			for (Path path : (Iterable<Path>) paths::iterator) {
				String name = folder.relativize(path).toString().replace('\\', '/');
				// Hidden files and folders: our own cache, and what macOS leaves beside files.
				if (!Files.isRegularFile(path) || name.startsWith(".") || name.contains("/.")) {
					continue;
				}
				String lower = name.toLowerCase(Locale.ROOT);
				if (lower.endsWith(".ogg") || CONVERTED.stream().anyMatch(lower::endsWith) || OTHER_AUDIO.stream().anyMatch(lower::endsWith)) {
					found.put(name, path);
				}
			}
		}
		return found;
	}

	static Ready ready(Path folder, String name, Path path) throws BadFile, IOException, InterruptedException {
		String lower = name.toLowerCase(Locale.ROOT);
		Path ogg = path;
		if (CONVERTED.stream().anyMatch(lower::endsWith)) {
			ogg = convert(folder, name, path);
		} else if (!lower.endsWith(".ogg")) {
			throw new BadFile(name + ": use a WAV, AIFF, FLAC or Ogg Vorbis file.");
		}
		return probe(name, ogg);
	}

	private static Ready probe(String name, Path ogg) throws BadFile, IOException {
		try (RandomAccessFile file = new RandomAccessFile(ogg.toFile(), "r")) {
			byte[] head = new byte[(int) Math.min(file.length(), 512)];
			file.readFully(head);
			String text = new String(head, StandardCharsets.ISO_8859_1);
			int at = text.indexOf("\u0001vorbis");
			if (!text.startsWith("OggS") || at < 0 || at + 16 > head.length) {
				throw new BadFile(name + (text.contains("OpusHead") ? " is Ogg Opus, and the game only plays Ogg Vorbis." : " isn't an Ogg Vorbis file, whatever its name says.")
					+ " Put the WAV in the folder instead, and it's converted for you.");
			}
			int channels = head[at + 11];
			int rate = ByteBuffer.wrap(head, at + 12, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
			if (channels < 1 || channels > 2 || rate <= 0) {
				throw new BadFile(name + " has " + channels + " channels. The game plays mono and stereo.");
			}
			// The last page says how many samples there are.
			byte[] tail = new byte[(int) Math.min(file.length(), 70_000)];
			file.seek(file.length() - tail.length);
			file.readFully(tail);
			int last = new String(tail, StandardCharsets.ISO_8859_1).lastIndexOf("OggS");
			long samples = last < 0 || last + 14 > tail.length ? 0 : ByteBuffer.wrap(tail, last + 6, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
			if (samples <= 0) {
				throw new BadFile(name + " is empty or cut off.");
			}
			return new Ready(name, "s" + hash(name.getBytes(StandardCharsets.UTF_8)).substring(0, 12), ogg, channels, (double) samples / rate);
		}
	}

	static String hash(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	static String hash(Path file) throws IOException {
		try (var in = Files.newInputStream(file)) {
			MessageDigest digest = MessageDigest.getInstance("SHA-1");
			byte[] buffer = new byte[1 << 16];
			for (int read; (read = in.read(buffer)) > 0; ) {
				digest.update(buffer, 0, read);
			}
			return HexFormat.of().formatHex(digest.digest());
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	// Converting -----------------------------------------------------------------------------------------

	static Path cache(Path folder) throws IOException {
		return Files.createDirectories(folder.resolve(".cache"));
	}

	/** Deletes conversions nothing uses any more. */
	static void tidy(Path folder, java.util.Collection<Ready> used) {
		var keep = used.stream().map(file -> file.ogg().getFileName().toString()).collect(java.util.stream.Collectors.toSet());
		try (var old = Files.newDirectoryStream(cache(folder), "*.ogg")) {
			for (Path one : old) {
				if (!keep.contains(one.getFileName().toString())) {
					Files.delete(one);
				}
			}
		} catch (IOException e) {
			dev.deepworld.DeepWorld.LOGGER.info("Deep World: couldn't tidy the audio cache: {}", e.toString());
		}
	}

	private static Path convert(Path folder, String name, Path path) throws BadFile, IOException, InterruptedException {
		Path out = cache(folder).resolve(hash(path) + ".ogg");
		if (Files.exists(out)) {
			return out;
		}
		Path part = out.resolveSibling(out.getFileName() + ".part.ogg");
		String in = path.toAbsolutePath().toString();
		List<String> said = new ArrayList<>();
		// About 160 kbit/s in stereo. -bitexact: the same file gives the same bytes, so an unchanged folder gives an unchanged pack.
		for (List<String> command : List.of(
			List.of("ffmpeg", "-nostdin", "-y", "-loglevel", "error", "-i", in, "-vn", "-map_metadata", "-1", "-c:a", "libvorbis", "-q:a", "5", "-bitexact", part.toString()),
			List.of("oggenc", "-Q", "-q", "5", "-s", "1", "-o", part.toString(), in))) {
			String error = run(command, null);
			if (error == null) {
				Files.move(part, out, StandardCopyOption.REPLACE_EXISTING);
				return out;
			}
			Files.deleteIfExists(part);
			if (!error.isEmpty()) {
				said.add(command.getFirst() + " said: " + error);
			}
		}
		throw new BadFile(said.isEmpty()
			? name + " has to be converted to Ogg Vorbis, and this computer has neither ffmpeg nor oggenc. Install ffmpeg, restart the server and try again."
			: name + " couldn't be converted. " + String.join(" / ", said));
	}

	/** Null if it worked, "" if there's no such program, or the last thing it said. Output goes to out, if there is one. */
	private static String run(List<String> command, Path out) throws IOException, InterruptedException {
		Path log = Files.createTempFile("deepworld-audio", ".log");
		try {
			ProcessBuilder builder = new ProcessBuilder(command).redirectError(log.toFile())
				.redirectOutput(out == null ? ProcessBuilder.Redirect.DISCARD : ProcessBuilder.Redirect.to(out.toFile()));
			Process process;
			try {
				process = builder.start();
			} catch (IOException e) {
				return "";
			}
			try {
				process.getOutputStream().close();
				if (!process.waitFor(5, TimeUnit.MINUTES)) {
					return "nothing for 5 minutes";
				}
			} finally {
				process.destroyForcibly();
			}
			if (process.exitValue() == 0) {
				return null;
			}
			return new String(Files.readAllBytes(log), StandardCharsets.UTF_8).lines().filter(line -> !line.isBlank()).reduce((a, b) -> b).orElse("error " + process.exitValue()).strip();
		} finally {
			Files.deleteIfExists(log);
		}
	}

	// Loop seams -----------------------------------------------------------------------------------------

	/**
	 * How many dB louder the loop gets while one pass rings out over the start of the next, compared with either of them and with the
	 * music just around the seam. Only the decoder of ffmpeg tells, so without it this is 0.
	 */
	static double louderAtSeam(Ready file, double loopAt) throws IOException, InterruptedException {
		double[] power = power(file.ogg());
		int loop = (int) Math.round(loopAt * WINDOWS_A_SECOND);
		int overlap = power.length - loop;
		if (loop <= 0 || overlap < WINDOWS_A_SECOND / 10 || overlap > loop) {
			return 0;
		}
		double around = Math.max(mean(power, overlap, overlap + WINDOWS_A_SECOND), mean(power, loop - WINDOWS_A_SECOND, loop));
		double worst = 0;
		int width = Math.min(5, overlap);
		for (int i = 0; i + width <= overlap; i++) {
			double head = mean(power, i, i + width);
			double tail = mean(power, loop + i, loop + i + width);
			double usual = Math.max(around, Math.max(head, tail));
			if (usual > 1e-9) {
				worst = Math.max(worst, 10 * Math.log10((head + tail) / usual));
			}
		}
		return worst;
	}

	private static double mean(double[] values, int from, int to) {
		double sum = 0;
		int count = 0;
		for (int i = Math.max(0, from); i < Math.min(values.length, to); i++) {
			sum += values[i];
			count++;
		}
		return count == 0 ? 0 : sum / count;
	}

	private static double[] power(Path ogg) throws IOException, InterruptedException {
		Path raw = Files.createTempFile("deepworld-audio", ".raw");
		try {
			int rate = 24000;
			if (run(List.of("ffmpeg", "-nostdin", "-loglevel", "error", "-i", ogg.toAbsolutePath().toString(), "-ac", "1", "-ar", "" + rate, "-f", "s16le", "-"), raw) != null) {
				return new double[0];
			}
			int window = rate / WINDOWS_A_SECOND;
			double[] power = new double[(int) (Files.size(raw) / 2 / window)];
			byte[] buffer = new byte[window * 2];
			try (var in = new java.io.BufferedInputStream(Files.newInputStream(raw), 1 << 16)) {
				for (int i = 0; i < power.length; i++) {
					in.readNBytes(buffer, 0, buffer.length);
					var samples = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
					double sum = 0;
					while (samples.hasRemaining()) {
						double sample = samples.get() / 32768.0;
						sum += sample * sample;
					}
					power[i] = sum / window;
				}
			}
			return power;
		} finally {
			Files.deleteIfExists(raw);
		}
	}
}
