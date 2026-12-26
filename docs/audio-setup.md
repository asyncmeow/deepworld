# Making sound for Deep World

How to set up your own server, put your sounds in it and hear them in the game. The thinking behind it is in
[audio-design.md](audio-design.md).

**What works today:** checking your files, sending them to your game, and playing any of them on command. Scenes, cues and
beds don't start by themselves yet, layers don't follow depth yet, and scene fades aren't heard yet. You can already write them
all in `audio.toml`, and `check` looks at them.

## 1. A server on your own computer

You need:

- **Java 25** or newer. `java -version` in a terminal says which you have.
- **A Fabric server for Minecraft 26.4**, from <https://fabricmc.net/use/server/>. Put it in a folder of its own.
- In that folder's `mods` folder: **Deep World's jar** (ask for the newest one) and **Fabric API** for 26.4.
- **ffmpeg**, which turns your WAVs into the Ogg Vorbis that Minecraft plays. On Windows `winget install ffmpeg`, on a Mac with
  Homebrew `brew install ffmpeg`, on Linux from your package manager. If `check` says "Unknown encoder 'libvorbis'", yours was built
  without Vorbis: install `vorbis-tools` instead (or as well), whose `oggenc` works too.

Start the server once. It stops and asks you to read Minecraft's EULA: agree in `eula.txt`, then start it again. In the server's
window, type `op <your name>`, so you can use commands.

Join it from ordinary Minecraft 26.4, no mods needed: Multiplayer, Direct Connection, `localhost`.

**If the server is on another computer** (a home server), put its address in `config/deepworld.properties` as
`resource_pack_host=192.168.x.x` and restart it. Your game downloads the sounds from there, on port 25567 unless the game's port was changed.

## 2. Your first sound

1. In the game: `/deepworld audio check`. The first time, this makes `config/deepworld/audio/` in the server's folder, with an example `audio.toml`.
2. Put a WAV in its `music` folder, say `music/test.wav`.
3. `/deepworld audio reload`
4. `/deepworld audio play music/test.wav`. Your game asks to load the server's resource pack: say yes. The sound plays once it has loaded.

From then on: change something, `reload`, listen. Whatever was looping starts again with the change. Changed settings apply at once;
new or changed sounds show a loading screen for a moment.

| Command | Does |
|---|---|
| `/deepworld audio check` | Lists every mistake, and changes nothing |
| `/deepworld audio reload` | Checks, then uses it. With a mistake in it, the last good version stays in use |
| `/deepworld audio play <name>` | Plays a scene, cue, bed or file, for you only. Scenes loop until you stop them |
| `/deepworld audio stop` | Silence (`play off` does the same) |

## 3. Exporting from Live

- **WAV, AIFF or FLAC**, any sample rate or bit depth. Not MP3.
- **Mono** for anything that changes volume: layers that follow depth or fade. In the export window, turn on Convert to Mono.
- **Stereo** for beds, and for layers that stay at one volume. The game can't fade stereo.
- **As loud as it should ever be.** The game can turn a sound down, never up, so 0 dB in `audio.toml` is the file as it is.
  Several layers at once add up, so leave some room.
- **Mono comes out 6 dB quieter than stereo** at the same setting (measured with the player's sound in stereo). When you balance mono
  layers against a stereo one, trust what you hear in the game.
- Fades slower than 2 seconds are smooth in the game. Faster ones are heard as steps, so put those in the file.

## 4. Loops

The server starts the next pass at `loop_at`, while the rest of the file rings out over it. So everything after `loop_at` is heard
**together with the start of the file**, and the two have to fit:

- **Sounds that die away:** loop at the last bar line, and export the tail as well. Works if the start is quiet enough to leave room for it.
- **Steady sounds (pads, drones, noise):** crossfade. Let the start fade in over the same time as the end fades out, with an
  equal-power curve. With `loop_at = "2:00"` and a 4 second crossfade, the file is 2:04 long, fades in over its first 4 seconds and out over its last 4.

Without that, each seam has a bump in volume. `check` warns when it hears one (this needs ffmpeg).

The next pass can be some milliseconds off: 8 at worst when measured on one computer, more over the internet. Nobody hears that in a texture, but a beat
would stumble. Beds don't have this: the game loops them itself, exactly. So make a bed loop in the file, end to start, with no tail.

## 5. audio.toml

`#` starts a note. Text goes in quotes. Files are named from the audio folder: `"music/name.wav"`.

```toml
[scene.descent]                              # plays while something is true
when     = { depth = [-64, -500] }           # any of: depth, biome, zone, place
fade_in  = 6                                 # seconds, 2 at least
fade_out = 10
loop_at  = "2:00"                            # or pause = [60, 180]: seconds of quiet between plays, picked at random
priority = 0                                 # higher wins; otherwise place beats biome beats depth

  [[scene.descent.layer]]                    # up to 3 or so; they start together
  file   = "music/descent_low.wav"
  volume = "-3 dB"

  [[scene.descent.layer]]
  file   = "music/descent_high.wav"
  volume = { at_-150 = "silent", at_-450 = "-6 dB" }    # follows depth, smooth in between

[cue.drips]                                  # plays once
when  = { biome = ["deep_caves", "dripstone_caves"] }
every = [20, 90]                             # at random, this many seconds apart
files = ["cues/drip_1.wav", "cues/drip_2.wav"]          # one of them, at random
pitch = [0.9, 1.1]
from  = { distance = [6, 14] }               # blocks away, somewhere round the player

[cue.engine]
on    = "engine_fires"                       # or updraft_charge, big_heart
files = ["cues/engine_fires.wav"]
from  = "event"                              # heard from where it happens
range = 80                                   # how far away it can be heard
duck  = { scenes = "-12 dB", for = 8 }       # turns the scenes down for 8 seconds

[bed.lattice]                                # a loop that belongs to a biome
biome = "lattice"
file  = "music/lattice_bed.wav"
```

- **Biomes:** the list is under `goto biome` in [COMMANDS.md](../COMMANDS.md#going-places). `check` suggests the right name if you mistype one.
- **Zones:** `faint`, `strange`, `alien`. **Places:** `last_village`, `other_hole`.
- **Depths** go from -64 at the top to -2032 at the floor.

## If something's wrong

| What happens | Try |
|---|---|
| "Your game couldn't load the audio pack" | Your computer can't reach the address in the message: see `resource_pack_host` in step 1. Also check the firewall for that port |
| No question about a pack, and no sound | In the server list, Edit this server, Server Resource Packs: Enabled. Then rejoin |
| It says it's playing, but it's silent | Check the Music slider (Ambient for cues and beds). In some biomes the game turns all music down and forgets to turn it up: press F3+T, then play it again |
| "neither ffmpeg nor oggenc" | Install ffmpeg and restart the server from a new terminal window |
