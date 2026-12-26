package dev.deepworld.audio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Makes the audio folder the first time someone asks about it. */
final class AudioExample {
	private static final String TOML = """
		# Deep World's music and sound. A line that starts with # is a note and does nothing.
		# After changing this file:   /deepworld audio check    lists mistakes
		#                             /deepworld audio reload   uses it
		#                             /deepworld audio play <name of a scene, cue, bed or file>
		#                             /deepworld audio now      says what you're hearing and why
		#                             /deepworld audio sliders  opens a page to mix on
		#
		# Put WAV files in music/, cues/ and beds/ and take the # off the lines below to try them.
		# Everything you can write here: docs/audio-setup.md in Deep World's repository.

		# A scene plays while something is true. Its layers start together.
		#[scene.descent]
		#when     = { depth = [-64, -500] }
		#fade_in  = 6          # seconds, 2 at least
		#fade_out = 10
		#loop_at  = "2:00"     # the next pass starts here; the rest of the file rings out over it

		#  [[scene.descent.layer]]
		#  file   = "music/descent_low.wav"
		#  volume = "-3 dB"

		#  [[scene.descent.layer]]
		#  file   = "music/descent_high.wav"
		#  volume = { at_-150 = "silent", at_-450 = "-6 dB" }     # mono only

		# A cue plays once: at random times (every), or when something happens (on).
		#[cue.drips]
		#when  = { biome = ["deep_caves", "dripstone_caves"] }
		#every = [20, 90]
		#files = ["cues/drip_1.wav", "cues/drip_2.wav"]
		#pitch = [0.9, 1.1]
		#from  = { distance = [6, 14] }      # blocks away; mono only

		# A bed is a stereo loop that belongs to a biome.
		#[bed.lattice]
		#biome = "lattice"
		#file  = "beds/lattice.wav"

		#[bed.descent]
		#biome = "others"                    # every deep biome no other bed names
		#file  = "beds/descent.wav"
		""";

	private AudioExample() {
	}

	/** True if it wasn't there. */
	static boolean write(Path folder) throws IOException {
		if (Files.exists(folder.resolve("audio.toml"))) {
			return false;
		}
		Files.createDirectories(folder.resolve("music"));
		Files.createDirectories(folder.resolve("cues"));
		Files.createDirectories(folder.resolve("beds"));
		Files.writeString(folder.resolve("audio.toml"), TOML);
		return true;
	}
}
