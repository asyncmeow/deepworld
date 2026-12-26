package dev.deepworld.audio;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Changes one setting in the text of {@code audio.toml}, leaving everything else (notes, order, spacing) as it is. */
final class TomlEdit {
	private TomlEdit() {
	}

	/** table: like "scene.descent" or "scene.descent.layer#0" (AudioReader.lines). Throws if the table isn't there, or the value goes over several lines. */
	static String set(String text, String table, String key, String value) {
		Map<String, Integer> where = AudioReader.lines(text);
		String ending = text.contains("\r\n") ? "\r\n" : "\n";
		List<String> lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
		Integer at = where.get(table + "/" + key);
		if (at != null) {
			String line = lines.get(at - 1);
			int from = line.indexOf('=') + 1;
			while (from < line.length() && Character.isWhitespace(line.charAt(from))) {
				from++;
			}
			lines.set(at - 1, line.substring(0, from) + value + line.substring(end(line, from)));
			return String.join(ending, lines);
		}
		Integer header = where.get(table);
		if (header == null) {
			throw new IllegalArgumentException("audio.toml has no [" + table.replaceAll("#\\d+$", "") + "] any more");
		}
		String head = lines.get(header - 1);
		lines.add(header, head.substring(0, head.indexOf('[')) + key + " = " + value);
		return String.join(ending, lines);
	}

	/** Where the value that starts here ends. */
	private static int end(String line, int from) {
		int depth = 0;
		char quote = 0;
		int end = from;
		for (int i = from; i < line.length(); i++) {
			char c = line.charAt(i);
			if (quote != 0) {
				if (c == '\\' && quote == '"') {
					i++;
				} else if (c == quote) {
					quote = 0;
				}
			} else if (c == '"' || c == '\'') {
				quote = c;
			} else if (c == '[' || c == '{') {
				depth++;
			} else if (c == ']' || c == '}') {
				depth--;
			} else if (c == '#') {
				break;
			}
			if (!Character.isWhitespace(c)) {
				end = Math.min(i, line.length() - 1) + 1;
			}
		}
		if (depth != 0 || quote != 0) {
			throw new IllegalArgumentException("a value that goes over several lines has to be changed in the file itself: " + line.strip());
		}
		return end;
	}
}
