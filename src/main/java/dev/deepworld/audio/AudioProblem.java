package dev.deepworld.audio;

/** Something wrong with the audio folder. An error keeps the last good settings in use; a warning doesn't. Line 0: not about a line. */
public record AudioProblem(boolean error, int line, String text) {
	@Override
	public String toString() {
		return (line > 0 ? "audio.toml line " + line + ": " : "") + text;
	}
}
